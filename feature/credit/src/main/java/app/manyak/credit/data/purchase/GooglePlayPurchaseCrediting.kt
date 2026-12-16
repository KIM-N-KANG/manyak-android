package app.manyak.credit.data.purchase

import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.entity.CreditPurchaseFailure
import app.manyak.analytics.entity.CreditPurchaseSource
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.user.UserProfileRepository
import app.manyak.credit.domain.CreditPurchaseRepository
import app.manyak.credit.domain.PurchaseCrediting
import app.manyak.credit.domain.StoreBilling
import app.manyak.credit.domain.purchaseAccountIdOf
import app.manyak.credit.entity.PurchaseOutcome
import app.manyak.credit.entity.StorePurchase
import app.manyak.credit.entity.StorePurchaseResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Google Play 결제를 시작하고 결제 완료 구매를 서버에 적립한다.
 *
 * 적립 요청은 같은 토큰을 다시 보내도 같은 주문으로 끝나므로, 응답을 받지 못하면 같은 본문을 다시
 * 보낸다. 다만 같은 토큰을 동시에 두 번 보내지는 않는다.
 *
 * 구매 분석 이벤트도 여기서 보낸다. 결제 결과, 결제 대기 뒤 완료, 재전송이 모두 이 객체를 지나므로
 * 구매 탭을 떠난 뒤 끝난 적립도 세고, 같은 거래의 완료를 한 번만 보낼 수 있다.
 */
@Singleton
class GooglePlayPurchaseCrediting
    @Inject
    constructor(
        private val store: StoreBilling,
        private val repository: CreditPurchaseRepository,
        private val profileRepository: UserProfileRepository,
        private val rejected: RejectedPurchaseStore,
        private val analytics: Analytics,
    ) : PurchaseCrediting {
        private val outcomeFlow = MutableSharedFlow<PurchaseOutcome>(extraBufferCapacity = OUTCOME_BUFFER)

        override val outcomes: Flow<PurchaseOutcome> = outcomeFlow.asSharedFlow()

        /**
         * 보내는 중인 구매. 결제 결과가 보내던 구매에 합류하는 일과 전송이 끝나 빠지는 일을 [sendingLock] 안에서만
         * 하므로, 합류는 끝나기 전이라 보내던 쪽이 안내하거나 끝난 뒤라 새 전송이 안내한다.
         */
        private val sending = mutableMapOf<String, Sending>()
        private val sendingLock = Mutex()

        /** 결과를 기다리는 결제. 결제 결과가 오면 비운다. */
        private val attempt = AtomicReference<Attempt?>(null)

        /** 이 실행에서 적립된 구매. Google Play 조회에 잠시 남아 다시 보내도 완료 안내와 이벤트는 한 번이다. */
        private val credited = ConcurrentHashMap.newKeySet<String>()

        /** 결제 대기로 끝난 구매. 승인되어 오면 그사이 연 같은 상품의 결제와 헷갈리지 않게 재전송으로 센다. */
        private val pendingApproval = ConcurrentHashMap.newKeySet<String>()

        override suspend fun launchPurchase(
            productId: String,
            memberId: String,
        ): Boolean {
            val launching = Attempt(productId, purchaseAccountIdOf(memberId))
            attempt.set(launching)
            analytics.track(AnalyticsEvent.CreditPurchaseRequested(productId))
            var launched = false
            try {
                launched = store.launchPurchase(productId, launching.accountId)
            } finally {
                // 연결을 기다리다 화면을 떠나 취소돼도 결제 화면을 띄우지 못한 것과 같다.
                if (!launched && attempt.compareAndSet(launching, null)) {
                    analytics.track(AnalyticsEvent.CreditPurchaseFailed(productId, CreditPurchaseFailure.STORE_ERROR))
                }
            }
            return launched
        }

        override suspend fun serve(
            memberId: String,
            resendTriggers: Flow<Unit>,
        ) = coroutineScope {
            val accountId = purchaseAccountIdOf(memberId)
            launch {
                store.purchaseResults.collect { result -> onStoreResult(result, accountId) }
            }
            resendTriggers.onStart { emit(Unit) }.collect { resendPurchased(accountId) }
        }

        private suspend fun CoroutineScope.onStoreResult(
            result: StorePurchaseResult,
            accountId: String,
        ) {
            // 결제 화면을 띄운 화면은 결과가 와야 잠금을 푼다. 보낼 구매가 없어도 결과를 하나 낸다.
            when (result) {
                is StorePurchaseResult.Purchased -> {
                    val sendable = result.purchases.filter { it.isSendableFor(accountId) }
                    if (sendable.isEmpty()) {
                        // 다른 회원의 구매는 이 회원의 이벤트로 보내지 않는다.
                        result.purchases.forEach { takeAttempt(accountId, it) }
                        outcomeFlow.emit(PurchaseOutcome.Rejected)
                    }
                    sendable.forEach { purchase ->
                        // 결제 대기였다가 승인된 구매처럼 기다리던 결제가 없으면 재전송으로 센다.
                        send(purchase, fromPurchase = takeAttempt(accountId, purchase) != null)
                    }
                }

                is StorePurchaseResult.Pending -> {
                    pendingApproval.addAll(result.purchaseTokens)
                    failAttempt(accountId, CreditPurchaseFailure.PENDING)
                    outcomeFlow.emit(PurchaseOutcome.Pending)
                }

                StorePurchaseResult.Cancelled -> {
                    failAttempt(accountId, CreditPurchaseFailure.CANCELED)
                    outcomeFlow.emit(PurchaseOutcome.Cancelled)
                }

                StorePurchaseResult.Failed -> {
                    failAttempt(accountId, CreditPurchaseFailure.STORE_ERROR)
                    outcomeFlow.emit(PurchaseOutcome.Failed)
                }

                // 같은 상품의 적립 전 구매가 남아 있다. 새로 결제하지 않고 남은 구매를 보낸다. 이번 결제는
                // 스토어 오류로 끝났고, 남은 구매는 이전 결제라 적립되면 재전송으로 센다.
                StorePurchaseResult.AlreadyOwned -> {
                    failAttempt(accountId, CreditPurchaseFailure.STORE_ERROR)
                    val purchased = store.purchasedPurchases()
                    val sendable = purchased?.filter { it.isSendableFor(accountId) }.orEmpty()
                    when {
                        purchased == null -> outcomeFlow.emit(PurchaseOutcome.Failed)
                        // 다른 회원의 구매이거나 이미 거절된 구매라 이 회원으로는 적립할 수 없다.
                        sendable.isEmpty() -> outcomeFlow.emit(PurchaseOutcome.Rejected)
                        else -> {
                            outcomeFlow.emit(PurchaseOutcome.Confirming)
                            sendable.forEach { send(it) }
                        }
                    }
                }
            }
        }

        private suspend fun CoroutineScope.resendPurchased(accountId: String) {
            store.purchasedPurchases()?.filter { it.isSendableFor(accountId) }?.forEach { send(it) }
        }

        /**
         * 기다리던 결제를 꺼낸다. [purchase]를 주면 그 상품의 결제일 때만 꺼내고, 결제 대기였다가 승인된
         * 구매면 그사이 연 같은 상품의 결제를 남겨 둔다. 다른 회원이 연 결제는 꺼내기만 하고 돌려주지 않는다.
         */
        private fun takeAttempt(
            accountId: String,
            purchase: StorePurchase? = null,
        ): Attempt? {
            val approvedLater = purchase != null && pendingApproval.remove(purchase.purchaseToken)
            val waiting = attempt.get()
            val sameProduct = purchase == null || waiting?.productId == purchase.productId
            val matches = waiting != null && !approvedLater && sameProduct
            if (!matches || !attempt.compareAndSet(waiting, null)) return null
            return waiting?.takeIf { it.accountId == accountId }
        }

        private fun failAttempt(
            accountId: String,
            reason: CreditPurchaseFailure,
        ) {
            takeAttempt(accountId)?.let { analytics.track(AnalyticsEvent.CreditPurchaseFailed(it.productId, reason)) }
        }

        /** 다른 회원이 결제한 구매와 이미 거절된 구매는 보내지 않는다. */
        private fun StorePurchase.isSendableFor(accountId: String): Boolean =
            (this.accountId == null || this.accountId == accountId) && !rejected.contains(purchaseToken)

        /** 같은 구매를 이미 보내는 중이면 그쪽이 결과와 이벤트를 낸다. */
        private suspend fun CoroutineScope.send(
            purchase: StorePurchase,
            fromPurchase: Boolean = false,
        ) {
            val token = purchase.purchaseToken
            val state =
                sendingLock.withLock {
                    val current = sending[token]
                    if (current == null) return@withLock Sending(fromPurchase).also { sending[token] = it }
                    if (fromPurchase) {
                        current.fromPurchase = true
                        // 다시 보내려고 기다리는 중이면 다음 실패까지 기다리지 않고 알려 결제 잠금을 푼다.
                        // 이미 적립을 알린 구매에는 확인 중을 내지 않는다.
                        if (current.retrying && token !in credited && current.confirmOnce()) {
                            outcomeFlow.emit(PurchaseOutcome.Confirming)
                        }
                    }
                    null
                } ?: return
            // 시작 전에 취소되면 finally가 돌지 않아 보내는 중으로 남으므로 바로 시작한다.
            launch(start = CoroutineStart.UNDISPATCHED) {
                var result: CreditResult? = null
                try {
                    result = sendUntilSettled(purchase, state)
                } finally {
                    // 회원이 바뀌어 멈춘 결제는 끝 이벤트가 없고, 원래 회원이 돌아와 적립되면 재전송이다.
                    withContext(NonCancellable) { finish(purchase, state, result) }
                }
            }
        }

        /**
         * 응답을 받을 때까지 간격을 늘려 가며 다시 보낸다. 끝까지 받지 못하면 멈추고 다음 재전송
         * 시점(포그라운드 복귀, 앱 시작)에 다시 보낸다.
         *
         * 화면 안내는 이번 결제의 구매와 처음 적립된 구매에만 낸다. 사용자가 지금 결제하지 않은 재전송의
         * 실패나 같은 구매의 두 번째 적립을 결제 결과처럼 알리지 않는다.
         */
        private suspend fun sendUntilSettled(
            purchase: StorePurchase,
            state: Sending,
        ): CreditResult {
            val token = purchase.purchaseToken
            var backoff = INITIAL_BACKOFF
            repeat(MAX_ATTEMPTS) { round ->
                val result = repository.creditGooglePlayPurchase(purchase.productId, token)
                val error =
                    when (result) {
                        is DomainResult.Success -> {
                            // 합류한 결제가 확인 중을 적립 완료 뒤에 받지 않게 같은 잠금에서 정한다.
                            val first =
                                sendingLock.withLock {
                                    credited.add(token).also { first ->
                                        if (first) outcomeFlow.emit(PurchaseOutcome.Credited(purchase.productId))
                                    }
                                }
                            profileRepository.refresh()
                            return if (first) CreditResult.CREDITED else CreditResult.CREDITED_AGAIN
                        }

                        is DomainResult.Failure -> result.error
                    }
                when (error.settlement()) {
                    Settlement.REJECTED -> {
                        rejected.add(token)
                        return CreditResult.REJECTED
                    }

                    // 세션 종료 흐름이 맡는다. 다음 회원 세션에서 다시 보낸다.
                    Settlement.STOP -> return CreditResult.SESSION_ENDING

                    Settlement.RETRY -> {
                        sendingLock.withLock {
                            state.retrying = true
                            if (state.fromPurchase && state.confirmOnce()) outcomeFlow.emit(PurchaseOutcome.Confirming)
                        }
                        if (round < MAX_ATTEMPTS - 1) {
                            delay(backoff)
                            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF)
                        }
                    }
                }
            }
            return CreditResult.UNCONFIRMED
        }

        /**
         * 보내는 중인 구매에서 빼고, 이 실행의 결제였으면 거절과 중단을 알린다. 끝난 적립은 분석 이벤트로
         * 보내며 실패는 이 실행의 결제가 처음 보낸 적립에서만 보낸다. 취소돼 [result]가 없으면 아무것도 내지 않는다.
         */
        private suspend fun finish(
            purchase: StorePurchase,
            state: Sending,
            result: CreditResult?,
        ) {
            val fromPurchase =
                sendingLock.withLock {
                    sending.remove(purchase.purchaseToken)
                    if (state.fromPurchase) {
                        when (result) {
                            CreditResult.REJECTED -> outcomeFlow.emit(PurchaseOutcome.Rejected)
                            CreditResult.SESSION_ENDING -> outcomeFlow.emit(PurchaseOutcome.Failed)
                            else -> Unit
                        }
                    }
                    state.fromPurchase
                }
            val event =
                when (result) {
                    null -> null

                    CreditResult.CREDITED -> {
                        val source = if (fromPurchase) CreditPurchaseSource.PURCHASE else CreditPurchaseSource.RESEND
                        AnalyticsEvent.CreditPurchaseSucceeded(purchase.productId, source)
                    }

                    CreditResult.CREDITED_AGAIN -> null

                    CreditResult.REJECTED ->
                        AnalyticsEvent
                            .CreditPurchaseFailed(purchase.productId, CreditPurchaseFailure.REJECTED)
                            .takeIf { fromPurchase }

                    CreditResult.UNCONFIRMED ->
                        AnalyticsEvent
                            .CreditPurchaseFailed(purchase.productId, CreditPurchaseFailure.UNCONFIRMED)
                            .takeIf { fromPurchase }

                    // 인증이 끝나 로그아웃으로 이어진다. 회원이 바뀐 결제처럼 끝 이벤트를 보내지 않는다.
                    CreditResult.SESSION_ENDING -> null
                }
            event?.let(analytics::track)
        }

        private data class Attempt(
            val productId: String,
            val accountId: String,
        )

        /** 보내는 중인 구매 하나. [sendingLock] 안에서만 읽고 바꾼다. */
        private class Sending(
            /** 이 실행의 결제로 받아 결제 결과를 기다린다. 그 결과만 결제의 끝 이벤트가 된다. */
            var fromPurchase: Boolean,
        ) {
            /** 응답을 받지 못해 다시 보내는 중이다. */
            var retrying = false

            private var confirmed = false

            /** 결제에 확인 중을 한 번만 알리도록 처음 부를 때만 true다. */
            fun confirmOnce(): Boolean = !confirmed.also { confirmed = true }
        }

        private enum class CreditResult { CREDITED, CREDITED_AGAIN, REJECTED, UNCONFIRMED, SESSION_ENDING }

        private enum class Settlement { RETRY, REJECTED, STOP }

        private fun DomainError.settlement(): Settlement =
            when (this) {
                DomainError.Unauthorized, DomainError.AccountSuspended -> Settlement.STOP
                is DomainError.Server ->
                    if (status in CLIENT_ERRORS && status !in RETRYABLE_CLIENT_ERRORS) {
                        Settlement.REJECTED
                    } else {
                        Settlement.RETRY
                    }

                else -> Settlement.RETRY
            }

        private companion object {
            const val OUTCOME_BUFFER = 8
            const val MAX_ATTEMPTS = 6
            val INITIAL_BACKOFF: Duration = 2.seconds
            val MAX_BACKOFF: Duration = 60.seconds
            val CLIENT_ERRORS = 400..499
            val RETRYABLE_CLIENT_ERRORS = setOf(408, 429)
        }
    }
