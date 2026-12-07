package app.manyak.credit.data.purchase

import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.credit.FakeCreditPurchaseRepository
import app.manyak.credit.FakeStoreBilling
import app.manyak.credit.domain.purchaseAccountIdOf
import app.manyak.credit.entity.PurchaseOutcome
import app.manyak.credit.entity.StorePurchase
import app.manyak.credit.entity.StorePurchaseResult
import app.manyak.credit.presentation.FakeChargeProfileRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 적립 요청의 재전송, 중복 방지, 거절 기억과 회원 구분. */
@OptIn(ExperimentalCoroutinesApi::class)
class GooglePlayPurchaseCreditingTest {
    private val member = "8F2C1A4E-0000-4000-8000-000000000001"
    private val accountId = purchaseAccountIdOf(member)

    @Test
    fun `시작하면 소비되지 않은 결제 완료 구매를 보내고 적립되면 프로필을 다시 읽는다`() =
        runTest {
            val fixture = fixture(purchased = listOf(purchase("t1")))

            fixture.serve(this)

            assertEquals(listOf("t1"), fixture.repository.creditedTokens)
            assertEquals(listOf(PurchaseOutcome.Credited("credit_1000")), fixture.outcomes)
            assertEquals(1, fixture.profile.refreshCount)
        }

    @Test
    fun `다른 회원이 결제한 구매는 보내지 않는다`() =
        runTest {
            val fixture = fixture(purchased = listOf(purchase("t1", accountId = purchaseAccountIdOf("someone-else"))))

            fixture.serve(this)

            assertTrue(fixture.repository.creditedTokens.isEmpty())
        }

    @Test
    fun `400을 받으면 거절로 기억하고 같은 로그인 상태에서 다시 보내지 않는다`() =
        runTest {
            val fixture = fixture(purchased = listOf(purchase("t1")))
            fixture.repository.creditResults += DomainResult.Failure(DomainError.Server(400, null, null))

            fixture.serve(this)
            fixture.triggers.emit(Unit)
            runCurrent()

            assertEquals(listOf("t1"), fixture.repository.creditedTokens)
            assertEquals(listOf(PurchaseOutcome.Rejected), fixture.outcomes)
            assertTrue(fixture.rejected.contains("t1"))
        }

    @Test
    fun `5xx와 응답 유실은 간격을 두고 같은 구매를 다시 보낸다`() =
        runTest {
            val fixture = fixture(purchased = listOf(purchase("t1")))
            fixture.repository.creditResults += DomainResult.Failure(DomainError.Server(502, null, null))
            fixture.repository.creditResults += DomainResult.Failure(DomainError.Network)

            fixture.serve(this)
            advanceTimeBy(2_001)
            advanceTimeBy(4_001)

            assertEquals(listOf("t1", "t1", "t1"), fixture.repository.creditedTokens)
            assertEquals(listOf(PurchaseOutcome.Confirming, PurchaseOutcome.Credited("credit_1000")), fixture.outcomes)
        }

    @Test
    fun `같은 구매를 보내는 중이면 다시 보내지 않는다`() =
        runTest {
            val fixture = fixture(purchased = listOf(purchase("t1")))
            fixture.repository.creditResults += DomainResult.Failure(DomainError.Server(503, null, null))

            fixture.serve(this)
            fixture.triggers.emit(Unit)
            runCurrent()

            assertEquals(listOf("t1"), fixture.repository.creditedTokens)
        }

    @Test
    fun `결제 화면에서 완료된 구매를 보내고 취소와 대기는 그대로 알린다`() =
        runTest {
            val fixture = fixture()
            fixture.serve(this)

            fixture.billing.results.emit(
                StorePurchaseResult.Purchased(listOf(purchase("t2", productId = "credit_5000"))),
            )
            fixture.billing.results.emit(StorePurchaseResult.Cancelled)
            fixture.billing.results.emit(StorePurchaseResult.Pending)
            runCurrent()

            assertEquals(listOf("t2"), fixture.repository.creditedTokens)
            assertEquals(
                setOf(PurchaseOutcome.Credited("credit_5000"), PurchaseOutcome.Cancelled, PurchaseOutcome.Pending),
                fixture.outcomes.toSet(),
            )
        }

    @Test
    fun `이미 가진 상품이면 남은 구매를 다시 보낸다`() =
        runTest {
            val fixture = fixture()
            fixture.serve(this)
            fixture.billing.purchased = listOf(purchase("t3"))

            fixture.billing.results.emit(StorePurchaseResult.AlreadyOwned)
            runCurrent()

            assertEquals(listOf("t3"), fixture.repository.creditedTokens)
            assertEquals(listOf(PurchaseOutcome.Confirming, PurchaseOutcome.Credited("credit_1000")), fixture.outcomes)
        }

    @Test
    fun `이미 가진 상품이 이 회원의 구매가 아니면 확인할 수 없다고 알린다`() =
        runTest {
            val fixture = fixture()
            fixture.serve(this)
            fixture.billing.purchased = listOf(purchase("t4", accountId = purchaseAccountIdOf("someone-else")))

            fixture.billing.results.emit(StorePurchaseResult.AlreadyOwned)
            runCurrent()

            assertTrue(fixture.repository.creditedTokens.isEmpty())
            assertEquals(listOf(PurchaseOutcome.Rejected), fixture.outcomes)
        }

    @Test
    fun `결제 화면의 구매를 보낼 수 없으면 확인할 수 없다고 알린다`() =
        runTest {
            val fixture = fixture()
            fixture.rejected.add("t5")
            fixture.serve(this)

            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t5"))))
            runCurrent()

            assertTrue(fixture.repository.creditedTokens.isEmpty())
            assertEquals(listOf(PurchaseOutcome.Rejected), fixture.outcomes)
        }

    @Test
    fun `인증이 거절되면 다시 보내지 않고 실패로 멈춘다`() =
        runTest {
            val fixture = fixture(purchased = listOf(purchase("t1")))
            fixture.repository.creditResults += DomainResult.Failure(DomainError.Unauthorized)

            fixture.serve(this)
            advanceTimeBy(60_000)

            assertEquals(listOf("t1"), fixture.repository.creditedTokens)
            assertEquals(listOf(PurchaseOutcome.Failed), fixture.outcomes)
            assertTrue(!fixture.rejected.contains("t1"))
        }

    private fun purchase(
        token: String,
        productId: String = "credit_1000",
        accountId: String? = this.accountId,
    ) = StorePurchase(productId = productId, purchaseToken = token, accountId = accountId)

    private inner class Fixture(
        val billing: FakeStoreBilling,
        val repository: FakeCreditPurchaseRepository,
        val profile: FakeChargeProfileRepository,
        val rejected: RejectedPurchaseStore,
    ) {
        val triggers = MutableSharedFlow<Unit>()
        val outcomes = mutableListOf<PurchaseOutcome>()
        private val crediting = GooglePlayPurchaseCrediting(billing, repository, profile, rejected)

        /** 결과 수집을 먼저 붙이고 회원 적립을 배경에서 시작한다. */
        fun serve(scope: TestScope) {
            scope.backgroundScope.launch { crediting.outcomes.collect { outcomes += it } }
            scope.runCurrent()
            scope.backgroundScope.launch { crediting.serve(member, triggers) }
            scope.runCurrent()
        }
    }

    private fun fixture(purchased: List<StorePurchase> = emptyList()) =
        Fixture(
            billing = FakeStoreBilling(purchased = purchased),
            repository = FakeCreditPurchaseRepository(),
            profile = FakeChargeProfileRepository(attendedToday = false),
            rejected = RejectedPurchaseStore(),
        )
}
