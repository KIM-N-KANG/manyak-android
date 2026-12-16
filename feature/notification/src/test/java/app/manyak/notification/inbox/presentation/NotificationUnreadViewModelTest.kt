package app.manyak.notification.inbox.presentation

import app.manyak.auth.domain.SessionGate
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.notification.inbox.domain.NotificationInboxRepository
import app.manyak.notification.inbox.entity.NotificationCategory
import app.manyak.notification.inbox.entity.NotificationPage
import app.manyak.notification.inbox.entity.NotificationUnreadCount
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationUnreadViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test fun `읽음이 끝나면 그 전에 시작한 조회를 버리고 다시 읽는다`() =
        runTest {
            val repo = UnreadRepository()
            val vm = NotificationUnreadViewModel(repo, SessionGate())
            val beforeRead = repo.nextCount()
            vm.onIntent(Unit)
            runCurrent()
            val afterRead = repo.nextCount()
            repo.readFinished.tryEmit(Unit)
            runCurrent()
            afterRead.complete(NotificationUnreadCount(1, 1, 0))
            runCurrent()
            beforeRead.complete(NotificationUnreadCount(2, 2, 0))
            runCurrent()
            assertEquals(NotificationUnreadCount(1, 1, 0), vm.uiState.value)
            assertEquals(2, repo.requests)
        }

    @Test fun `회원이 바뀌면 이전 회원의 늦은 수를 반영하지 않는다`() =
        runTest {
            val repo = UnreadRepository()
            val gate = SessionGate()
            val vm = NotificationUnreadViewModel(repo, gate)
            val late = repo.nextCount()
            vm.onIntent(Unit)
            runCurrent()
            gate.raiseBarrier()
            gate.lowerBarrier()
            late.complete(NotificationUnreadCount(3, 3, 0))
            runCurrent()
            assertEquals(NotificationUnreadCount(), vm.uiState.value)
        }
}

private class UnreadRepository : NotificationInboxRepository {
    private val counts = ArrayDeque<CompletableDeferred<NotificationUnreadCount>>()
    var requests = 0

    override val readFinished = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun nextCount() = CompletableDeferred<NotificationUnreadCount>().also { counts += it }

    override suspend fun list(
        category: NotificationCategory,
        cursor: String?,
    ): DomainResult<NotificationPage> = DomainResult.Failure(DomainError.Network)

    override suspend fun unreadCount(): DomainResult<NotificationUnreadCount> {
        requests++
        return DomainResult.Success(counts.removeFirst().await())
    }

    override suspend fun read(id: String): DomainResult<Unit> = DomainResult.Success(Unit)

    override suspend fun readAll(): DomainResult<Unit> = DomainResult.Success(Unit)
}
