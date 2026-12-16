package app.manyak.login.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.auth.domain.SessionRepository
import app.manyak.auth.entity.SessionState
import app.manyak.auth.entity.SignInOutcome
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.auth.AuthProvider
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    @Test
    fun `동의를 기다리는 회원은 다시 로그인할 수 없고 로그아웃 후 버튼이 열린다`() =
        runTest(dispatcher) {
            val session = LoginSession()
            val viewModel = LoginViewModel(session, NoOpAnalytics)
            testScheduler.runCurrent()
            assertFalse(viewModel.uiState.value.canSignIn)
            viewModel.onIntent(LoginIntent.SignIn(AuthProvider.KAKAO))
            testScheduler.runCurrent()
            assertEquals(0, session.calls)
            session.sessionState.value = SessionState.SignedOut(null)
            testScheduler.runCurrent()
            assertTrue(viewModel.uiState.value.canSignIn)
            viewModel.onIntent(LoginIntent.SignIn(AuthProvider.KAKAO))
            testScheduler.runCurrent()
            assertEquals(1, session.calls)
        }

    @Test
    fun `로그인 버튼을 같은 프레임에 두 번 눌러도 첫 시도가 실패한 뒤 제공자 창을 다시 열지 않는다`() =
        runTest(dispatcher) {
            val session = LoginSession(SessionState.SignedOut(null))
            val gate = CompletableDeferred<Unit>()
            session.gate = gate
            session.result = DomainResult.Failure(DomainError.ProviderCancelled)
            val viewModel = LoginViewModel(session, NoOpAnalytics)
            testScheduler.runCurrent()

            viewModel.onIntent(LoginIntent.SignIn(AuthProvider.KAKAO))
            viewModel.onIntent(LoginIntent.SignIn(AuthProvider.KAKAO))
            testScheduler.runCurrent()
            gate.complete(Unit)
            testScheduler.runCurrent()

            assertEquals(1, session.calls)
        }
}

private class LoginSession(
    initial: SessionState = SessionState.Member,
) : SessionRepository {
    override val sessionState = MutableStateFlow(initial)
    override val signInInProgress = MutableStateFlow<AuthProvider?>(null)
    var calls = 0

    /** 주면 제공자 창이 닫힐 때까지를 흉내 내 이 값을 기다린다. */
    var gate: CompletableDeferred<Unit>? = null
    var result: DomainResult<SignInOutcome> = DomainResult.Success(SignInOutcome.Completed(false))

    override suspend fun signIn(provider: AuthProvider): DomainResult<SignInOutcome> {
        calls++
        gate?.await()
        return result
    }

    override suspend fun signOut() = Unit

    override suspend fun withdraw(): DomainResult<Unit> = error("not used")

    override suspend fun acknowledgeSessionEndNotice() = Unit
}
