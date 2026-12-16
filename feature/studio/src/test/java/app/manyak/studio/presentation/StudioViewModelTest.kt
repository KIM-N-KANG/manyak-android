package app.manyak.studio.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.story.CreationProgressAccess
import app.manyak.common.entity.story.CompletionFailure
import app.manyak.common.entity.story.CompletionRequestStatus
import app.manyak.common.entity.story.CompletionRequestSummary
import app.manyak.common.entity.story.CreateTutorialStage
import app.manyak.common.entity.story.CreationProgressSummary
import app.manyak.common.entity.story.CreationResumePoint
import app.manyak.common.entity.story.CreationStage
import app.manyak.common.presentation.story.CreateTutorialController
import app.manyak.report.entity.StoryReportReason
import app.manyak.report.presentation.StoryReportAction
import app.manyak.studio.testing.FakeCreateTutorialProgress
import app.manyak.studio.testing.FakeCreationProgressAccess
import app.manyak.studio.testing.FakeStoryRepository
import app.manyak.studio.testing.sampleStories
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StudioViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    @Test
    fun `제작 FAB는 로컬 카드 없는 로딩과 오류에서 숨긴다`() {
        assertFalse(StudioUiState().showCreateFab)
        assertFalse(StudioUiState(isLoading = false, loadFailed = true).showCreateFab)
        assertFalse(StudioUiState(isLoading = false).showCreateFab)
        assertTrue(StudioUiState(isLoading = false, draftsReady = true, submissionsReady = true).showCreateFab)
        val local = CreationProgressSummary("draft", CreationStage.KEYWORD_DRAFT, CreationResumePoint.KeywordStep)
        assertTrue(StudioUiState(drafts = listOf(local)).showCreateFab)
        assertTrue(StudioUiState(loadFailed = true, drafts = listOf(local)).showCreateFab)
    }

    @Test
    fun `완성 중 카드가 보이면 안내 마지막 단계를 열고 버튼으로 닫으면 모두 마친다`() =
        runTest(dispatcher) {
            val store = FakeCreationProgressAccess(requests = listOf(pendingRequest("request")))
            val tutorial = FakeCreateTutorialProgress(next = CreateTutorialStage.COMPLETING)
            val viewModel = studioViewModel(store, FakeStoryRepository(), NoOpAnalytics, tutorial)
            backgroundScope.launch { viewModel.tutorial.drive() }
            runCurrent()
            advanceTimeBy(CreateTutorialController.OPEN_DELAY_MS + 1)
            runCurrent()

            assertEquals(CreateTutorialStage.COMPLETING, viewModel.tutorial.stage.value)

            viewModel.tutorial.primary()
            runCurrent()

            assertNull(viewModel.tutorial.stage.value)
            assertNull(tutorial.next())
        }

    @Test
    fun `초안이 없으면 카드 없이 바로 새 생성으로 진입한다`() =
        runTest(dispatcher) {
            val viewModel = studioViewModel(FakeCreationProgressAccess(), FakeStoryRepository(), NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            assertTrue(
                viewModel.uiState.value.drafts
                    .isEmpty(),
            )

            viewModel.onIntent(StudioIntent.CreateStory)
            advanceUntilIdle()

            assertEquals(
                StudioEffect.NavigateToCreate,
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )
        }

    @Test
    fun `추가 정보 단계 초안은 그 단계의 재개 지점이 된다`() =
        runTest(dispatcher) {
            val store = FakeCreationProgressAccess(drafts = listOf(draftRecord(selectedIndex = 2)))
            val viewModel = studioViewModel(store, FakeStoryRepository(), NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            assertEquals(
                CreationResumePoint.AdditionalInfoStep(storylineIndex = 2),
                viewModel.uiState.value.drafts
                    .single()
                    .resumePoint,
            )
        }

    @Test
    fun `초안이 있어도 FAB 진입은 묻지 않고 초안과 완성 요청을 그대로 둔 채 새로 시작한다`() =
        runTest(dispatcher) {
            val store =
                FakeCreationProgressAccess(drafts = listOf(generatingRecord()), requests = listOf(pendingRequest("a")))
            val viewModel = studioViewModel(store, FakeStoryRepository(), NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            viewModel.onIntent(StudioIntent.CreateStory)
            advanceUntilIdle()

            assertEquals(
                StudioEffect.NavigateToCreate,
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )
            assertEquals(listOf(generatingRecord()), store.currentDrafts)
            assertEquals(listOf(pendingRequest("a")), store.currentRequests)
        }

    @Test
    fun `이어서 만들기는 누른 초안의 재개 지점으로 진입한다`() =
        runTest(dispatcher) {
            val store = FakeCreationProgressAccess(drafts = listOf(draftRecord(selectedIndex = 1), generatingRecord()))
            val viewModel = studioViewModel(store, FakeStoryRepository(), NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            viewModel.onIntent(StudioIntent.ResumeCreation(GENERATING_DRAFT_ID))
            advanceUntilIdle()

            assertEquals(
                StudioEffect.NavigateToResume(GENERATING_DRAFT_ID, CreationResumePoint.StorylineStep),
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )
        }

    @Test
    fun `화면이 보이면 내 스토리를 조회해 목록 상태가 된다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            val viewModel = studioViewModel(FakeCreationProgressAccess(), repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isLoading)
            assertFalse(state.loadFailed)
            assertEquals(sampleStories(), state.stories)
            assertEquals(1, repository.myStoriesCallCount)
        }

    @Test
    fun `화면에 다시 보이면 목록을 다시 읽어 새로 만든 스토리를 반영한다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            repository.queuedResults.add(DomainResult.Success(sampleStories().take(1)))
            val viewModel = studioViewModel(FakeCreationProgressAccess(), repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()
            assertEquals(sampleStories().take(1), viewModel.uiState.value.stories)

            // 퍼널·채팅방을 거쳐 돌아온 자리.
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(sampleStories(), state.stories)
            assertFalse(state.isLoading)
            assertEquals(2, repository.myStoriesCallCount)
        }

    @Test
    fun `수정 복귀 중 이전 목록 조회가 남아 있으면 완료 후 다시 조회한다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            val gate = CompletableDeferred<Unit>()
            repository.beforeStories = { gate.await() }
            repository.queuedResults += DomainResult.Success(sampleStories())
            val updated = sampleStories().map { it.copy(title = "수정된 제목") }
            repository.queuedResults += DomainResult.Success(updated)
            val viewModel = studioViewModel(FakeCreationProgressAccess(), repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            runCurrent()
            viewModel.onIntent(StudioIntent.ScreenShown)
            runCurrent()
            assertEquals(1, repository.myStoriesCallCount)
            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(2, repository.myStoriesCallCount)
            assertEquals(updated, viewModel.uiState.value.stories)
        }

    @Test
    fun `검수 카드가 없어도 늦은 제출 접수 신호가 목록을 새로 읽는다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            val progress = FakeCreationProgressAccess()
            val viewModel = studioViewModel(progress, repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()
            val observer = backgroundScope.launch { viewModel.drivePendingSubmissionPolling() }
            runCurrent()
            progress.submissionChanges.emit(Unit)
            runCurrent()
            assertEquals(2, repository.submissionsCallCount)
            assertEquals(2, repository.myStoriesCallCount)
            observer.cancel()
            runCurrent()
            progress.submissionChanges.emit(Unit)
            runCurrent()
            assertEquals(2, repository.submissionsCallCount)
        }

    @Test
    fun `갱신이 실패해도 보고 있던 목록을 그대로 둔다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            val viewModel = studioViewModel(FakeCreationProgressAccess(), repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            repository.queuedResults.add(DomainResult.Failure(DomainError.Network))
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(sampleStories(), state.stories)
            assertFalse(state.loadFailed)
            assertFalse(state.isLoading)
        }

    @Test
    fun `조회 실패는 실패 상태가 되고 재시도가 다시 조회한다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            repository.queuedResults.add(DomainResult.Failure(DomainError.Network))
            val viewModel = studioViewModel(FakeCreationProgressAccess(), repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            val failedState = viewModel.uiState.value
            assertTrue(failedState.loadFailed)
            assertTrue(failedState.stories.isEmpty())

            viewModel.onIntent(StudioIntent.Retry)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.loadFailed)
            assertEquals(sampleStories(), state.stories)
            assertEquals(2, repository.myStoriesCallCount)
        }

    @Test
    fun `당겨서 새로고침은 골격 없이 목록을 다시 읽는다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            val viewModel = studioViewModel(FakeCreationProgressAccess(), repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            viewModel.onIntent(StudioIntent.Refresh)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(2, repository.myStoriesCallCount)
            assertFalse(state.isRefreshing)
            assertFalse(state.isLoading)
            assertEquals(sampleStories(), state.stories)
        }

    @Test
    fun `새로고침 실패는 목록을 그대로 두고 실패 안내를 보낸다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            val viewModel = studioViewModel(FakeCreationProgressAccess(), repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            repository.queuedResults.add(DomainResult.Failure(DomainError.Network))
            viewModel.onIntent(StudioIntent.Refresh)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isRefreshing)
            assertFalse(state.loadFailed)
            assertEquals(sampleStories(), state.stories)
            assertEquals(
                StudioEffect.ShowRefreshFailed,
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )
        }

    @Test
    fun `삭제는 확인을 거쳐 목록에서 대상만 제거하고 완료 안내를 보낸다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            val viewModel = studioViewModel(FakeCreationProgressAccess(), repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()
            val loadedState = viewModel.uiState.value
            val target = loadedState.stories.first()

            viewModel.onIntent(StudioIntent.OpenCardOptions(StudioCard.Story(target)))
            advanceUntilIdle()
            viewModel.onIntent(StudioIntent.RequestDelete)
            advanceUntilIdle()
            assertEquals(StudioCard.Story(target), viewModel.uiState.value.deleteTarget)

            viewModel.onIntent(StudioIntent.ConfirmDelete)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertNull(state.deleteTarget)
            assertFalse(state.isDeleting)
            assertEquals(listOf(target.id), repository.deletedStoryIds)
            assertFalse(state.stories.any { story -> story.id == target.id })
            assertEquals(
                StudioEffect.ShowStoryDeleted,
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )
        }

    @Test
    fun `삭제 실패는 목록을 그대로 두고 실패 안내를 보낸다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            repository.queuedDeleteResults.add(DomainResult.Failure(DomainError.Network))
            val viewModel = studioViewModel(FakeCreationProgressAccess(), repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()
            val loadedState = viewModel.uiState.value
            val target = loadedState.stories.first()

            // 실제 화면처럼 다이얼로그가 뜬 뒤에야 확인을 누를 수 있다.
            viewModel.onIntent(StudioIntent.OpenCardOptions(StudioCard.Story(target)))
            advanceUntilIdle()
            viewModel.onIntent(StudioIntent.RequestDelete)
            advanceUntilIdle()
            viewModel.onIntent(StudioIntent.ConfirmDelete)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertNull(state.deleteTarget)
            assertEquals(sampleStories(), state.stories)
            assertEquals(
                StudioEffect.ShowStoryDeleteFailed,
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )
        }

    @Test
    fun `삭제 다이얼로그는 닫기 요청으로 대상 없이 닫힌다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            val viewModel = studioViewModel(FakeCreationProgressAccess(), repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()
            val loadedState = viewModel.uiState.value
            val target = loadedState.stories.first()

            viewModel.onIntent(StudioIntent.OpenCardOptions(StudioCard.Story(target)))
            advanceUntilIdle()
            viewModel.onIntent(StudioIntent.RequestDelete)
            viewModel.onIntent(StudioIntent.DismissDeleteDialog)
            advanceUntilIdle()

            assertNull(viewModel.uiState.value.deleteTarget)
            assertTrue(repository.deletedStoryIds.isEmpty())
        }

    @Test
    fun `옵션 시트에서 연 신고는 그 카드의 스토리로 나가고 시트를 닫는다`() =
        runTest(dispatcher) {
            val repository = FakeStoryRepository()
            val viewModel = studioViewModel(FakeCreationProgressAccess(), repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()
            val target =
                viewModel.uiState.value.stories
                    .first()

            viewModel.onIntent(StudioIntent.OpenCardOptions(StudioCard.Story(target)))
            advanceUntilIdle()
            viewModel.onIntent(StudioIntent.Report(StoryReportAction.Open))
            advanceUntilIdle()
            // 신고하기는 옵션 시트를 닫고 신고 시트를 연다 — 두 시트가 겹치지 않는다.
            assertNull(viewModel.uiState.value.optionsTarget)
            assertTrue(viewModel.uiState.value.report.isSheetOpen)

            viewModel.onIntent(StudioIntent.Report(StoryReportAction.SelectReason(StoryReportReason.SPAM)))
            advanceUntilIdle()
            viewModel.onIntent(StudioIntent.Report(StoryReportAction.Submit))
            advanceUntilIdle()

            assertEquals(listOf(target.id), repository.reportedStoryIds)
            assertFalse(viewModel.uiState.value.report.isSheetOpen)
            assertNull(viewModel.uiState.value.reportStoryId)
        }

    @Test
    fun `완성 중 요청만 있으면 묻지 않고 새 생성으로 진입하고 새로고침이 요청 상태를 조회한다`() =
        runTest(dispatcher) {
            val store = FakeCreationProgressAccess(requests = listOf(pendingRequest("a"), pendingRequest("b")))
            val repository = FakeStoryRepository()
            repository.queuedResults.add(DomainResult.Success(emptyList()))
            val viewModel = studioViewModel(store, repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            // 완성 스토리가 0개여도 로컬 카드가 있어 목록으로 그린다.
            assertTrue(viewModel.uiState.value.hasLocalCards)
            assertEquals(2, viewModel.uiState.value.completionRequests.size)
            assertEquals(1, store.refreshCount)
            assertEquals(1, store.draftRefreshCount)

            viewModel.onIntent(StudioIntent.Refresh)
            advanceUntilIdle()
            assertEquals(2, store.refreshCount)
            assertEquals(2, store.draftRefreshCount)

            viewModel.onIntent(StudioIntent.CreateStory)
            advanceUntilIdle()
            assertEquals(
                StudioEffect.NavigateToCreate,
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )
        }

    @Test
    fun `완성 중 카드가 있는 동안만 5초마다 요청 상태를 조회한다`() =
        runTest(dispatcher) {
            val store = FakeCreationProgressAccess(requests = listOf(pendingRequest("a")))
            val viewModel = studioViewModel(store, FakeStoryRepository(), NoOpAnalytics)
            val polling = launch { viewModel.drivePendingCompletionPolling() }
            // 주기 루프는 끝이 없어 advanceUntilIdle 을 쓰면 가상 시간을 무한히 소비한다.
            runCurrent()
            assertEquals(0, store.refreshCount)

            advanceTimeBy(5_001)
            assertEquals(1, store.refreshCount)
            advanceTimeBy(5_000)
            assertEquals(2, store.refreshCount)

            // 미확정 요청이 사라지면 더 조회하지 않는다.
            store.emitRequests(emptyList())
            advanceTimeBy(20_000)
            assertEquals(2, store.refreshCount)
            polling.cancel()
        }

    @Test
    fun `완료된 요청은 목록에 같은 스토리가 실리면 지워지고 아직 없으면 목록을 다시 읽는다`() =
        runTest(dispatcher) {
            val store = FakeCreationProgressAccess()
            val repository = FakeStoryRepository()
            val viewModel = studioViewModel(store, repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            // 목록에 없는 완료 — 카드는 남고 목록을 한 번만 다시 읽는다.
            store.emitRequests(listOf(completedRequest("x", storyId = "story-new")))
            advanceUntilIdle()
            assertEquals(2, repository.myStoriesCallCount)
            assertTrue(store.deletedRequestIds.isEmpty())
            assertEquals(1, viewModel.uiState.value.completionRequests.size)

            // 목록에 실린 완료 — 요청 행을 지워 중복 카드를 막는다.
            store.emitRequests(listOf(completedRequest("y", storyId = "story-1")))
            advanceUntilIdle()
            assertEquals(listOf("y"), store.deletedRequestIds)
            assertTrue(
                viewModel.uiState.value.completionRequests
                    .isEmpty(),
            )
        }

    @Test
    fun `화면을 떠나 폴링을 취소하면 완성 요청 조회도 멈춘다`() =
        runTest(dispatcher) {
            val store = FakeCreationProgressAccess(requests = listOf(pendingRequest("a")))
            val viewModel = studioViewModel(store, FakeStoryRepository(), NoOpAnalytics)
            val polling = launch { viewModel.drivePendingCompletionPolling() }
            runCurrent()
            advanceTimeBy(5_001)
            assertEquals(1, store.refreshCount)

            polling.cancel()
            advanceTimeBy(20_000)
            assertEquals(1, store.refreshCount)
        }

    @Test
    fun `완료된 요청은 목록에서 스토리를 확인한 뒤에만 한 번 지우고 목록은 한 번만 다시 읽는다`() =
        runTest(dispatcher) {
            val store = FakeCreationProgressAccess()
            val repository = FakeStoryRepository()
            val viewModel = studioViewModel(store, repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            store.emitRequests(listOf(completedRequest("x", storyId = "story-new")))
            advanceUntilIdle()
            store.emitRequests(listOf(completedRequest("x", storyId = "story-new"), pendingRequest("p")))
            advanceUntilIdle()
            assertEquals(2, repository.myStoriesCallCount)
            assertEquals(0, store.deleteRequestCallCount)

            val gate = CompletableDeferred<Unit>()
            store.deleteRequestGate = gate
            repository.queuedResults.add(DomainResult.Success(sampleStories() + newStory()))
            viewModel.onIntent(StudioIntent.Refresh)
            advanceUntilIdle()
            store.emitRequests(listOf(completedRequest("x", storyId = "story-new")))
            advanceUntilIdle()
            assertEquals(1, store.deleteRequestCallCount)

            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf("x"), store.deletedRequestIds)
            assertTrue(
                viewModel.uiState.value.completionRequests
                    .isEmpty(),
            )
            assertEquals(3, repository.myStoriesCallCount)
        }

    @Test
    fun `완료 요청 삭제에 실패하면 요청이 다시 흘러올 때 다시 지운다`() =
        runTest(dispatcher) {
            val store = FakeCreationProgressAccess()
            store.deleteSucceeds = false
            val repository = FakeStoryRepository()
            val viewModel = studioViewModel(store, repository, NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            store.emitRequests(listOf(completedRequest("y", storyId = "story-1")))
            advanceUntilIdle()
            assertEquals(1, store.deleteRequestCallCount)
            assertEquals(1, viewModel.uiState.value.completionRequests.size)

            store.deleteSucceeds = true
            store.emitRequests(listOf(completedRequest("y", storyId = "story-1"), pendingRequest("p")))
            advanceUntilIdle()
            assertEquals(2, store.deleteRequestCallCount)
            assertEquals(listOf("y"), store.deletedRequestIds)
        }

    @Test
    fun `초안 카드 삭제는 확인 뒤 그 초안만 지우고 실패하면 카드를 남긴다`() =
        runTest(dispatcher) {
            val store =
                FakeCreationProgressAccess(
                    drafts = listOf(draftRecord(selectedIndex = 0), generatingRecord()),
                    requests = listOf(pendingRequest("a")),
                )
            val viewModel = studioViewModel(store, FakeStoryRepository(), NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            store.discardSucceeds = false
            viewModel.onIntent(StudioIntent.OpenCardOptions(StudioCard.Draft(GENERATING_DRAFT_ID)))
            advanceUntilIdle()
            viewModel.onIntent(StudioIntent.RequestDelete)
            advanceUntilIdle()
            assertEquals(StudioCard.Draft(GENERATING_DRAFT_ID), viewModel.uiState.value.deleteTarget)
            viewModel.onIntent(StudioIntent.ConfirmDelete)
            advanceUntilIdle()
            assertEquals(2, viewModel.uiState.value.drafts.size)
            assertEquals(
                StudioEffect.ShowStoryDeleteFailed,
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )

            store.discardSucceeds = true
            viewModel.onIntent(StudioIntent.OpenCardOptions(StudioCard.Draft(GENERATING_DRAFT_ID)))
            advanceUntilIdle()
            viewModel.onIntent(StudioIntent.RequestDelete)
            advanceUntilIdle()
            viewModel.onIntent(StudioIntent.ConfirmDelete)
            advanceUntilIdle()
            assertEquals(listOf(draftRecord(selectedIndex = 0)), viewModel.uiState.value.drafts)
            assertNull(viewModel.uiState.value.deleteTarget)
            assertEquals(listOf(pendingRequest("a")), store.currentRequests)
        }

    @Test
    fun `만들고 있는 스토리 카드가 5장이면 새로 만들지 않고 안내한다`() =
        runTest(dispatcher) {
            val viewModel = studioViewModel(FakeCreationProgressAccess(drafts(5)), FakeStoryRepository(), NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            viewModel.onIntent(StudioIntent.CreateStory)
            advanceUntilIdle()

            assertEquals(StudioEffect.ShowDraftLimit, withTimeoutOrNull(1_000) { viewModel.uiEffect.first() })
        }

    @Test
    fun `카드가 4장이면 새로 만든다`() =
        runTest(dispatcher) {
            val viewModel = studioViewModel(FakeCreationProgressAccess(drafts(4)), FakeStoryRepository(), NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            viewModel.onIntent(StudioIntent.CreateStory)
            advanceUntilIdle()

            assertEquals(StudioEffect.NavigateToCreate, withTimeoutOrNull(1_000) { viewModel.uiEffect.first() })
        }

    @Test
    fun `첫 조회는 내 스토리, 초안 목록, 검수 제출본을 모두 받을 때까지 한 스켈레톤으로 덮는다`() =
        runTest(dispatcher) {
            val access = FakeCreationProgressAccess(drafts(1))
            val draftGate = CompletableDeferred<Unit>()
            access.draftRefreshGate = draftGate
            val viewModel = studioViewModel(access, FakeStoryRepository(), NoOpAnalytics)

            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isLoading)
            assertTrue(viewModel.uiState.value.isListLoading)

            draftGate.complete(Unit)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isListLoading)
        }

    @Test
    fun `다시 돌아올 때는 덮지 않고 조용히 바꾼다`() =
        runTest(dispatcher) {
            val access = FakeCreationProgressAccess(drafts(1))
            val viewModel = studioViewModel(access, FakeStoryRepository(), NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            access.draftRefreshGate = CompletableDeferred()
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.isListLoading)
        }

    @Test
    fun `같은 ID 의 기기 안 카드와 서버 카드는 이어서 만들기와 삭제를 따로 한다`() =
        runTest(dispatcher) {
            val local = CreationProgressSummary("same", CreationStage.STORY_DRAFT, CreationResumePoint.StorylineStep)
            val server =
                local.copy(
                    stage = CreationStage.KEYWORD_DRAFT,
                    resumePoint = CreationResumePoint.KeywordStep,
                    onServer = true,
                )
            val access = FakeCreationProgressAccess(listOf(local, server))
            val viewModel = studioViewModel(access, FakeStoryRepository(), NoOpAnalytics)
            viewModel.onIntent(StudioIntent.ScreenShown)
            advanceUntilIdle()

            viewModel.onIntent(StudioIntent.ResumeCreation("same", onServer = true))
            advanceUntilIdle()
            assertEquals(
                StudioEffect.NavigateToResume("same", CreationResumePoint.KeywordStep, onServer = true),
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )

            viewModel.onIntent(StudioIntent.OpenCardOptions(StudioCard.Draft("same", onServer = true)))
            advanceUntilIdle()
            viewModel.onIntent(StudioIntent.RequestDelete)
            advanceUntilIdle()
            viewModel.onIntent(StudioIntent.ConfirmDelete)
            advanceUntilIdle()
            assertEquals(listOf("same" to true), access.discarded)
        }

    @Test
    fun `완성에 실패해 초안으로 되돌아오면 안내한다`() =
        runTest(dispatcher) {
            val access = FakeCreationProgressAccess()
            val viewModel = studioViewModel(access, FakeStoryRepository(), NoOpAnalytics)
            advanceUntilIdle()

            access.completionFailures.emit(CompletionFailure.CONTENT_REJECTED)
            advanceUntilIdle()

            assertEquals(
                StudioEffect.ShowCompletionFailed(CompletionFailure.CONTENT_REJECTED),
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )
        }

    private fun drafts(count: Int): List<CreationProgressSummary> =
        (1..count).map { CreationProgressSummary("d$it", CreationStage.KEYWORD_DRAFT, CreationResumePoint.KeywordStep) }
}

private const val GENERATING_DRAFT_ID = "draft-generating"

private fun generatingRecord(): CreationProgressSummary =
    CreationProgressSummary(GENERATING_DRAFT_ID, CreationStage.STORYLINE_GENERATION, CreationResumePoint.StorylineStep)

private fun draftRecord(selectedIndex: Int): CreationProgressSummary =
    CreationProgressSummary(
        "draft-$selectedIndex",
        CreationStage.STORY_DRAFT,
        CreationResumePoint.AdditionalInfoStep(selectedIndex),
    )

private fun newStory() = sampleStories().first().copy(id = "story-new")

private fun pendingRequest(id: String): CompletionRequestSummary =
    CompletionRequestSummary(requestId = id, submittedAt = 1L, status = CompletionRequestStatus.PENDING)

private fun completedRequest(
    id: String,
    storyId: String,
): CompletionRequestSummary =
    CompletionRequestSummary(
        requestId = id,
        submittedAt = 1L,
        status = CompletionRequestStatus.COMPLETED,
        storyId = storyId,
        storyTitle = "완성",
    )

private fun studioViewModel(
    store: CreationProgressAccess,
    repository: FakeStoryRepository,
    analytics: app.manyak.analytics.domain.Analytics,
    tutorial: FakeCreateTutorialProgress = FakeCreateTutorialProgress(),
): StudioViewModel = StudioViewModel(store, repository, analytics, repository, tutorial)
