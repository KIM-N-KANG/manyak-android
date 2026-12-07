package app.manyak.credit.data.purchase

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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Google Play 결제 완료 구매를 서버에 적립한다.
 *
 * 적립 요청은 같은 토큰을 다시 보내도 같은 주문으로 끝나므로, 응답을 받지 못하면 같은 본문을 다시
 * 보낸다. 다만 같은 토큰을 동시에 두 번 보내지는 않는다.
 */
@Singleton
class GooglePlayPurchaseCrediting
    @Inject
    constructor(
        private val store: StoreBilling,
        private val repository: CreditPurchaseRepository,
        private val profileRepository: UserProfileRepository,
        private val rejected: RejectedPurchaseStore,
    ) : PurchaseCrediting {
        private val outcomeFlow = MutableSharedFlow<PurchaseOutcome>(extraBufferCapacity = OUTCOME_BUFFER)

        override val outcomes: Flow<PurchaseOutcome> = outcomeFlow.asSharedFlow()

        private val inFlight = ConcurrentHashMap.newKeySet<String>()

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
                    if (sendable.isEmpty()) outcomeFlow.emit(PurchaseOutcome.Rejected)
                    sendable.forEach { send(it) }
                }

                StorePurchaseResult.Pending -> outcomeFlow.emit(PurchaseOutcome.Pending)
                StorePurchaseResult.Cancelled -> outcomeFlow.emit(PurchaseOutcome.Cancelled)
                StorePurchaseResult.Failed -> outcomeFlow.emit(PurchaseOutcome.Failed)
                // 같은 상품의 적립 전 구매가 남아 있다. 새로 결제하지 않고 남은 구매를 보낸다.
                StorePurchaseResult.AlreadyOwned -> {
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

        /** 다른 회원이 결제한 구매와 이미 거절된 구매는 보내지 않는다. */
        private fun StorePurchase.isSendableFor(accountId: String): Boolean =
            (this.accountId == null || this.accountId == accountId) && !rejected.contains(purchaseToken)

        /** 같은 구매를 이미 보내는 중이면 그쪽이 결과를 낸다. */
        private fun CoroutineScope.send(purchase: StorePurchase) {
            if (!inFlight.add(purchase.purchaseToken)) return
            launch {
                try {
                    sendUntilSettled(purchase)
                } finally {
                    inFlight.remove(purchase.purchaseToken)
                }
            }
        }

        /**
         * 응답을 받을 때까지 간격을 늘려 가며 다시 보낸다. 끝까지 받지 못하면 멈추고 다음 재전송
         * 시점(포그라운드 복귀, 앱 시작)에 다시 보낸다.
         */
        private suspend fun sendUntilSettled(purchase: StorePurchase) {
            var backoff = INITIAL_BACKOFF
            repeat(MAX_ATTEMPTS) { attempt ->
                val result = repository.creditGooglePlayPurchase(purchase.productId, purchase.purchaseToken)
                val error =
                    when (result) {
                        is DomainResult.Success -> {
                            outcomeFlow.emit(PurchaseOutcome.Credited(purchase.productId))
                            profileRepository.refresh()
                            return
                        }

                        is DomainResult.Failure -> result.error
                    }
                when (error.settlement()) {
                    Settlement.REJECTED -> {
                        rejected.add(purchase.purchaseToken)
                        outcomeFlow.emit(PurchaseOutcome.Rejected)
                        return
                    }

                    // 세션 종료 흐름이 맡는다. 다음 회원 세션에서 다시 보낸다.
                    Settlement.STOP -> {
                        outcomeFlow.emit(PurchaseOutcome.Failed)
                        return
                    }

                    Settlement.RETRY -> {
                        if (attempt == 0) outcomeFlow.emit(PurchaseOutcome.Confirming)
                        if (attempt < MAX_ATTEMPTS - 1) {
                            delay(backoff)
                            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF)
                        }
                    }
                }
            }
        }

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
