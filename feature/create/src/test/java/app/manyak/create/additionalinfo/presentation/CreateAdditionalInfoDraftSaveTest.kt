package app.manyak.create.additionalinfo.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.entity.CreateStep
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.create.entity.CreationProgress
import app.manyak.create.entity.PendingStoryCreation
import app.manyak.create.presentation.state.DraftSaveMessage
import app.manyak.create.presentation.state.StorylineGenerationStore
import app.manyak.create.testing.FakePendingStoryCreationStore
import app.manyak.create.testing.FakeSimpleDraftStore
import app.manyak.create.testing.FakeStoryCompletionSubmitter
import app.manyak.create.testing.FakeStoryCreationRepository
import app.manyak.create.testing.TEST_DRAFT_ID
import app.manyak.create.testing.sampleGenerationCommand
import app.manyak.create.testing.sampleStorylineGeneration
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CreateAdditionalInfoDraftSaveTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    @Test
    fun `임시 저장 이벤트는 실제로 쓴 저장에만 보낸다`() =
        runTest(dispatcher) {
            val tracked = mutableListOf<AnalyticsEvent>()
            val analytics =
                object : Analytics {
                    override fun track(event: AnalyticsEvent) {
                        tracked += event
                    }
                }
            val fixture = loadedViewModel(selectedStorylineIndex = 0, analytics = analytics)
            advanceUntilIdle()

            fixture.pendingStore.writeSucceeds = false
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.SaveDraft)
            advanceUntilIdle()
            assertTrue(tracked.none { it is AnalyticsEvent.DraftSaved })

            fixture.pendingStore.writeSucceeds = true
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.SaveDraft)
            advanceUntilIdle()
            repeat(2) {
                fixture.viewModel.onIntent(CreateAdditionalInfoIntent.SaveDraftInBackground)
                advanceUntilIdle()
            }

            assertEquals(
                listOf(AnalyticsEvent.DraftSaved(CreateStep.ADDITIONAL_INFO)),
                tracked.filterIsInstance<AnalyticsEvent.DraftSaved>(),
            )
        }

    @Test
    fun `임시 저장 중에 이탈을 확정해도 저장은 끝까지 쓴다`() =
        runTest(dispatcher) {
            val fixture = loadedViewModel(selectedStorylineIndex = 0)
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.ChangeInput(inputId = 0, value = "배경은 서울"))
            advanceUntilIdle()

            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.SaveDraft)
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.ConfirmLeaveFunnel)
            advanceUntilIdle()

            val record = fixture.pendingStore.read(TEST_DRAFT_ID) as PendingStoryCreation.Draft
            assertEquals(listOf("배경은 서울"), record.progress.additionalInfoInputs)
        }

    @Test
    fun `저장을 기다리는 이탈 중에 다시 뒤로 가도 이탈은 한 번만 일어난다`() =
        runTest(dispatcher) {
            val tracked = mutableListOf<AnalyticsEvent>()
            val analytics =
                object : Analytics {
                    override fun track(event: AnalyticsEvent) {
                        tracked += event
                    }
                }
            val fixture = loadedViewModel(selectedStorylineIndex = 0, analytics = analytics)
            val effects = mutableListOf<CreateAdditionalInfoEffect>()
            backgroundScope.launch { fixture.viewModel.uiEffect.collect(effects::add) }
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.ChangeInput(inputId = 0, value = "배경은 서울"))
            advanceUntilIdle()

            val gate = CompletableDeferred<Unit>()
            fixture.pendingStore.writeGate = gate
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.SaveDraft)
            runCurrent()
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.ConfirmLeaveFunnel)
            runCurrent()
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.LeaveFunnel)
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.ConfirmLeaveFunnel)
            runCurrent()
            gate.complete(Unit)
            advanceUntilIdle()
            // 배경 수집은 advanceUntilIdle 이 돌리지 않는다.
            runCurrent()

            assertEquals(
                listOf(AnalyticsEvent.CreateExitButtonClicked(CreateStep.ADDITIONAL_INFO)),
                tracked.filterIsInstance<AnalyticsEvent.CreateExitButtonClicked>(),
            )
            assertEquals(listOf(CreateAdditionalInfoEffect.ExitFunnel), effects)
        }

    @Test
    fun `서버 초안을 읽지 못하면 다시 시도로 진입을 마치고 저장본을 되살린다`() =
        runTest(dispatcher) {
            val repository = FakeStoryCreationRepository()
            val server = FakeSimpleDraftStore().apply { openResult = DomainResult.Failure(DomainError.Network) }
            val store =
                StorylineGenerationStore(
                    repository,
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    server,
                ).bind(TEST_DRAFT_ID)
            val viewModel = additionalInfoViewModel(store, repository)
            advanceUntilIdle()

            assertTrue(viewModel.uiState.value.entryFailed)
            assertTrue(viewModel.uiState.value.isRestoring)

            server.openResult = null
            server.stored[TEST_DRAFT_ID] = storyDraft(inputs = listOf("배경은 서울")) to 3
            viewModel.onIntent(CreateAdditionalInfoIntent.RetryEntry)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.entryFailed)
            assertFalse(state.isRestoring)
            assertEquals(listOf("배경은 서울"), state.additionalInfos.map { it.value })
            assertFalse(store.draftSave.value.hasUnsavedChanges)
        }

    @Test
    fun `충돌 확인에서 저장하기를 고르면 서버 버전으로 덮어쓰고 저장 이벤트를 한 번 보낸다`() =
        runTest(dispatcher) {
            val tracked = mutableListOf<AnalyticsEvent>()
            val analytics =
                object : Analytics {
                    override fun track(event: AnalyticsEvent) {
                        tracked += event
                    }
                }
            val repository = FakeStoryCreationRepository()
            val server = FakeSimpleDraftStore()
            server.stored[TEST_DRAFT_ID] = storyDraft(inputs = emptyList()) to 3
            val store =
                StorylineGenerationStore(
                    repository,
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    server,
                ).bind(TEST_DRAFT_ID)
            val viewModel = additionalInfoViewModel(store, repository, analytics = analytics)
            val messages = mutableListOf<DraftSaveMessage>()
            backgroundScope.launch { viewModel.draftMessages.collect(messages::add) }
            advanceUntilIdle()
            server.stored[TEST_DRAFT_ID] = storyDraft(inputs = listOf("다른 기기")) to 5

            viewModel.onIntent(CreateAdditionalInfoIntent.ChangeInput(inputId = 0, value = "배경은 서울"))
            advanceUntilIdle()
            viewModel.onIntent(CreateAdditionalInfoIntent.SaveDraft)
            advanceUntilIdle()

            assertEquals(5, store.draftSave.value.conflictVersion)
            assertTrue(tracked.none { it is AnalyticsEvent.DraftSaved })

            viewModel.onIntent(CreateAdditionalInfoIntent.ResolveDraftConflict(overwrite = true))
            advanceUntilIdle()
            runCurrent()

            assertNull(store.draftSave.value.conflictVersion)
            assertEquals(listOf(3, 5), server.saves.map { it.baseVersion })
            val saved = server.stored.getValue(TEST_DRAFT_ID).first as PendingStoryCreation.Draft
            assertEquals(listOf("배경은 서울"), saved.progress.additionalInfoInputs)
            assertEquals(listOf(DraftSaveMessage.SAVED), messages)
            assertEquals(
                listOf(AnalyticsEvent.DraftSaved(CreateStep.ADDITIONAL_INFO)),
                tracked.filterIsInstance<AnalyticsEvent.DraftSaved>(),
            )
        }

    @Test
    fun `이탈 처리 없이 걷힌 화면에 같은 초안으로 다시 들어오면 스토어의 입력으로 열고 저장본을 지우지 않는다`() =
        runTest(dispatcher) {
            val repository = FakeStoryCreationRepository()
            val server = FakeSimpleDraftStore()
            server.stored[TEST_DRAFT_ID] = storyDraft(inputs = listOf("배경은 서울")) to 3
            val store =
                StorylineGenerationStore(
                    repository,
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    server,
                ).bind(TEST_DRAFT_ID)
            val first = additionalInfoViewModel(store, repository)
            advanceUntilIdle()
            first.onIntent(CreateAdditionalInfoIntent.ChangeInput(inputId = 0, value = "배경은 부산"))
            advanceUntilIdle()

            first.viewModelScope.cancel()
            val second = additionalInfoViewModel(store, repository)
            advanceUntilIdle()
            second.onIntent(CreateAdditionalInfoIntent.SaveDraftInBackground)
            advanceUntilIdle()

            // 이 단계는 세션을 다시 읽지 않고 스토어에 남은 입력으로 연다. 저장하지 않은 입력도 그대로 남는다.
            val inputs = second.uiState.value.additionalInfos
            assertEquals(listOf("배경은 부산"), inputs.map { it.value })
            val saved = server.stored.getValue(TEST_DRAFT_ID).first as PendingStoryCreation.Draft
            assertEquals(listOf("배경은 부산"), saved.progress.additionalInfoInputs)
        }

    private fun storyDraft(inputs: List<String>): PendingStoryCreation.Draft =
        PendingStoryCreation.Draft(
            generationCommand = sampleGenerationCommand(),
            generation = sampleStorylineGeneration(),
            progress = CreationProgress(selectedStorylineIndex = 0, additionalInfoInputs = inputs),
        )
}
