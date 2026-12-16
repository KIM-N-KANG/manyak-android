package app.manyak.create.general.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.auth.domain.SessionGate
import app.manyak.common.domain.chat.ChatStarter
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.chat.CreatedChat
import app.manyak.create.entity.StoryTag
import app.manyak.create.entity.StoryTagCategory
import app.manyak.create.general.data.GeneralReviewWatch
import app.manyak.create.general.entity.GeneralField
import app.manyak.create.general.entity.GeneralFieldTarget
import app.manyak.create.general.entity.GeneralModerationIssue
import app.manyak.create.general.entity.GeneralStoryContent
import app.manyak.create.general.entity.GeneralStoryEditor
import app.manyak.create.general.entity.GeneralStoryForm
import app.manyak.create.general.entity.GeneralStorySaveResult
import app.manyak.create.general.entity.GeneralSubmission
import app.manyak.create.general.entity.GeneralTab
import app.manyak.create.testing.FakeStoryCreationRepository
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 화면이 STARTED 동안만 검수를 조회하고 효과를 받는 것을 흉내 내어, 나갔다 돌아올 때의 결과 처리를 본다. */
@OptIn(ExperimentalCoroutinesApi::class)
class GeneralStoryReviewTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    private val models = mutableListOf<GeneralStoryViewModel>()
    private val repository = GeneralEditorRepositoryFake()
    private val drafts = GeneralDraftStoreFake()
    private val chats = ChatStarterFake()
    private val analytics = RecordingAnalytics()

    @After fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
    }

    @Test
    fun leaving_during_chat_creation_creates_one_chat_and_moves_on_return() =
        runTest(dispatcher) {
            reviewReturns("APPROVED")
            chats.gate = CompletableDeferred()
            val screen = submittedScreen()
            advanceTimeBy(1_001)
            runCurrent()
            assertEquals(1, chats.calls)

            screen.stop()
            chats.gate?.complete(Unit)
            runCurrent()
            screen.start()
            advanceTimeBy(5_000)
            runCurrent()

            assertEquals(1, chats.calls)
            assertEquals(listOf(GeneralEditorEffect.Approved("story", "chat")), screen.approvals())
            assertEquals(1, analytics.resultsShown("approved"))
            screen.stop()
        }

    @Test
    fun returning_after_the_deadline_shows_an_approval_that_arrived_while_away() =
        runTest(dispatcher) {
            reviewReturns("PENDING")
            val screen = submittedScreen()
            advanceTimeBy(5_000)
            runCurrent()
            screen.stop()
            reviewReturns("APPROVED")
            advanceTimeBy(65_000)
            runCurrent()

            screen.start()
            runCurrent()

            assertEquals(listOf(GeneralEditorEffect.Approved("story", "chat")), screen.approvals())
            assertFalse(GeneralEditorEffect.Message(GeneralEditorMessage.TIMEOUT_CREATE) in screen.effects)
            assertFalse(GeneralEditorEffect.Close in screen.effects)
            assertEquals(0, analytics.resultsShown("timeout"))
            screen.stop()
        }

    @Test
    fun a_timeout_before_the_acceptance_record_is_announced_once_and_closes_after_retry() =
        runTest(dispatcher) {
            reviewReturns("PENDING")
            drafts.acceptedSucceeds = false
            val screen = submittedScreen()
            advanceTimeBy(61_000)
            runCurrent()
            assertFalse(GeneralEditorEffect.Close in screen.effects)

            screen.stop()
            screen.start()
            advanceTimeBy(5_000)
            runCurrent()
            val timeout = GeneralEditorEffect.Message(GeneralEditorMessage.TIMEOUT_CREATE)
            assertEquals(1, screen.effects.count { it == timeout })
            assertEquals(1, analytics.resultsShown("timeout"))

            drafts.acceptedSucceeds = true
            screen.model.onIntent(GeneralEditorIntent.Retry)
            runCurrent()
            assertTrue(GeneralEditorEffect.Close in screen.effects)
            screen.stop()
        }

    @Test
    fun an_approval_held_for_the_acceptance_record_creates_one_chat_after_retry() =
        runTest(dispatcher) {
            reviewReturns("APPROVED")
            drafts.acceptedSucceeds = false
            val screen = submittedScreen()
            advanceTimeBy(5_000)
            runCurrent()
            screen.stop()
            screen.start()
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(0, chats.calls)

            drafts.acceptedSucceeds = true
            screen.model.onIntent(GeneralEditorIntent.Retry)
            runCurrent()

            assertEquals(1, chats.calls)
            assertEquals(listOf(GeneralEditorEffect.Approved("story", "chat")), screen.approvals())
            screen.stop()
        }

    @Test
    fun an_approval_held_while_recording_is_shown_once_a_later_attempt_records() =
        runTest(dispatcher) {
            reviewReturns("APPROVED")
            drafts.acceptedSucceeds = false
            val screen = submittedScreen()
            advanceTimeBy(1_500)
            runCurrent()
            assertEquals(1, repository.fetches)
            assertEquals(0, chats.calls)
            assertEquals(0, analytics.resultsShown("approved"))

            drafts.acceptedSucceeds = true
            advanceTimeBy(1_000)
            runCurrent()

            assertEquals(3, drafts.acceptedWrites)
            assertEquals(1, chats.calls)
            assertEquals(listOf(GeneralEditorEffect.Approved("story", "chat")), screen.approvals())
            assertEquals(1, analytics.resultsShown("approved"))
            assertNotEquals(GeneralSubmitStatus.RECORD_FAILED, screen.model.uiState.value.submitStatus)
            screen.stop()
        }

    @Test
    fun a_failed_chat_still_moves_to_the_story_and_is_not_retried_on_return() =
        runTest(dispatcher) {
            reviewReturns("APPROVED")
            chats.result = DomainResult.Failure(DomainError.Network)
            val screen = submittedScreen()
            advanceTimeBy(1_001)
            runCurrent()
            screen.stop()
            screen.start()
            advanceTimeBy(5_000)
            runCurrent()

            assertEquals(1, chats.calls)
            assertTrue(GeneralEditorEffect.Message(GeneralEditorMessage.CHAT_FAILED) in screen.effects)
            assertEquals(listOf(GeneralEditorEffect.Approved("story", null)), screen.approvals())
            screen.stop()
        }

    @Test
    fun a_closed_screen_lets_the_started_chat_request_finish_once_without_moving() =
        runTest(dispatcher) {
            reviewReturns("APPROVED")
            chats.gate = CompletableDeferred()
            val screen = submittedScreen()
            advanceTimeBy(1_001)
            runCurrent()

            screen.stop()
            screen.model.viewModelScope.cancel()
            chats.gate?.complete(Unit)
            runCurrent()
            screen.start()
            runCurrent()

            assertEquals(1, chats.calls)
            assertEquals(1, chats.completed)
            assertEquals(emptyList<GeneralEditorEffect>(), screen.approvals())
            screen.stop()
        }

    @Test
    fun a_resubmission_with_the_same_id_is_reviewed_again() =
        runTest(dispatcher) {
            reviewReturns("REJECTED")
            val screen = submittedScreen()
            advanceTimeBy(1_001)
            runCurrent()
            val rejected = screen.model.uiState.value.submission
            assertEquals("REJECTED", rejected?.status)

            reviewReturns("APPROVED")
            screen.model.onIntent(GeneralEditorIntent.Submit)
            runCurrent()
            assertEquals(1, repository.puts)
            advanceTimeBy(1_001)
            runCurrent()

            assertEquals(listOf(GeneralEditorEffect.Approved("story", "chat")), screen.approvals())
            screen.stop()
        }

    @Test
    fun a_recorded_submission_that_times_out_is_announced_once_and_closes() =
        runTest(dispatcher) {
            reviewReturns("PENDING")
            val screen = submittedScreen()
            advanceTimeBy(61_000)
            runCurrent()
            val fetched = repository.fetches
            advanceTimeBy(5_000)
            runCurrent()

            val timeout = GeneralEditorEffect.Message(GeneralEditorMessage.TIMEOUT_CREATE)
            assertEquals(1, screen.effects.count { it == timeout })
            assertEquals(1, screen.effects.count { it == GeneralEditorEffect.Close })
            assertEquals(1, analytics.resultsShown("timeout"))
            assertEquals(1, analytics.events.count { it is AnalyticsEvent.GeneralCreateCompleted })
            assertEquals(fetched, repository.fetches)
            screen.stop()
        }

    @Test
    fun an_edit_approval_announces_the_update_without_a_chat() =
        runTest(dispatcher) {
            submissionReturns(null)
            repository.updateResult = { DomainResult.Success(GeneralStorySaveResult.Accepted("submission")) }
            val screen = openedScreen(GeneralEditorEntry.Edit("story"))
            reviewReturns("APPROVED")
            editAndSubmit(screen)
            advanceTimeBy(1_001)
            runCurrent()

            assertEquals(0, chats.calls)
            assertEquals(
                listOf(
                    GeneralEditorEffect.Message(GeneralEditorMessage.REVIEWING),
                    GeneralEditorEffect.Message(GeneralEditorMessage.UPDATED),
                    GeneralEditorEffect.Close,
                ),
                screen.effects,
            )
            assertEquals(1, analytics.events.count { it == AnalyticsEvent.StoryEditCompleted("story") })
            assertEquals(0, analytics.events.count { it is AnalyticsEvent.GeneralCreateReviewResultShown })
            screen.stop()
        }

    @Test
    fun an_edit_rejection_shows_the_reasons_and_resends_every_field() =
        runTest(dispatcher) {
            submissionReturns(null)
            repository.updateResult = { DomainResult.Success(GeneralStorySaveResult.Accepted("submission")) }
            val screen = openedScreen(GeneralEditorEntry.Edit("story"))
            submissionReturns(
                GeneralSubmission("submission", "REJECTED", listOf(GeneralModerationIssue("title", "부적절한 제목"))),
            )
            val original = editAndSubmit(screen)
            assertNull(repository.patches.single().storySettings)
            advanceTimeBy(1_001)
            runCurrent()

            val rejected = screen.model.uiState.value
            assertEquals("REJECTED", rejected.submission?.status)
            assertEquals(setOf(GeneralFieldTarget(GeneralTab.PROFILE, GeneralField.TITLE)), rejected.serverErrors.keys)
            assertTrue(rejected.inputsEnabled)
            assertTrue(GeneralEditorEffect.Message(GeneralEditorMessage.REJECTED) in screen.effects)

            // 처음 내용으로 되돌려도 반려된 수정은 모든 필드를 다시 보내야 해서 닫지 않고 보낸다.
            screen.model.onIntent(GeneralEditorIntent.ChangeForm(original))
            runCurrent()
            screen.model.onIntent(GeneralEditorIntent.Submit)
            runCurrent()

            assertEquals(2, repository.patches.size)
            assertNotNull(repository.patches.last().storySettings)
            assertFalse(GeneralEditorEffect.Close in screen.effects)
            screen.stop()
        }

    @Test
    fun an_edit_review_timeout_closes_with_the_edit_message() =
        runTest(dispatcher) {
            submissionReturns(null)
            repository.updateResult = { DomainResult.Success(GeneralStorySaveResult.Accepted("submission")) }
            val screen = openedScreen(GeneralEditorEntry.Edit("story"))
            reviewReturns("PENDING")
            editAndSubmit(screen)
            advanceTimeBy(61_000)
            runCurrent()

            val timeout = GeneralEditorEffect.Message(GeneralEditorMessage.TIMEOUT_EDIT)
            assertEquals(1, screen.effects.count { it == timeout })
            assertTrue(GeneralEditorEffect.Close in screen.effects)
            assertEquals(0, analytics.resultsShown("timeout"))
            screen.stop()
        }

    @Test
    fun an_edit_conflict_shows_the_pending_review_without_polling() =
        runTest(dispatcher) {
            submissionReturns(null)
            repository.updateResult = { DomainResult.Failure(DomainError.Server(409, null, null)) }
            val screen = openedScreen(GeneralEditorEntry.Edit("story"))
            submissionReturns(GeneralSubmission("other", "PENDING"))
            editAndSubmit(screen)

            val state = screen.model.uiState.value
            assertTrue(GeneralEditorEffect.Message(GeneralEditorMessage.PENDING) in screen.effects)
            assertEquals("PENDING", state.submission?.status)
            assertFalse(state.inputsEnabled)
            assertEquals(2, repository.edits)
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(0, repository.fetches)
            screen.stop()
        }

    @Test
    fun a_restored_accepted_draft_records_again_and_resumes_the_review() =
        runTest(dispatcher) {
            drafts.acceptedId = "submission"
            reviewReturns("PENDING")
            val screen = openedScreen()
            val restored = screen.model.uiState.value
            assertEquals(1, drafts.acceptedWrites)
            assertEquals("PENDING", restored.submission?.status)
            assertFalse(restored.inputsEnabled)

            reviewReturns("APPROVED")
            advanceTimeBy(1_001)
            runCurrent()

            assertEquals(0, repository.posts)
            assertEquals(1, chats.calls)
            assertEquals(listOf(GeneralEditorEffect.Approved("story", "chat")), screen.approvals())
            screen.stop()
        }

    @Test
    fun a_restored_draft_whose_record_fails_stays_locked_until_retry() =
        runTest(dispatcher) {
            drafts.acceptedId = "submission"
            drafts.acceptedSucceeds = false
            submissionReturns(GeneralSubmission("submission", "REJECTED"))
            val screen = openedScreen()
            advanceTimeBy(2_001)
            runCurrent()
            val failed = screen.model.uiState.value
            assertEquals(GeneralSubmitStatus.RECORD_FAILED, failed.submitStatus)
            assertEquals("REJECTED", failed.submission?.status)
            assertFalse(failed.inputsEnabled)
            assertTrue(GeneralEditorEffect.Message(GeneralEditorMessage.DRAFT_FAILED) in screen.effects)

            drafts.acceptedSucceeds = true
            screen.model.onIntent(GeneralEditorIntent.Retry)
            runCurrent()
            assertEquals(4, drafts.acceptedWrites)
            assertNotEquals(GeneralSubmitStatus.RECORD_FAILED, screen.model.uiState.value.submitStatus)
            assertTrue(screen.model.uiState.value.inputsEnabled)

            screen.model.onIntent(GeneralEditorIntent.SaveDraft())
            screen.model.onIntent(GeneralEditorIntent.Submit)
            runCurrent()
            assertEquals(0, drafts.saves)
            assertEquals(0, repository.posts)
            assertEquals(1, repository.puts)
            screen.stop()
        }

    @Test
    fun a_submission_entry_follows_the_server_status() =
        runTest(dispatcher) {
            val entry = GeneralEditorEntry.Submission("submission")
            reviewReturns("PENDING")
            val pending = openedScreen(entry)
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(
                listOf(GeneralEditorEffect.Message(GeneralEditorMessage.PENDING), GeneralEditorEffect.Close),
                pending.effects,
            )
            assertEquals(1, repository.fetches)
            pending.stop()

            reviewReturns("APPROVED")
            val approved = openedScreen(entry)
            assertEquals(listOf(GeneralEditorEffect.Approved("story")), approved.effects)
            assertEquals(0, chats.calls)
            approved.stop()

            submissionReturns(GeneralSubmission("submission", "FAILED"))
            val failed = openedScreen(entry)
            assertTrue(failed.model.uiState.value.inputsEnabled)
            failed.model.onIntent(GeneralEditorIntent.Submit)
            runCurrent()
            assertEquals(0, repository.posts)
            assertEquals(listOf<String?>(null), repository.draftIds)
            failed.stop()
        }

    @Test
    fun a_rejected_draft_neither_saves_nor_closes_without_asking() =
        runTest(dispatcher) {
            reviewReturns("REJECTED")
            val screen = submittedScreen()
            advanceTimeBy(1_001)
            runCurrent()
            assertTrue(screen.model.uiState.value.inputsEnabled)

            screen.model.onIntent(GeneralEditorIntent.SaveDraft())
            screen.model.onIntent(GeneralEditorIntent.Close)
            runCurrent()
            assertEquals(0, drafts.saves)
            assertTrue(screen.model.uiState.value.showExit)
            assertFalse(GeneralEditorEffect.Close in screen.effects)
            screen.stop()
        }

    @Test
    fun a_failed_resubmission_is_reported_instead_of_left_unknown() =
        runTest(dispatcher) {
            reviewReturns("REJECTED")
            val screen = submittedScreen()
            advanceTimeBy(1_001)
            runCurrent()

            repository.submitResult = { DomainResult.Failure(DomainError.Server(500, null, null)) }
            screen.model.onIntent(GeneralEditorIntent.Submit)
            runCurrent()

            val state = screen.model.uiState.value
            assertEquals(1, repository.puts)
            assertNotEquals(GeneralSubmitStatus.UNKNOWN, state.submitStatus)
            assertNotEquals(GeneralSubmitStatus.SENDING, state.submitStatus)
            assertTrue(state.inputsEnabled)
            assertEquals(GeneralEditorEffect.Message(GeneralEditorMessage.REGISTER_FAILED), screen.effects.last())
            assertEquals(
                listOf(AnalyticsEvent.GeneralCreateRegisterErrorShown(500)),
                analytics.events.filterIsInstance<AnalyticsEvent.GeneralCreateRegisterErrorShown>(),
            )
            screen.stop()
        }

    private fun reviewReturns(status: String) {
        repository.loadResult = {
            DomainResult.Success(
                GeneralStoryEditor(
                    content = GeneralStoryContent("제목", "소개"),
                    submission = GeneralSubmission("submission", status),
                    storyId = "story",
                ),
            )
        }
    }

    /** 다시 보낼 수 있는 내용을 담은 제출본을 돌려준다. */
    private fun submissionReturns(submission: GeneralSubmission?) {
        repository.loadResult = { DomainResult.Success(generalStoryEditor(submission)) }
    }

    private fun TestScope.submittedScreen(): ScreenFake {
        val screen = openedScreen()
        screen.model.onIntent(GeneralEditorIntent.Submit)
        runCurrent()
        return screen
    }

    private fun TestScope.openedScreen(entry: GeneralEditorEntry = GeneralEditorEntry.Draft("draft")): ScreenFake {
        val screen = ScreenFake(this, model(entry))
        runCurrent()
        screen.start()
        runCurrent()
        return screen
    }

    /** 수정 화면에서 제목을 고쳐 보낸다. 고치기 전 폼을 돌려준다. */
    private fun TestScope.editAndSubmit(screen: ScreenFake): GeneralStoryForm {
        val original = screen.model.uiState.value.form
        screen.model.onIntent(GeneralEditorIntent.ChangeForm(original.copy(title = "고친 제목")))
        runCurrent()
        screen.model.onIntent(GeneralEditorIntent.Submit)
        runCurrent()
        return original
    }

    private fun TestScope.model(entry: GeneralEditorEntry): GeneralStoryViewModel =
        GeneralStoryViewModel(
            entry = entry,
            repository = repository,
            drafts = drafts,
            catalog =
                FakeStoryCreationRepository(
                    DomainResult.Success(listOf(StoryTag(1, "판타지", StoryTagCategory.GENRE))),
                ),
            chatStarter = chats,
            gate = SessionGate(),
            analytics = analytics,
            writeScope = this,
            clock = GeneralEditorClock { testScheduler.currentTime },
            reviewWatch = GeneralReviewWatch { testScheduler.currentTime },
        ).also { models += it }

    /** 화면의 repeatOnLifecycle(STARTED) 블록과 같다. */
    private class ScreenFake(
        private val scope: TestScope,
        val model: GeneralStoryViewModel,
    ) {
        val effects = mutableListOf<GeneralEditorEffect>()
        private var job: Job? = null

        fun start() {
            job =
                scope.launch {
                    launch { model.observeReview() }
                    model.uiEffect.collect { effects += it }
                }
        }

        fun stop() {
            job?.cancel()
        }

        fun approvals() = effects.filterIsInstance<GeneralEditorEffect.Approved>()
    }

    private class ChatStarterFake : ChatStarter {
        var calls = 0
        var completed = 0
        var gate: CompletableDeferred<Unit>? = null
        var result: DomainResult<CreatedChat> = DomainResult.Success(CreatedChat("chat"))

        override suspend fun createChat(
            storyId: String,
            startSettingId: String?,
            personaId: String?,
        ): DomainResult<CreatedChat> {
            calls++
            gate?.await()
            completed++
            return result
        }
    }
}
