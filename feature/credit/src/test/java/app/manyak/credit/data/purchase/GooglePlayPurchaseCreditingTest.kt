package app.manyak.credit.data.purchase

import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.entity.CreditPurchaseFailure
import app.manyak.analytics.entity.CreditPurchaseSource
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.credit.FakeCreditPurchaseRepository
import app.manyak.credit.FakeStoreBilling
import app.manyak.credit.domain.purchaseAccountIdOf
import app.manyak.credit.entity.PurchaseOutcome
import app.manyak.credit.entity.StorePurchase
import app.manyak.credit.entity.StorePurchaseResult
import app.manyak.credit.presentation.FakeChargeProfileRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 적립 요청의 재전송, 중복 방지, 거절 기억과 회원 구분, 구매 분석 이벤트. */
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
            // 사용자가 지금 결제하지 않은 재전송이라 화면에 거절을 알리지 않는다.
            assertTrue(fixture.outcomes.isEmpty())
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
            assertEquals(listOf(PurchaseOutcome.Credited("credit_1000")), fixture.outcomes)
        }

    @Test
    fun `결제 직후 적립이 늦어지면 첫 실패에서 바로 확인 중을 알린다`() =
        runTest {
            val fixture = fixture()
            fixture.repository.creditResults += DomainResult.Failure(DomainError.Network)
            fixture.serve(this)

            fixture.launch("credit_1000")
            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t1"))))
            runCurrent()

            assertEquals(listOf(PurchaseOutcome.Confirming), fixture.outcomes)
        }

    @Test
    fun `재전송이 다시 보내려고 기다리는 구매가 이 실행의 결제로 오면 바로 확인 중을 한 번 알린다`() =
        runTest {
            val fixture = fixture(purchased = listOf(purchase("t1")))
            repeat(2) { fixture.repository.creditResults += DomainResult.Failure(DomainError.Network) }
            fixture.serve(this)

            fixture.launch("credit_1000")
            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t1"))))
            runCurrent()
            assertEquals(listOf(PurchaseOutcome.Confirming), fixture.outcomes)
            advanceTimeBy(2_001)
            assertEquals(listOf(PurchaseOutcome.Confirming), fixture.outcomes)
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
            fixture.billing.results.emit(StorePurchaseResult.Pending(listOf("t9")))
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
            assertTrue(fixture.outcomes.isEmpty())
            assertTrue(!fixture.rejected.contains("t1"))
        }

    @Test
    fun `결제를 띄우기 직전에 시작을 보내고 결제 직후 적립되면 결제 경로의 완료를 보낸다`() =
        runTest {
            val fixture = fixture()
            fixture.serve(this)

            fixture.launch("credit_5000")
            fixture.billing.results.emit(
                StorePurchaseResult.Purchased(listOf(purchase("t1", productId = "credit_5000"))),
            )
            runCurrent()

            assertEquals(listOf("credit_5000" to accountId), fixture.billing.launched)
            assertEquals(
                listOf(
                    AnalyticsEvent.CreditPurchaseRequested("credit_5000"),
                    AnalyticsEvent.CreditPurchaseSucceeded("credit_5000", CreditPurchaseSource.PURCHASE),
                ),
                fixture.events,
            )
        }

    @Test
    fun `결제 화면을 요청하지 못하면 스토어 오류로 끝난다`() =
        runTest {
            val fixture = fixture()
            fixture.billing.launchResult = false
            fixture.serve(this)

            fixture.launch("credit_1000")

            assertEquals(
                listOf(
                    AnalyticsEvent.CreditPurchaseRequested("credit_1000"),
                    AnalyticsEvent.CreditPurchaseFailed("credit_1000", CreditPurchaseFailure.STORE_ERROR),
                ),
                fixture.events,
            )
        }

    @Test
    fun `결제 화면을 띄우기 전에 화면을 떠나 취소되면 스토어 오류로 끝나고 기다리던 결제를 남기지 않는다`() =
        runTest {
            val fixture = fixture()
            fixture.billing.launchGate = CompletableDeferred()
            fixture.serve(this)

            val launching = backgroundScope.launch { fixture.launch("credit_1000") }
            runCurrent()
            launching.cancel()
            runCurrent()
            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t1"))))
            runCurrent()

            assertEquals(
                listOf(
                    AnalyticsEvent.CreditPurchaseRequested("credit_1000"),
                    AnalyticsEvent.CreditPurchaseFailed("credit_1000", CreditPurchaseFailure.STORE_ERROR),
                    AnalyticsEvent.CreditPurchaseSucceeded("credit_1000", CreditPurchaseSource.RESEND),
                ),
                fixture.events,
            )
        }

    @Test
    fun `결제를 기다리는 사이 다른 상품의 구매가 오면 재전송이고 기다리던 결제는 남는다`() =
        runTest {
            val fixture = fixture()
            fixture.serve(this)

            fixture.launch("credit_5000")
            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t0"))))
            runCurrent()
            fixture.billing.results.emit(
                StorePurchaseResult.Purchased(listOf(purchase("t1", productId = "credit_5000"))),
            )
            runCurrent()

            assertEquals(
                listOf(
                    AnalyticsEvent.CreditPurchaseRequested("credit_5000"),
                    AnalyticsEvent.CreditPurchaseSucceeded("credit_1000", CreditPurchaseSource.RESEND),
                    AnalyticsEvent.CreditPurchaseSucceeded("credit_5000", CreditPurchaseSource.PURCHASE),
                ),
                fixture.events,
            )
        }

    @Test
    fun `결제 대기 구매가 승인되어 오면 그사이 연 같은 상품의 결제와 섞지 않는다`() =
        runTest {
            val fixture = fixture()
            fixture.serve(this)
            fixture.launch("credit_1000")
            fixture.billing.results.emit(StorePurchaseResult.Pending(listOf("t-pending")))
            runCurrent()

            fixture.launch("credit_1000")
            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t-pending"))))
            runCurrent()
            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t-new"))))
            runCurrent()

            assertEquals(
                listOf(
                    AnalyticsEvent.CreditPurchaseRequested("credit_1000"),
                    AnalyticsEvent.CreditPurchaseFailed("credit_1000", CreditPurchaseFailure.PENDING),
                    AnalyticsEvent.CreditPurchaseRequested("credit_1000"),
                    AnalyticsEvent.CreditPurchaseSucceeded("credit_1000", CreditPurchaseSource.RESEND),
                    AnalyticsEvent.CreditPurchaseSucceeded("credit_1000", CreditPurchaseSource.PURCHASE),
                ),
                fixture.events,
            )
        }

    @Test
    fun `취소, 결제 대기, 결제 실패는 기다리던 결제의 사유별 실패이고 결제가 없으면 보내지 않는다`() =
        runTest {
            val fixture = fixture()
            fixture.serve(this)
            val cases =
                listOf(
                    StorePurchaseResult.Cancelled to CreditPurchaseFailure.CANCELED,
                    StorePurchaseResult.Pending(emptyList()) to CreditPurchaseFailure.PENDING,
                    StorePurchaseResult.Failed to CreditPurchaseFailure.STORE_ERROR,
                )

            cases.forEach { (result, _) ->
                fixture.launch("credit_1000")
                fixture.billing.results.emit(result)
                runCurrent()
            }
            fixture.billing.results.emit(StorePurchaseResult.Cancelled)
            runCurrent()

            assertEquals(
                cases.map { (_, reason) -> AnalyticsEvent.CreditPurchaseFailed("credit_1000", reason) },
                fixture.events.filterIsInstance<AnalyticsEvent.CreditPurchaseFailed>(),
            )
        }

    @Test
    fun `결제 대기였다가 완료된 구매는 재전송의 완료다`() =
        runTest {
            val fixture = fixture()
            fixture.serve(this)
            fixture.launch("credit_1000")
            fixture.billing.results.emit(StorePurchaseResult.Pending(listOf("t1")))
            runCurrent()

            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t1"))))
            runCurrent()

            assertEquals(
                listOf(
                    AnalyticsEvent.CreditPurchaseRequested("credit_1000"),
                    AnalyticsEvent.CreditPurchaseFailed("credit_1000", CreditPurchaseFailure.PENDING),
                    AnalyticsEvent.CreditPurchaseSucceeded("credit_1000", CreditPurchaseSource.RESEND),
                ),
                fixture.events,
            )
        }

    @Test
    fun `결제 직후 400은 거절 실패이고 재전송의 400은 보내지 않는다`() =
        runTest {
            val fixture = fixture(purchased = listOf(purchase("t0")))
            fixture.repository.creditResults += DomainResult.Failure(DomainError.Server(400, null, null))
            fixture.repository.creditResults += DomainResult.Failure(DomainError.Server(400, null, null))
            fixture.serve(this)

            fixture.launch("credit_1000")
            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t1"))))
            runCurrent()

            assertEquals(listOf(PurchaseOutcome.Rejected), fixture.outcomes)
            assertEquals(
                listOf(
                    AnalyticsEvent.CreditPurchaseRequested("credit_1000"),
                    AnalyticsEvent.CreditPurchaseFailed("credit_1000", CreditPurchaseFailure.REJECTED),
                ),
                fixture.events,
            )
        }

    @Test
    fun `결제 직후 적립이 재시도 한도까지 확인되지 않으면 미확인 실패이고 뒤늦게 적립되면 재전송의 완료다`() =
        runTest {
            val fixture = fixture()
            repeat(6) { fixture.repository.creditResults += DomainResult.Failure(DomainError.Network) }
            fixture.serve(this)

            fixture.launch("credit_1000")
            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t1"))))
            advanceTimeBy(200_000)
            fixture.billing.purchased = listOf(purchase("t1"))
            fixture.triggers.emit(Unit)
            runCurrent()

            assertEquals(
                listOf(
                    AnalyticsEvent.CreditPurchaseRequested("credit_1000"),
                    AnalyticsEvent.CreditPurchaseFailed("credit_1000", CreditPurchaseFailure.UNCONFIRMED),
                    AnalyticsEvent.CreditPurchaseSucceeded("credit_1000", CreditPurchaseSource.RESEND),
                ),
                fixture.events,
            )
        }

    @Test
    fun `재전송이 먼저 보내던 구매도 이 실행의 결제로 받았으면 결제 경로의 완료다`() =
        runTest {
            val fixture = fixture(purchased = listOf(purchase("t1")))
            fixture.repository.creditResults += DomainResult.Failure(DomainError.Server(503, null, null))
            fixture.serve(this)

            fixture.launch("credit_1000")
            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t1"))))
            advanceTimeBy(2_001)

            assertEquals(listOf("t1", "t1"), fixture.repository.creditedTokens)
            assertEquals(
                AnalyticsEvent.CreditPurchaseSucceeded("credit_1000", CreditPurchaseSource.PURCHASE),
                fixture.events.last(),
            )
        }

    @Test
    fun `적립된 구매가 조회에 남아 다시 보내도 완료는 한 번이다`() =
        runTest {
            val fixture = fixture(purchased = listOf(purchase("t1")))
            fixture.serve(this)

            fixture.triggers.emit(Unit)
            runCurrent()

            assertEquals(listOf("t1", "t1"), fixture.repository.creditedTokens)
            assertEquals(listOf(PurchaseOutcome.Credited("credit_1000")), fixture.outcomes)
            assertEquals(2, fixture.profile.refreshCount)
            assertEquals(
                listOf(AnalyticsEvent.CreditPurchaseSucceeded("credit_1000", CreditPurchaseSource.RESEND)),
                fixture.events,
            )
        }

    @Test
    fun `이미 가진 상품이면 이번 결제는 스토어 오류이고 남은 구매의 적립은 재전송이다`() =
        runTest {
            val fixture = fixture()
            fixture.serve(this)
            fixture.billing.purchased = listOf(purchase("t3"))

            fixture.launch("credit_1000")
            fixture.billing.results.emit(StorePurchaseResult.AlreadyOwned)
            runCurrent()

            assertEquals(
                listOf(
                    AnalyticsEvent.CreditPurchaseRequested("credit_1000"),
                    AnalyticsEvent.CreditPurchaseFailed("credit_1000", CreditPurchaseFailure.STORE_ERROR),
                    AnalyticsEvent.CreditPurchaseSucceeded("credit_1000", CreditPurchaseSource.RESEND),
                ),
                fixture.events,
            )
        }

    @Test
    fun `다른 회원이 연 결제의 결과와 다른 회원의 구매는 이벤트를 보내지 않는다`() =
        runTest {
            val fixture = fixture()
            fixture.serve(this)

            fixture.launch("credit_1000", memberId = "someone-else")
            fixture.billing.results.emit(StorePurchaseResult.Cancelled)
            runCurrent()
            fixture.launch("credit_1000")
            fixture.billing.results.emit(
                StorePurchaseResult.Purchased(listOf(purchase("t1", accountId = purchaseAccountIdOf("someone-else")))),
            )
            runCurrent()

            assertEquals(
                listOf(
                    AnalyticsEvent.CreditPurchaseRequested("credit_1000"),
                    AnalyticsEvent.CreditPurchaseRequested("credit_1000"),
                ),
                fixture.events,
            )
        }

    @Test
    fun `적립을 기다리는 사이 회원이 바뀐 결제는 끝 이벤트가 없고 돌아와 적립되면 재전송의 완료다`() =
        runTest {
            val fixture = fixture()
            fixture.repository.creditResults += DomainResult.Failure(DomainError.Server(503, null, null))
            val serving = fixture.serve(this)
            fixture.launch("credit_1000")
            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t1"))))
            runCurrent()

            serving.cancel()
            runCurrent()
            fixture.billing.purchased = listOf(purchase("t1"))
            fixture.serve(this)

            assertEquals(
                listOf(
                    AnalyticsEvent.CreditPurchaseRequested("credit_1000"),
                    AnalyticsEvent.CreditPurchaseSucceeded("credit_1000", CreditPurchaseSource.RESEND),
                ),
                fixture.events,
            )
        }

    @Test
    fun `결제 직후 적립에서 인증이 끝나면 로그아웃으로 이어지므로 끝 이벤트를 보내지 않는다`() =
        runTest {
            val fixture = fixture()
            fixture.repository.creditResults += DomainResult.Failure(DomainError.Unauthorized)
            fixture.serve(this)

            fixture.launch("credit_1000")
            fixture.billing.results.emit(StorePurchaseResult.Purchased(listOf(purchase("t1"))))
            runCurrent()

            assertEquals(listOf(PurchaseOutcome.Failed), fixture.outcomes)
            assertEquals(listOf(AnalyticsEvent.CreditPurchaseRequested("credit_1000")), fixture.events)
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
        val events = mutableListOf<AnalyticsEvent>()
        private var collecting = false
        private val crediting =
            GooglePlayPurchaseCrediting(
                billing,
                repository,
                profile,
                rejected,
                object : Analytics {
                    override fun track(event: AnalyticsEvent) {
                        events += event
                    }
                },
            )

        /** 결과 수집을 먼저 붙이고 회원 적립을 배경에서 시작한다. 결과 수집은 한 번만 붙인다. */
        fun serve(scope: TestScope): Job {
            if (!collecting) {
                collecting = true
                scope.backgroundScope.launch { crediting.outcomes.collect { outcomes += it } }
                scope.runCurrent()
            }
            val job = scope.backgroundScope.launch { crediting.serve(member, triggers) }
            scope.runCurrent()
            return job
        }

        suspend fun launch(
            productId: String,
            memberId: String = member,
        ) = crediting.launchPurchase(productId, memberId)
    }

    private fun fixture(purchased: List<StorePurchase> = emptyList()) =
        Fixture(
            billing = FakeStoreBilling(purchased = purchased),
            repository = FakeCreditPurchaseRepository(),
            profile = FakeChargeProfileRepository(attendedToday = false),
            rejected = RejectedPurchaseStore(),
        )
}
