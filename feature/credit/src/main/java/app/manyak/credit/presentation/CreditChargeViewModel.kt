package app.manyak.credit.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.user.UserProfileRepository
import app.manyak.common.presentation.credit.CreditHistoryChange
import app.manyak.common.presentation.credit.CreditHistoryController
import app.manyak.common.presentation.credit.CreditHistoryUiState
import app.manyak.common.presentation.credit.reduceCreditHistory
import app.manyak.common.presentation.mvi.MviViewModel
import app.manyak.credit.domain.CreditPurchaseRepository
import app.manyak.credit.domain.CreditRepository
import app.manyak.credit.domain.PurchaseCrediting
import app.manyak.credit.domain.StoreBilling
import app.manyak.credit.entity.PurchasableProduct
import app.manyak.credit.entity.PurchaseOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

sealed interface CreditChargeIntent {
    /** 화면이 보일 때. 첫 페이지 조회와 잔액 갱신을 잇는다. */
    data object ScreenShown : CreditChargeIntent

    data object Retry : CreditChargeIntent

    /** 내역 탭의 당겨서 새로고침. 잔액과 첫 페이지를 다시 읽는다. */
    data object Refresh : CreditChargeIntent

    /** 무료 충전 탭의 당겨서 새로고침. 프로필만 다시 읽어 자정이 지난 출석 여부와 잔액을 맞춘다. */
    data object RefreshProfile : CreditChargeIntent

    /** 목록 끝에 닿았다. 다음 커서가 없거나 이미 받고 있으면 아무 일도 하지 않는다. */
    data object LoadMore : CreditChargeIntent

    data object ClaimAttendance : CreditChargeIntent

    /** 구매 탭의 상품 조회 실패 뒤 다시 시도. */
    data object RetryProducts : CreditChargeIntent

    /**
     * 화면이 다시 앞에 왔다. 결제 화면이 닫힌 뒤라 결과가 오지 않았어도 가격 버튼 잠금을 푼다. 결과는
     * 회원 적립이 돌고 있어야 오는데, 그 사이 동의나 세션이 바뀌면 오지 않는다.
     */
    data object ScreenResumed : CreditChargeIntent

    data class Purchase(
        val productId: String,
    ) : CreditChargeIntent
}

/** 구매 탭의 상품 영역. 서버 목록과 Google Play 가격을 모두 받아야 [Loaded]다. */
sealed interface CreditProductsUiState {
    data object Loading : CreditProductsUiState

    data class Loaded(
        val items: List<PurchasableProduct>,
    ) : CreditProductsUiState

    data object Failed : CreditProductsUiState
}

data class CreditChargeUiState(
    /** 잔액 정본은 프로필이다. 아직 못 읽었으면 null 이라 골격을 그린다. */
    val balance: Long? = null,
    /** 오늘 출석했는지. 프로필을 아직 못 읽었으면 null 이라 버튼을 눌러도 되는지 알 수 없다. */
    val attendedToday: Boolean? = null,
    val isClaimingAttendance: Boolean = false,
    val history: CreditHistoryUiState = CreditHistoryUiState(),
    /** 무료 충전 탭을 당겨 프로필을 다시 읽는 중. 내역 탭의 [isRefreshing] 과 표시자가 따로 논다. */
    val isRefreshingProfile: Boolean = false,
    val products: CreditProductsUiState = CreditProductsUiState.Loading,
    /** 결제를 진행 중인 상품. 있으면 모든 가격 버튼을 잠근다. */
    val purchasingProductId: String? = null,
) {
    /** 프로필을 읽었고 오늘 아직 안 받았고 요청이 진행 중이 아닐 때만 누를 수 있다. */
    val canClaimAttendance: Boolean get() = attendedToday == false && !isClaimingAttendance
}

sealed interface CreditChargeEvent {
    data class ProfileChanged(
        val balance: Long?,
        val attendedToday: Boolean?,
    ) : CreditChargeEvent

    data object AttendanceStarted : CreditChargeEvent

    data object AttendanceFinished : CreditChargeEvent

    data class History(
        val change: CreditHistoryChange,
    ) : CreditChargeEvent

    data object ProfileRefreshStarted : CreditChargeEvent

    data object ProfileRefreshFinished : CreditChargeEvent

    data class ProductsChanged(
        val products: CreditProductsUiState,
    ) : CreditChargeEvent

    data class PurchaseStarted(
        val productId: String,
    ) : CreditChargeEvent

    data object PurchaseSettled : CreditChargeEvent
}

sealed interface CreditChargeEffect {
    /** 새로고침 실패. 보고 있던 목록은 그대로 두고 토스트로만 알린다. */
    data object ShowRefreshFailed : CreditChargeEffect

    data class AttendanceRewarded(
        val amount: Long,
    ) : CreditChargeEffect

    data object AttendanceAlreadyDone : CreditChargeEffect

    data object AttendanceFailed : CreditChargeEffect

    /** 적립 성공. 상품을 찾지 못하면 [totalCredits]는 null이다. */
    data class PurchaseCredited(
        val totalCredits: Long?,
    ) : CreditChargeEffect

    data object PurchaseConfirming : CreditChargeEffect

    data object PurchasePending : CreditChargeEffect

    data object PurchaseRejected : CreditChargeEffect

    data object PurchaseFailed : CreditChargeEffect
}

/**
 * 이프 충전. 구매, 무료 충전(출석), 내역 세 탭을 한 화면 상태로 든다.
 *
 * 구매는 결제 화면만 띄우고 적립은 [PurchaseCrediting]이 앱 범위에서 맡는다. 화면은 그 결과를 받아
 * 잠금을 풀고 안내만 한다. 화면을 떠나도 적립 요청은 끝까지 간다.
 *
 * 잔액과 목록의 출처가 다르다 — 잔액은 프로필(`GET /auth/me`)이 정본이고 목록은 원장이다.
 * 목록 금액을 합산해 잔액을 만들지 않는다: 구매는 목록에서 빠지고 만료 회수는 실제 만료보다
 * 늦게 기록돼 합계가 잔액과 어긋난다.
 */
@HiltViewModel
class CreditChargeViewModel
    @Inject
    constructor(
        private val creditRepository: CreditRepository,
        private val userProfileRepository: UserProfileRepository,
        private val analytics: Analytics,
        private val purchaseRepository: CreditPurchaseRepository,
        private val storeBilling: StoreBilling,
        private val purchaseCrediting: PurchaseCrediting,
    ) : MviViewModel<CreditChargeIntent, CreditChargeUiState, CreditChargeEvent, CreditChargeEffect>(
            CreditChargeUiState(),
        ) {
        /** 마지막으로 프로필을 다시 읽은 시점. 없으면 아직 한 번도 읽지 않았다. */
        private var lastRefreshMark: TimeSource.Monotonic.ValueTimeMark? = null

        /**
         * 응답을 기다리는 작업은 다른 입력을 막지 않도록 따로 돌린다. 진행 상태는 reduce 뒤에야 보이므로
         * 같은 프레임의 두 번째 입력은 작업이 살아 있는지로 막는다.
         */
        private var productsJob: Job? = null
        private var refreshJob: Job? = null
        private var profileRefreshJob: Job? = null
        private var attendanceJob: Job? = null
        private var purchaseJob: Job? = null

        /** 프로필 요청을 하나씩 보낸다. 앞서 보낸 응답이 늦게 와 출석 뒤에 읽은 잔액을 덮지 않게 한다. */
        private val profileRefreshes = Mutex()

        private val history =
            CreditHistoryController(
                scope = viewModelScope,
                reader = creditRepository,
                emit = { change ->
                    dispatchEvent(CreditChargeEvent.History(change))
                    // 새로고침 실패는 보고 있던 목록을 건드리지 않는다. 알림은 토스트가 맡는다.
                    if (change == CreditHistoryChange.RefreshFailed) {
                        dispatchEffect(CreditChargeEffect.ShowRefreshFailed)
                    }
                },
            )

        init {
            analytics.track(AnalyticsEvent.CreditChargeViewed)
            viewModelScope.launch {
                userProfileRepository.profile.collect { profile ->
                    dispatchEvent(
                        CreditChargeEvent.ProfileChanged(
                            balance = profile?.creditBalance,
                            attendedToday = profile?.attendedToday,
                        ),
                    )
                }
            }
            viewModelScope.launch {
                purchaseCrediting.outcomes.collect { outcome -> onPurchaseOutcome(outcome) }
            }
        }

        override suspend fun handleIntent(intent: CreditChargeIntent) {
            when (intent) {
                CreditChargeIntent.ScreenShown -> {
                    // 실패한 상품 조회는 화면에 다시 들어올 때도 다시 읽는다.
                    if (uiState.value.products !is CreditProductsUiState.Loaded) loadProducts()
                    if (uiState.value.history.items
                            .isEmpty()
                    ) {
                        history.load()
                    }
                    refreshBalanceIfStale()
                }

                CreditChargeIntent.Retry -> history.load()
                CreditChargeIntent.Refresh -> refresh()
                CreditChargeIntent.RefreshProfile -> refreshProfile()
                CreditChargeIntent.LoadMore -> history.loadMore(uiState.value.history)
                CreditChargeIntent.ClaimAttendance -> claimAttendance()
                CreditChargeIntent.RetryProducts -> loadProducts()
                // 결제 화면을 띄우기 전이면 아직 결과를 기다리는 것이 아니다.
                CreditChargeIntent.ScreenResumed ->
                    if (purchaseJob?.isActive != true && uiState.value.purchasingProductId != null) {
                        dispatchEvent(CreditChargeEvent.PurchaseSettled)
                    }
                is CreditChargeIntent.Purchase -> purchase(intent.productId)
            }
        }

        override fun reduce(
            state: CreditChargeUiState,
            event: CreditChargeEvent,
        ): CreditChargeUiState =
            when (event) {
                is CreditChargeEvent.ProfileChanged ->
                    state.copy(balance = event.balance, attendedToday = event.attendedToday)

                CreditChargeEvent.AttendanceStarted -> state.copy(isClaimingAttendance = true)
                CreditChargeEvent.AttendanceFinished -> state.copy(isClaimingAttendance = false)
                is CreditChargeEvent.History -> state.copy(history = state.history.reduceCreditHistory(event.change))
                CreditChargeEvent.ProfileRefreshStarted -> state.copy(isRefreshingProfile = true)
                CreditChargeEvent.ProfileRefreshFinished -> state.copy(isRefreshingProfile = false)
                is CreditChargeEvent.ProductsChanged -> state.copy(products = event.products)
                is CreditChargeEvent.PurchaseStarted -> state.copy(purchasingProductId = event.productId)
                CreditChargeEvent.PurchaseSettled -> state.copy(purchasingProductId = null)
            }

        /**
         * 당겨서 새로고침. 골격을 다시 깔지 않고 보던 목록 위에서 갱신하며, 잔액도 간격을 보지 않고
         * 다시 읽는다 — 사용자가 명시적으로 요청한 갱신이라 방금 읽었다는 이유로 건너뛰면 안 된다.
         * 내역은 읽던 다음 페이지를 버리는 [CreditHistoryController.refresh] 에 맡긴다.
         */
        private fun refresh() {
            if (refreshJob?.isActive == true) return
            history.refresh(uiState.value.history)
            lastRefreshMark = TimeSource.Monotonic.markNow()
            refreshJob = viewModelScope.launch { refreshProfileInOrder() }
        }

        /**
         * 무료 충전 탭의 당겨서 새로고침. 출석 여부는 자정에 서버에서 초기화되는데 화면을 켜 둔 채
         * 자정을 넘기면 프로필이 어제 값이라 버튼이 "출석 완료"로 잠겨 있다 — 화면을 나가지 않고
         * 맞출 수단이다. 내역은 이 탭이 그리지 않으므로 읽지 않는다. 명시적 요청이라 간격을 보지 않는다.
         */
        private fun refreshProfile() {
            if (profileRefreshJob?.isActive == true) return
            lastRefreshMark = TimeSource.Monotonic.markNow()
            profileRefreshJob =
                viewModelScope.launch {
                    dispatchEvent(CreditChargeEvent.ProfileRefreshStarted)
                    if (refreshProfileInOrder() is DomainResult.Failure) {
                        dispatchEffect(CreditChargeEffect.ShowRefreshFailed)
                    }
                    dispatchEvent(CreditChargeEvent.ProfileRefreshFinished)
                }
        }

        /**
         * 출석 보상. 지급 결과를 잔액에 직접 더하지 않고 프로필을 다시 읽는다 —
         * 잔액·출석 여부의 정본은 프로필이고 화면이 그것을 복제하지 않는다.
         */
        private fun claimAttendance() {
            if (attendanceJob?.isActive == true) return
            analytics.track(AnalyticsEvent.AttendanceButtonClicked)
            attendanceJob =
                viewModelScope.launch {
                    dispatchEvent(CreditChargeEvent.AttendanceStarted)
                    when (val result = creditRepository.claimAttendance()) {
                        is DomainResult.Success -> {
                            if (result.value.rewarded) {
                                dispatchEffect(CreditChargeEffect.AttendanceRewarded(result.value.amount ?: 0))
                            } else {
                                dispatchEffect(CreditChargeEffect.AttendanceAlreadyDone)
                            }
                            // 방금 읽었더라도 지급 결과는 반드시 반영해야 하므로 간격을 보지 않는다.
                            lastRefreshMark = TimeSource.Monotonic.markNow()
                            refreshProfileInOrder()
                        }

                        is DomainResult.Failure -> dispatchEffect(CreditChargeEffect.AttendanceFailed)
                    }
                    dispatchEvent(CreditChargeEvent.AttendanceFinished)
                }
        }

        /**
         * 서버 상품 목록과 Google Play 가격을 함께 받는다. 한쪽에만 있는 상품은 팔 수 없어 뺀다.
         * 어느 쪽이든 받지 못하면 고정 가격으로 대신하지 않고 실패로 둔다.
         */
        private suspend fun loadProducts() {
            if (productsJob?.isActive == true) return
            dispatchEvent(CreditChargeEvent.ProductsChanged(CreditProductsUiState.Loading))
            productsJob =
                viewModelScope.launch {
                    val products = (purchaseRepository.products() as? DomainResult.Success)?.value
                    val prices = products?.let { list -> storeBilling.prices(list.map { it.productId }) }
                    val items =
                        products.orEmpty().mapNotNull { product ->
                            prices?.get(product.productId)?.let { price -> PurchasableProduct(product, price) }
                        }
                    val state =
                        if (items.isEmpty()) {
                            CreditProductsUiState.Failed
                        } else {
                            CreditProductsUiState.Loaded(
                                items,
                            )
                        }
                    dispatchEvent(CreditChargeEvent.ProductsChanged(state))
                }
        }

        /**
         * 결제 화면을 띄운다. 결과는 [onPurchaseOutcome]으로 온다. 결과가 올 때까지 가격 버튼을 잠근다.
         * 띄우기까지는 작업이, 띄운 뒤 결과까지는 상태가 두 번째 결제를 막는다.
         */
        private suspend fun purchase(productId: String) {
            if (purchaseJob?.isActive == true || uiState.value.purchasingProductId != null) return
            val memberId = userProfileRepository.profile.value?.id
            if (memberId == null) {
                dispatchEffect(CreditChargeEffect.PurchaseFailed)
                return
            }
            purchaseJob =
                viewModelScope.launch {
                    dispatchEvent(CreditChargeEvent.PurchaseStarted(productId))
                    if (!purchaseCrediting.launchPurchase(productId, memberId)) {
                        dispatchEvent(CreditChargeEvent.PurchaseSettled)
                        dispatchEffect(CreditChargeEffect.PurchaseFailed)
                    }
                }
        }

        private suspend fun onPurchaseOutcome(outcome: PurchaseOutcome) {
            dispatchEvent(CreditChargeEvent.PurchaseSettled)
            val effect =
                when (outcome) {
                    is PurchaseOutcome.Credited ->
                        CreditChargeEffect.PurchaseCredited(
                            totalCreditsOf(outcome.productId),
                        )
                    PurchaseOutcome.Confirming -> CreditChargeEffect.PurchaseConfirming
                    PurchaseOutcome.Pending -> CreditChargeEffect.PurchasePending
                    PurchaseOutcome.Rejected -> CreditChargeEffect.PurchaseRejected
                    PurchaseOutcome.Failed -> CreditChargeEffect.PurchaseFailed
                    // 사용자가 결제 화면을 닫았다. 안내 없이 잠금만 푼다.
                    PurchaseOutcome.Cancelled -> null
                }
            effect?.let { dispatchEffect(it) }
        }

        private fun totalCreditsOf(productId: String): Long? =
            (uiState.value.products as? CreditProductsUiState.Loaded)
                ?.items
                ?.firstOrNull { it.product.productId == productId }
                ?.product
                ?.totalCredits

        /**
         * 잔액은 채팅·제작에서 바뀌므로 화면이 보일 때 다시 읽는다. 다만 같은 요청이 구성 변경으로도
         * 오므로 방금 읽었으면 건너뛴다(마이 탭과 같은 간격).
         */
        private fun refreshBalanceIfStale() {
            val lastRefresh = lastRefreshMark
            if (lastRefresh != null && lastRefresh.elapsedNow() < REFRESH_MIN_INTERVAL) return
            lastRefreshMark = TimeSource.Monotonic.markNow()
            viewModelScope.launch { refreshProfileInOrder() }
        }

        private suspend fun refreshProfileInOrder() = profileRefreshes.withLock { userProfileRepository.refresh() }

        private companion object {
            val REFRESH_MIN_INTERVAL = 5.seconds
        }
    }
