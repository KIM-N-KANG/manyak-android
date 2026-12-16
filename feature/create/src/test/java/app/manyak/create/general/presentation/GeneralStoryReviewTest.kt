package app.manyak.create.general.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.auth.domain.SessionGate
import app.manyak.common.domain.chat.ChatStarter
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.chat.CreatedChat
import app.manyak.create.entity.StoryTag
import app.manyak.create.entity.StoryTagCategory
import app.manyak.create.general.data.GeneralReviewWatch
import app.manyak.create.general.entity.GeneralStoryContent
import app.manyak.create.general.entity.GeneralStoryEditor
import app.manyak.create.general.entity.GeneralSubmission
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

    private fun TestScope.submittedScreen(): ScreenFake {
        val screen = ScreenFake(this, model())
        runCurrent()
        screen.start()
        screen.model.onIntent(GeneralEditorIntent.Submit)
        runCurrent()
        return screen
    }

    private fun TestScope.model(): GeneralStoryViewModel =
        GeneralStoryViewModel(
            entry = GeneralEditorEntry.Draft("draft"),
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

    private class RecordingAnalytics : Analytics {
        val events = mutableListOf<AnalyticsEvent>()

        override fun track(event: AnalyticsEvent) {
            events += event
        }

        fun resultsShown(status: String) =
            events.count { it is AnalyticsEvent.GeneralCreateReviewResultShown && it.result == status }
    }
}
