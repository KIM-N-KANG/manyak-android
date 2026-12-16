package app.manyak.credit.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.credit.AttendanceResult
import app.manyak.common.entity.credit.CreditTransactionPage
import app.manyak.credit.FakeCreditPurchaseRepository
import app.manyak.credit.FakePurchaseCrediting
import app.manyak.credit.FakeStoreBilling
import app.manyak.credit.domain.CreditRepository
import app.manyak.credit.entity.PurchaseOutcome
import app.manyak.credit.sampleProducts
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 구매 탭의 상품 조회와 결제 시작, 결과 안내. 적립 자체는 앱 범위 객체가 맡는다. */
@OptIn(ExperimentalCoroutinesApi::class)
class CreditPurchaseViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `화면이 보이면 서버 상품에 Google Play 가격을 붙이고 한쪽에만 있는 상품은 뺀다`() =
        runTest {
            val fixture = fixture(billing = FakeStoreBilling(prices = mapOf("credit_5000" to "₩5,500")))

            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()

            val products = fixture.viewModel.uiState.value.products as CreditProductsUiState.Loaded
            assertEquals(listOf("credit_5000"), products.items.map { it.product.productId })
            assertEquals("₩5,500", products.items.single().formattedPrice)
        }

    @Test
    fun `서버 상품을 받지 못하면 실패로 두고 다시 시도하면 다시 읽는다`() =
        runTest {
            val repository = FakeCreditPurchaseRepository(products = DomainResult.Failure(DomainError.Network))
            val fixture = fixture(repository = repository)

            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()
            assertEquals(CreditProductsUiState.Failed, fixture.viewModel.uiState.value.products)

            repository.products = DomainResult.Success(sampleProducts)
            fixture.viewModel.onIntent(CreditChargeIntent.RetryProducts)
            advanceUntilIdle()

            assertEquals(2, repository.productRequests)
            assertTrue(fixture.viewModel.uiState.value.products is CreditProductsUiState.Loaded)
        }

    @Test
    fun `Google Play 가격을 받지 못하면 고정 가격 없이 실패다`() =
        runTest {
            val fixture = fixture(billing = FakeStoreBilling(prices = null))

            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()

            assertEquals(CreditProductsUiState.Failed, fixture.viewModel.uiState.value.products)
        }

    @Test
    fun `상품을 고르면 회원 식별값으로 결제를 시작하고 결과가 올 때까지 다른 구매를 막는다`() =
        runTest {
            val fixture = fixture()
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()

            fixture.viewModel.onIntent(CreditChargeIntent.Purchase("credit_1000"))
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreditChargeIntent.Purchase("credit_5000"))
            advanceUntilIdle()

            assertEquals(listOf("credit_1000" to "user-1"), fixture.crediting.launched)
            assertEquals("credit_1000", fixture.viewModel.uiState.value.purchasingProductId)
        }

    @Test
    fun `결제 화면을 띄우지 못하면 잠금을 풀고 실패를 알린다`() =
        runTest {
            val fixture = fixture(crediting = FakePurchaseCrediting(launchResult = false))
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()

            fixture.viewModel.onIntent(CreditChargeIntent.Purchase("credit_1000"))
            advanceUntilIdle()

            assertNull(fixture.viewModel.uiState.value.purchasingProductId)
            assertEquals(CreditChargeEffect.PurchaseFailed, fixture.viewModel.uiEffect.first())
        }

    @Test
    fun `적립되면 잠금을 풀고 상품의 적립 총량으로 안내한다`() =
        runTest {
            val fixture = fixture()
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreditChargeIntent.Purchase("credit_5000"))
            advanceUntilIdle()

            fixture.crediting.outcomeFlow.emit(PurchaseOutcome.Credited("credit_5000"))
            advanceUntilIdle()

            assertNull(fixture.viewModel.uiState.value.purchasingProductId)
            assertEquals(CreditChargeEffect.PurchaseCredited(5250), fixture.viewModel.uiEffect.first())
        }

    @Test
    fun `결제를 취소하면 안내 없이 잠금만 푼다`() =
        runTest {
            val fixture = fixture()
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreditChargeIntent.Purchase("credit_1000"))
            advanceUntilIdle()

            fixture.crediting.outcomeFlow.emit(PurchaseOutcome.Cancelled)
            advanceUntilIdle()

            assertNull(fixture.viewModel.uiState.value.purchasingProductId)
            assertNull(withTimeoutOrNull(EFFECT_WAIT_MS) { fixture.viewModel.uiEffect.first() })
        }

    @Test
    fun `결제 대기는 잠금을 풀고 승인 뒤 충전된다고 알린다`() =
        runTest {
            val fixture = fixture()
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreditChargeIntent.Purchase("credit_1000"))
            advanceUntilIdle()

            fixture.crediting.outcomeFlow.emit(PurchaseOutcome.Pending)
            advanceUntilIdle()

            assertNull(fixture.viewModel.uiState.value.purchasingProductId)
            assertEquals(CreditChargeEffect.PurchasePending, fixture.viewModel.uiEffect.first())
        }

    @Test
    fun `결과 없이 화면이 다시 앞에 오면 가격 버튼 잠금을 푼다`() =
        runTest {
            val fixture = fixture()
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreditChargeIntent.Purchase("credit_1000"))
            advanceUntilIdle()

            fixture.viewModel.onIntent(CreditChargeIntent.ScreenResumed)
            advanceUntilIdle()

            assertNull(fixture.viewModel.uiState.value.purchasingProductId)
        }

    @Test
    fun `가격 버튼을 같은 프레임에 두 번 눌러도 결제 화면은 한 번만 띄운다`() =
        runTest {
            val fixture = fixture()
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()

            fixture.viewModel.onIntent(CreditChargeIntent.Purchase("credit_1000"))
            fixture.viewModel.onIntent(CreditChargeIntent.Purchase("credit_5000"))
            advanceUntilIdle()

            assertEquals(listOf("credit_1000" to "user-1"), fixture.crediting.launched)
        }

    @Test
    fun `Google Play 연결을 기다리는 동안에도 다른 입력을 처리하고 화면 복귀로 잠금을 풀지 않는다`() =
        runTest {
            val repository = FakeCreditPurchaseRepository()
            val fixture = fixture(repository = repository)
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenShown)
            advanceUntilIdle()
            fixture.crediting.launchGate = CompletableDeferred()

            fixture.viewModel.onIntent(CreditChargeIntent.Purchase("credit_1000"))
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreditChargeIntent.ScreenResumed)
            fixture.viewModel.onIntent(CreditChargeIntent.Purchase("credit_5000"))
            fixture.viewModel.onIntent(CreditChargeIntent.RetryProducts)
            advanceUntilIdle()

            assertEquals(2, repository.productRequests)
            assertEquals("credit_1000", fixture.viewModel.uiState.value.purchasingProductId)
            assertEquals(listOf("credit_1000" to "user-1"), fixture.crediting.launched)
        }

    private class Fixture(
        val viewModel: CreditChargeViewModel,
        val billing: FakeStoreBilling,
        val crediting: FakePurchaseCrediting,
    )

    private fun fixture(
        repository: FakeCreditPurchaseRepository = FakeCreditPurchaseRepository(),
        billing: FakeStoreBilling = FakeStoreBilling(),
        crediting: FakePurchaseCrediting = FakePurchaseCrediting(),
    ): Fixture {
        val viewModel =
            CreditChargeViewModel(
                creditRepository = NoAttendanceCreditRepository,
                userProfileRepository = FakeChargeProfileRepository(attendedToday = false),
                analytics = NoOpAnalytics,
                purchaseRepository = repository,
                storeBilling = billing,
                purchaseCrediting = crediting,
            )
        return Fixture(viewModel, billing, crediting)
    }

    private object NoAttendanceCreditRepository : CreditRepository {
        override suspend fun claimAttendance(): DomainResult<AttendanceResult> =
            DomainResult.Failure(DomainError.Unknown)

        override suspend fun getTransactions(cursor: String?) =
            DomainResult.Success(CreditTransactionPage(emptyList(), null))
    }

    private companion object {
        const val EFFECT_WAIT_MS = 100L
    }
}
