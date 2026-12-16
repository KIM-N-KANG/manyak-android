package app.manyak.credit

import app.manyak.common.domain.error.DomainResult
import app.manyak.credit.domain.CreditPurchaseRepository
import app.manyak.credit.domain.PurchaseCrediting
import app.manyak.credit.domain.StoreBilling
import app.manyak.credit.entity.CreditProduct
import app.manyak.credit.entity.PurchaseOutcome
import app.manyak.credit.entity.StorePurchase
import app.manyak.credit.entity.StorePurchaseResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

internal val sampleProducts =
    listOf(
        CreditProduct("credit_1000", baseCredits = 1000, bonusCredits = 0, totalCredits = 1000),
        CreditProduct("credit_5000", baseCredits = 5000, bonusCredits = 250, totalCredits = 5250),
    )

internal class FakeStoreBilling(
    var prices: Map<String, String>? = mapOf("credit_1000" to "₩1,100", "credit_5000" to "₩5,500"),
    var launchResult: Boolean = true,
    var purchased: List<StorePurchase>? = emptyList(),
) : StoreBilling {
    /** 주면 결제 화면을 띄우기 전에 이 값을 기다린다. Google Play 연결을 기다리는 동안을 흉내 낸다. */
    var launchGate: CompletableDeferred<Unit>? = null

    val results = MutableSharedFlow<StorePurchaseResult>(extraBufferCapacity = 8)

    override val purchaseResults: Flow<StorePurchaseResult> = results

    val launched = mutableListOf<Pair<String, String>>()

    var purchasedQueries = 0
        private set

    override suspend fun prices(productIds: List<String>): Map<String, String>? =
        prices?.filterKeys { it in productIds }

    override suspend fun launchPurchase(
        productId: String,
        accountId: String,
    ): Boolean {
        launched += productId to accountId
        launchGate?.await()
        return launchResult
    }

    override suspend fun purchasedPurchases(): List<StorePurchase>? {
        purchasedQueries++
        return purchased
    }
}

internal class FakeCreditPurchaseRepository(
    var products: DomainResult<List<CreditProduct>> = DomainResult.Success(sampleProducts),
) : CreditPurchaseRepository {
    /** 차례로 돌려줄 적립 결과. 비면 성공이다. */
    val creditResults = ArrayDeque<DomainResult<Unit>>()

    val creditedTokens = mutableListOf<String>()

    var productRequests = 0
        private set

    override suspend fun products(): DomainResult<List<CreditProduct>> {
        productRequests++
        return products
    }

    override suspend fun creditGooglePlayPurchase(
        productId: String,
        purchaseToken: String,
    ): DomainResult<Unit> {
        creditedTokens += purchaseToken
        return creditResults.removeFirstOrNull() ?: DomainResult.Success(Unit)
    }
}

internal class FakePurchaseCrediting(
    var launchResult: Boolean = true,
) : PurchaseCrediting {
    val outcomeFlow = MutableSharedFlow<PurchaseOutcome>(extraBufferCapacity = 8)

    override val outcomes: Flow<PurchaseOutcome> = outcomeFlow

    /** 결제를 띄운 상품과 회원 ID. */
    val launched = mutableListOf<Pair<String, String>>()

    /** 주면 결제 화면을 띄우기 전에 이 값을 기다린다. Google Play 연결을 기다리는 동안을 흉내 낸다. */
    var launchGate: CompletableDeferred<Unit>? = null

    override suspend fun launchPurchase(
        productId: String,
        memberId: String,
    ): Boolean {
        launched += productId to memberId
        launchGate?.await()
        return launchResult
    }

    override suspend fun serve(
        memberId: String,
        resendTriggers: Flow<Unit>,
    ) = Unit
}
