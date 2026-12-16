package app.manyak.session

import app.manyak.auth.data.datastore.TerminationStep
import app.manyak.auth.domain.SessionBootstrap
import app.manyak.auth.entity.SessionRestoreResult
import app.manyak.auth.entity.SessionState
import app.manyak.common.entity.session.SessionEndNotice
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionBootstrapperTest {
    /** 정리가 끝나기 전에 저장된 세션을 복원하면 새 로그인이 이전 사용자의 잔여 상태 위에서 시작된다. */
    @Test
    fun `미완료 정리가 있으면 세션을 복원하지 않고 정리를 마친다`() =
        runTest {
            val session = SessionFixture(this)
            session.storedSession = null
            session.writeJournal(TerminationStep.TOKENS_CLEARED, SessionEndNotice.ACCOUNT_SUSPENDED)

            start(session) { SessionRestoreResult.MEMBER }

            assertEquals(SessionState.SignedOut(SessionEndNotice.ACCOUNT_SUSPENDED), session.state)
            session.assertEverythingCleared()
        }

    @Test
    fun `토큰을 읽지 못하면 토큰만이 아니라 사용자 데이터 전체를 정리한다`() =
        runTest {
            val session = SessionFixture(this)

            start(session) { SessionRestoreResult.CLEANUP_REQUIRED }

            assertEquals(SessionState.SignedOut(SessionEndNotice.REAUTHENTICATION_REQUIRED), session.state)
            assertEquals(emptyList<PushDeletion>(), session.pushDeletions)
            session.assertEverythingCleared()
        }

    @Test
    fun `복원이 예상하지 못한 오류로 끝나면 영구 로딩 대신 다시 시도할 수 있는 상태가 된다`() =
        runTest {
            val session = SessionFixture(this)

            start(session) { error("복원 실패") }

            assertEquals(SessionState.CleanupFailed(SessionEndNotice.REAUTHENTICATION_REQUIRED), session.state)
            assertTrue(session.profileStore.hasData)
        }

    /** 실제 복원처럼 회원이면 회원 상태를 공개한다. 정리 뒤에 불리면 끝난 정리를 회원으로 덮는다. */
    private fun TestScope.start(
        session: SessionFixture,
        restore: () -> SessionRestoreResult,
    ) {
        val bootstrap =
            object : SessionBootstrap {
                override suspend fun restore(): SessionRestoreResult =
                    restore().also { if (it == SessionRestoreResult.MEMBER) session.stateHolder.publishMember() }
            }
        SessionBootstrapper(session.coordinator, bootstrap, session.stateHolder, this).start()
        advanceUntilIdle()
    }
}
