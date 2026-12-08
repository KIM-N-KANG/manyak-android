package app.manyak.session

import app.manyak.auth.domain.SessionRepository
import app.manyak.auth.entity.SessionState
import app.manyak.auth.entity.SignInOutcome
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.session.MemberConsent
import app.manyak.common.domain.user.UserProfileRepository
import app.manyak.common.entity.auth.AuthProvider
import app.manyak.common.entity.user.AccountStatus
import app.manyak.common.entity.user.UserProfile
import app.manyak.credit.domain.PurchaseCrediting
import app.manyak.credit.entity.PurchaseOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** 미적립 구매 재전송이 회원 세션과 동의에 묶여 돌고, 회원이 바뀌면 이전 회원의 적립을 멈추는지 본다. */
class PurchaseResenderTest {
    @Test
    fun `회원 세션과 필수 동의가 확인되기 전에는 적립을 시작하지 않는다`() =
        runTest {
            val fixture = ResendFixture(backgroundScope)
            fixture.resender.start()
            testScheduler.runCurrent()
            assertEquals(emptyList<String>(), fixture.crediting.served)

            fixture.consent.isSatisfied.value = true
            testScheduler.runCurrent()
            assertEquals(listOf("member-a"), fixture.crediting.served)
        }

    @Test
    fun `회원이 바뀌면 이전 회원의 적립을 멈추고 새 회원으로 다시 시작한다`() =
        runTest {
            val fixture = ResendFixture(backgroundScope)
            fixture.consent.isSatisfied.value = true
            fixture.resender.start()
            testScheduler.runCurrent()

            fixture.profile.profile.value = profile("member-b")
            testScheduler.runCurrent()

            assertEquals(listOf("member-a", "member-b"), fixture.crediting.served)
            assertEquals(listOf("member-a"), fixture.crediting.cancelled)
        }

    @Test
    fun `세션이 끝나면 적립을 멈추고 같은 회원의 프로필 갱신으로는 다시 시작하지 않는다`() =
        runTest {
            val fixture = ResendFixture(backgroundScope)
            fixture.consent.isSatisfied.value = true
            fixture.resender.start()
            testScheduler.runCurrent()

            fixture.profile.profile.value = profile("member-a").copy(creditBalance = 999)
            testScheduler.runCurrent()
            assertEquals(listOf("member-a"), fixture.crediting.served)

            fixture.session.sessionState.value = SessionState.SignedOut(null)
            testScheduler.runCurrent()
            assertEquals(listOf("member-a"), fixture.crediting.cancelled)
        }

    @Test
    fun `포그라운드 복귀 신호를 적립에 넘긴다`() =
        runTest {
            val fixture = ResendFixture(backgroundScope)
            fixture.consent.isSatisfied.value = true
            fixture.resender.start()
            testScheduler.runCurrent()

            fixture.foreground.signals.emit(Unit)
            testScheduler.runCurrent()

            assertEquals(1, fixture.crediting.triggers)
        }
}

private class ResendFixture(
    scope: CoroutineScope,
) {
    val session = ResendSession()
    val consent = ResendConsent()
    val profile = ResendProfile()
    val crediting = RecordingCrediting()
    val foreground = FakeForegroundReturns()
    val resender = PurchaseResender(session, consent, profile, crediting, foreground, scope)
}

private class FakeForegroundReturns : ForegroundReturns {
    val signals = MutableSharedFlow<Unit>()

    override fun returns(): Flow<Unit> = signals
}

private class RecordingCrediting : PurchaseCrediting {
    val served = mutableListOf<String>()
    val cancelled = mutableListOf<String>()
    var triggers = 0

    override val outcomes: Flow<PurchaseOutcome> = emptyFlow()

    override suspend fun launchPurchase(
        productId: String,
        memberId: String,
    ): Boolean = error("not used")

    override suspend fun serve(
        memberId: String,
        resendTriggers: Flow<Unit>,
    ) {
        served += memberId
        try {
            resendTriggers.collect { triggers++ }
            awaitCancellation()
        } finally {
            cancelled += memberId
        }
    }
}

private class ResendConsent : MemberConsent {
    override val isSatisfied = MutableStateFlow(false)
}

private class ResendSession : SessionRepository {
    override val sessionState = MutableStateFlow<SessionState>(SessionState.Member)
    override val signInInProgress = MutableStateFlow<AuthProvider?>(null)

    override suspend fun signIn(provider: AuthProvider): DomainResult<SignInOutcome> = error("not used")

    override suspend fun signOut() = Unit

    override suspend fun withdraw(): DomainResult<Unit> = error("not used")

    override suspend fun acknowledgeSessionEndNotice() = Unit
}

private class ResendProfile : UserProfileRepository {
    override val profile = MutableStateFlow<UserProfile?>(profile("member-a"))

    override suspend fun refresh(): DomainResult<UserProfile> = error("not used")
}

private fun profile(id: String) =
    UserProfile(
        id = id,
        nickname = "회원",
        profileImageUrl = null,
        profileThumbnailBase64 = null,
        status = AccountStatus.ACTIVE,
        creditBalance = 0,
        attendedToday = false,
        linkedProviders = emptyList(),
    )
