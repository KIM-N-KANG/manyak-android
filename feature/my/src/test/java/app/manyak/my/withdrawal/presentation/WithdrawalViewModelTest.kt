package app.manyak.my.withdrawal.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.auth.domain.SessionRepository
import app.manyak.auth.entity.SessionState
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.auth.AuthProvider
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WithdrawalViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** 버튼이 잠기기 전에 두 번 눌러도 탈퇴 요청은 하나다. 실패 뒤 두 번째 요청이 이어지면 안 된다. */
    @Test
    fun `탈퇴를 연달아 눌러도 한 번만 요청한다`() =
        runTest {
            val session = FakeSessionRepository()
            val gate = CompletableDeferred<Unit>()
            session.withdrawGate = gate
            val viewModel = checkedViewModel(session)

            viewModel.onIntent(WithdrawalIntent.Withdraw)
            viewModel.onIntent(WithdrawalIntent.Withdraw)
            advanceUntilIdle()
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, session.withdrawCount)
            assertFalse(viewModel.uiState.value.isWithdrawing)
        }

    @Test
    fun `탈퇴 요청 중에는 확인 항목을 바꾸지 않는다`() =
        runTest {
            val session = FakeSessionRepository()
            val gate = CompletableDeferred<Unit>()
            session.withdrawGate = gate
            val viewModel = checkedViewModel(session)

            viewModel.onIntent(WithdrawalIntent.Withdraw)
            advanceUntilIdle()
            viewModel.onIntent(WithdrawalIntent.ToggleConfirmation(0))
            advanceUntilIdle()
            gate.complete(Unit)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.canWithdraw)
        }

    @Test
    fun `네 항목을 모두 확인하기 전에는 탈퇴를 요청하지 않는다`() =
        runTest {
            val session = FakeSessionRepository()
            val viewModel = WithdrawalViewModel(session, NoOpAnalytics)
            (0 until WithdrawalConfirmations.size - 1).forEach {
                viewModel.onIntent(WithdrawalIntent.ToggleConfirmation(it))
            }
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.canWithdraw)
            viewModel.onIntent(WithdrawalIntent.Withdraw)
            advanceUntilIdle()
            assertEquals(0, session.withdrawCount)

            viewModel.onIntent(WithdrawalIntent.ToggleConfirmation(WithdrawalConfirmations.lastIndex))
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.canWithdraw)
        }

    /** 실패 뒤 다시 누를 수 있어야 한다. 확인 항목을 처음부터 다시 체크하게 만들지 않는다. */
    @Test
    fun `탈퇴에 실패하면 실패를 알리고 확인한 항목을 그대로 둔다`() =
        runTest {
            val viewModel = checkedViewModel(FakeSessionRepository())

            viewModel.onIntent(WithdrawalIntent.Withdraw)
            advanceUntilIdle()

            assertEquals(WithdrawalEffect.Failed, withTimeoutOrNull(TIMEOUT_MILLIS) { viewModel.uiEffect.first() })
            val state = viewModel.uiState.value
            assertEquals(WithdrawalConfirmations.indices.toSet(), state.checkedIndices)
            assertFalse(state.isWithdrawing)
            assertTrue(state.canWithdraw)
        }

    private fun TestScope.checkedViewModel(session: FakeSessionRepository): WithdrawalViewModel {
        val viewModel = WithdrawalViewModel(session, NoOpAnalytics)
        WithdrawalConfirmations.indices.forEach { viewModel.onIntent(WithdrawalIntent.ToggleConfirmation(it)) }
        advanceUntilIdle()
        return viewModel
    }

    private companion object {
        const val TIMEOUT_MILLIS = 1_000L
    }
}

private class FakeSessionRepository : SessionRepository {
    var withdrawGate: CompletableDeferred<Unit>? = null
    var withdrawCount = 0
        private set

    override val sessionState: StateFlow<SessionState> = MutableStateFlow(SessionState.Member)

    override val signInInProgress: StateFlow<AuthProvider?> = MutableStateFlow(null)

    override suspend fun signIn(provider: AuthProvider) = error("로그인은 이 테스트의 대상이 아니다")

    override suspend fun signOut() = Unit

    override suspend fun withdraw(): DomainResult<Unit> {
        withdrawCount++
        withdrawGate?.await()
        return DomainResult.Failure(DomainError.Network)
    }
}
