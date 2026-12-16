package app.manyak.notification.inbox.presentation

import app.manyak.auth.domain.SessionGate
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.core.navigation.NoticeDetailRoute
import app.manyak.notification.inbox.domain.NotificationInboxRepository
import app.manyak.notification.inbox.entity.InboxNotification
import app.manyak.notification.inbox.entity.NotificationCategory
import app.manyak.notification.inbox.entity.NotificationPage
import app.manyak.notification.inbox.entity.NotificationUnreadCount
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationInboxViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `첫 조회 실패는 재시도하고 새로고침 실패는 목록을 유지한다`() =
        runTest {
            val repo = FakeInboxRepository()
            repo.failFirst = true
            val vm = viewModel(repo)
            advanceUntilIdle()
            assertEquals(DomainError.Network, vm.uiState.value.page.error)
            repo.failFirst = false
            vm.onIntent(NotificationInboxIntent.Refresh)
            advanceUntilIdle()
            assertEquals(
                "news",
                vm.uiState.value.page.items
                    .single()
                    .id,
            )
            repo.failFirst = true
            vm.onIntent(NotificationInboxIntent.Refresh)
            advanceUntilIdle()
            assertEquals(
                "news",
                vm.uiState.value.page.items
                    .single()
                    .id,
            )
            assertNull(vm.uiState.value.page.error)
            assertEquals(false, vm.uiState.value.page.isLoading)
        }

    @Test fun `탭마다 커서를 유지하고 추가 실패 뒤 같은 커서로 재시도한다`() =
        runTest {
            val repo = FakeInboxRepository()
            val vm = viewModel(repo)
            advanceUntilIdle()
            repo.failMore = true
            vm.onIntent(NotificationInboxIntent.LoadMore)
            advanceUntilIdle()
            assertEquals(
                listOf("news"),
                vm.uiState.value.page.items
                    .map { it.id },
            )
            assertEquals(DomainError.Network, vm.uiState.value.page.error)
            repo.failMore = false
            vm.onIntent(NotificationInboxIntent.LoadMore)
            advanceUntilIdle()
            assertEquals(
                listOf("news", "more"),
                vm.uiState.value.page.items
                    .map { it.id },
            )
            assertNull(vm.uiState.value.page.nextCursor)
            vm.onIntent(NotificationInboxIntent.Select(NotificationCategory.ACTIVITY))
            advanceUntilIdle()
            assertEquals(
                "activity",
                vm.uiState.value.page.items
                    .single()
                    .id,
            )
            vm.onIntent(NotificationInboxIntent.Select(NotificationCategory.NEWS))
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.page.items.size)
            assertEquals(
                listOf(null, "cursor", "cursor"),
                repo.cursors
                    .filter {
                        it.first == NotificationCategory.NEWS
                    }.map { it.second },
            )
        }

    @Test fun `읽음 응답을 기다리지 않고 이동하며 중복 요청은 막는다`() =
        runTest {
            val repo = FakeInboxRepository()
            val vm = viewModel(repo)
            val effects = mutableListOf<NotificationInboxEffect>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiEffect.collect { effects += it } }
            advanceUntilIdle()
            val item =
                vm.uiState.value.page.items
                    .single()
            repo.readGate = CompletableDeferred()
            vm.onIntent(NotificationInboxIntent.Open(item))
            vm.onIntent(NotificationInboxIntent.Open(item))
            runCurrent()
            assertTrue(
                vm.uiState.value.page.items
                    .single()
                    .isRead,
            )
            assertEquals(1, repo.readCount)
            assertEquals(NotificationInboxEffect.Navigate(NoticeDetailRoute("notice")), effects.first())
            repo.readGate!!.complete(Unit)
            runCurrent()
            vm.onIntent(
                NotificationInboxIntent.Open(
                    vm.uiState.value.page.items
                        .single(),
                ),
            )
            runCurrent()
            assertEquals(1, repo.readCount)
            assertTrue(effects.all { it == NotificationInboxEffect.Navigate(NoticeDetailRoute("notice")) })
        }

    @Test fun `이미 읽은 카드는 진행 중인 목록 조회를 기다리지 않고 이동한다`() =
        runTest {
            val repo = FakeInboxRepository()
            val vm = viewModel(repo)
            val effects = mutableListOf<NotificationInboxEffect>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiEffect.collect { effects += it } }
            advanceUntilIdle()
            vm.onIntent(
                NotificationInboxIntent.Open(
                    vm.uiState.value.page.items
                        .single(),
                ),
            )
            runCurrent()
            repo.listGate = CompletableDeferred()
            vm.onIntent(NotificationInboxIntent.Refresh)
            runCurrent()
            effects.clear()
            vm.onIntent(
                NotificationInboxIntent.Open(
                    vm.uiState.value.page.items
                        .single(),
                ),
            )
            runCurrent()
            assertEquals(listOf(NotificationInboxEffect.Navigate(NoticeDetailRoute("notice"))), effects)
            assertEquals(1, repo.readCount)
            repo.listGate!!.complete(Unit)
            runCurrent()
        }

    @Test fun `목록 조회 중에도 읽음 요청을 바로 보내고 늦은 목록이 읽음을 되돌리지 않는다`() =
        runTest {
            val repo = FakeInboxRepository()
            val vm = viewModel(repo)
            advanceUntilIdle()
            val item =
                vm.uiState.value.page.items
                    .single()
            repo.listGate = CompletableDeferred()
            vm.onIntent(NotificationInboxIntent.Refresh)
            runCurrent()
            vm.onIntent(NotificationInboxIntent.Open(item))
            runCurrent()
            assertEquals(1, repo.readCount)
            repo.listGate!!.complete(Unit)
            runCurrent()
            assertTrue(
                vm.uiState.value.page.items
                    .single()
                    .isRead,
            )
        }

    @Test fun `회원이 바뀐 뒤 도착한 이전 회원의 안 읽은 수는 반영하지 않는다`() =
        runTest {
            val repo = FakeInboxRepository()
            val gate = SessionGate()
            val vm = viewModel(repo, gate)
            advanceUntilIdle()
            val item =
                vm.uiState.value.page.items
                    .single()
            val staleCount = CompletableDeferred<NotificationUnreadCount>()
            repo.countGate = staleCount
            vm.onIntent(NotificationInboxIntent.Open(item))
            runCurrent()
            assertEquals(1, repo.readCount)
            gate.raiseBarrier()
            gate.lowerBarrier()
            staleCount.complete(NotificationUnreadCount(9, 9, 0))
            runCurrent()
            assertTrue(vm.uiState.value.unread.total != 9L)
        }

    @Test fun `모두 읽음 실패는 두 탭을 복원하고 요청 중 바꾼 탭은 유지한다`() =
        runTest {
            val repo = FakeInboxRepository()
            val vm = viewModel(repo)
            val effects = mutableListOf<NotificationInboxEffect>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiEffect.collect { effects += it } }
            advanceUntilIdle()
            vm.onIntent(NotificationInboxIntent.Select(NotificationCategory.ACTIVITY))
            advanceUntilIdle()
            repo.allGate = CompletableDeferred()
            vm.onIntent(NotificationInboxIntent.ReadAll)
            advanceUntilIdle()
            assertEquals(0L, vm.uiState.value.unread.total)
            assertTrue(
                vm.uiState.value.pages.values
                    .all { p -> p.items.all { it.isRead } },
            )
            vm.onIntent(NotificationInboxIntent.Select(NotificationCategory.NEWS))
            vm.onIntent(NotificationInboxIntent.ReadAll)
            advanceUntilIdle()
            repo.allGate!!.complete(Unit)
            advanceUntilIdle()
            assertEquals(NotificationCategory.NEWS, vm.uiState.value.category)
            assertTrue(
                vm.uiState.value.pages.values
                    .all { p -> p.items.none { it.isRead } },
            )
            assertEquals(2L, vm.uiState.value.unread.total)
            assertEquals(1, repo.allCount)
            assertTrue(effects.contains(NotificationInboxEffect.ReadAllFailed))
        }

    @Test fun `모두 읽음 중에 누른 안 읽은 카드는 모두 읽음이 실패해도 읽음 요청을 보낸다`() =
        runTest {
            val repo = FakeInboxRepository()
            val vm = viewModel(repo)
            val effects = mutableListOf<NotificationInboxEffect>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiEffect.collect { effects += it } }
            advanceUntilIdle()
            vm.onIntent(NotificationInboxIntent.Select(NotificationCategory.ACTIVITY))
            advanceUntilIdle()
            vm.onIntent(NotificationInboxIntent.Open(vm.item(NotificationCategory.NEWS)))
            advanceUntilIdle()
            assertEquals(1, repo.readCount)
            repo.allGate = CompletableDeferred()
            vm.onIntent(NotificationInboxIntent.ReadAll)
            runCurrent()
            effects.clear()
            vm.onIntent(NotificationInboxIntent.Open(vm.item(NotificationCategory.NEWS)))
            vm.onIntent(NotificationInboxIntent.Open(vm.item(NotificationCategory.ACTIVITY)))
            runCurrent()
            assertEquals(2, repo.readCount)
            assertEquals(2, effects.count { it is NotificationInboxEffect.Navigate })
            repo.allGate!!.complete(Unit)
            advanceUntilIdle()
            assertTrue(vm.item(NotificationCategory.NEWS).isRead)
            assertTrue(vm.item(NotificationCategory.ACTIVITY).isRead)
            assertEquals(2, repo.readCount)
        }

    @Test fun `이전 탭의 늦은 응답이 선택한 탭을 바꾸지 않는다`() =
        runTest {
            val repo = FakeInboxRepository()
            repo.listGate = CompletableDeferred()
            val vm = viewModel(repo)
            advanceUntilIdle()
            vm.onIntent(NotificationInboxIntent.Select(NotificationCategory.ACTIVITY))
            advanceUntilIdle()
            assertEquals(NotificationCategory.ACTIVITY, vm.uiState.value.category)
            repo.listGate!!.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                "activity",
                vm.uiState.value.page.items
                    .single()
                    .id,
            )
            assertEquals(
                "news",
                vm.uiState.value.pages[NotificationCategory.NEWS]!!
                    .items
                    .single()
                    .id,
            )
        }

    private fun viewModel(
        repo: FakeInboxRepository,
        gate: SessionGate = SessionGate(),
    ) = NotificationInboxViewModel(repo, gate)

    private fun NotificationInboxViewModel.item(category: NotificationCategory) =
        uiState.value.pages
            .getValue(category)
            .items
            .single()
}

private class FakeInboxRepository : NotificationInboxRepository {
    var failMore = false
    var failFirst = false
    var listGate: CompletableDeferred<Unit>? = null
    var readGate: CompletableDeferred<Unit>? = null
    var allGate: CompletableDeferred<Unit>? = null
    var countGate: CompletableDeferred<NotificationUnreadCount>? = null
    var readCount = 0
    var allCount = 0
    val cursors = mutableListOf<Pair<NotificationCategory, String?>>()

    override suspend fun list(
        category: NotificationCategory,
        cursor: String?,
    ): DomainResult<NotificationPage> {
        cursors += category to cursor
        listGate?.await()
        if (cursor == null && failFirst) return DomainResult.Failure(DomainError.Network)
        if (cursor != null && failMore) return DomainResult.Failure(DomainError.Network)
        val id =
            if (cursor != null) {
                "more"
            } else if (category == NotificationCategory.NEWS) {
                "news"
            } else {
                "activity"
            }
        return DomainResult.Success(
            NotificationPage(
                listOf(InboxNotification(id, category, "NOTICE", id, noticeId = "notice")),
                if (cursor ==
                    null
                ) {
                    "cursor"
                } else {
                    null
                },
            ),
        )
    }

    override suspend fun unreadCount() = DomainResult.Success(countGate?.await() ?: NotificationUnreadCount(2, 1, 1))

    override suspend fun read(id: String): DomainResult<Unit> {
        readCount++
        readGate?.await()
        return DomainResult.Failure(DomainError.Network)
    }

    override suspend fun readAll(): DomainResult<Unit> {
        allCount++
        allGate?.await()
        return DomainResult.Failure(DomainError.Network)
    }
}
