package app.manyak.create.keyword.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.entity.CreateStep
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.user.UserProfile
import app.manyak.create.data.database.FakePendingStoryCreationDao
import app.manyak.create.data.database.PendingStoryCreationRoomStore
import app.manyak.create.domain.PendingStoryCreationStore
import app.manyak.create.entity.KeywordCharacterSnapshot
import app.manyak.create.entity.KeywordDraftSnapshot
import app.manyak.create.entity.PendingStoryCreation
import app.manyak.create.entity.ServerDraftLink
import app.manyak.create.entity.SimpleDraftOpen
import app.manyak.create.entity.StoryDraftSave
import app.manyak.create.entity.StoryTag
import app.manyak.create.entity.StoryTagCategory
import app.manyak.create.presentation.state.DraftSaveMessage
import app.manyak.create.presentation.state.DraftSaveStatus
import app.manyak.create.presentation.state.DraftSaveUiState
import app.manyak.create.presentation.state.FunnelEntryOutcome
import app.manyak.create.presentation.state.FunnelExitWarning
import app.manyak.create.presentation.state.StorylineGenerationStore
import app.manyak.create.testing.FakeCreateTutorialProgress
import app.manyak.create.testing.FakePendingStoryCreationStore
import app.manyak.create.testing.FakeSimpleDraftStore
import app.manyak.create.testing.FakeStoryCompletionSubmitter
import app.manyak.create.testing.FakeStoryCreationRepository
import app.manyak.create.testing.FakeUserProfileRepository
import app.manyak.create.testing.TEST_DRAFT_ID
import app.manyak.create.testing.sampleGenerationInput
import app.manyak.create.testing.sampleProfile
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 키워드 단계 임시 저장의 충돌, 안내, 진입 재시도, 이탈 대기, 저장 분석. 화면이 읽는 값만 본다. */
@OptIn(ExperimentalCoroutinesApi::class)
class CreateKeywordDraftSaveTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    @Test
    fun `버튼 저장이 서버와 충돌하면 묻고 저장하기를 고르면 서버 버전으로 덮어쓴 뒤 알린다`() =
        runTest(dispatcher) {
            val harness = harness()
            advanceUntilIdle()
            harness.server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("다른 기기")) to 5
            harness.viewModel.onIntent(CreateKeywordIntent.ToggleProvidedTag(KeywordTarget.Genre, tagId = 1L))
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            advanceUntilIdle()

            assertEquals(5, harness.conflictVersion())
            assertEquals(DraftSaveStatus.IDLE, harness.saveState().status)
            assertTrue(harness.draftSavedEvents().isEmpty())

            harness.viewModel.onIntent(CreateKeywordIntent.ResolveDraftConflict(overwrite = true))
            advanceUntilIdle()
            runCurrent()

            assertNull(harness.conflictVersion())
            assertEquals(listOf(null, 5), harness.server.saves.map { it.baseVersion })
            val (record, version) = harness.server.stored.getValue(TEST_DRAFT_ID)
            assertEquals(listOf(1L), (record as PendingStoryCreation.KeywordDraft).snapshot.selectedGenreTagIds)
            assertEquals(6, version)
            assertEquals(listOf(DraftSaveMessage.SAVED), harness.messages)
            assertEquals(listOf(AnalyticsEvent.DraftSaved(CreateStep.KEYWORD)), harness.draftSavedEvents())
            assertFalse(harness.saveState().hasUnsavedChanges)
        }

    @Test
    fun `충돌 확인에서 닫기를 고르면 서버 내용을 그대로 두고 입력은 저장하지 않은 채 남는다`() =
        runTest(dispatcher) {
            val harness = harness()
            advanceUntilIdle()
            val elsewhere = PendingStoryCreation.KeywordDraft(keyword("다른 기기"))
            harness.server.stored[TEST_DRAFT_ID] = elsewhere to 5
            harness.viewModel.onIntent(CreateKeywordIntent.ToggleProvidedTag(KeywordTarget.Genre, tagId = 1L))
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            advanceUntilIdle()

            harness.viewModel.onIntent(CreateKeywordIntent.ResolveDraftConflict(overwrite = false))
            advanceUntilIdle()
            runCurrent()

            assertNull(harness.conflictVersion())
            assertEquals(1, harness.server.saves.size)
            assertEquals(elsewhere to 5, harness.server.stored.getValue(TEST_DRAFT_ID))
            assertTrue(harness.messages.isEmpty())
            assertTrue(harness.draftSavedEvents().isEmpty())
            assertTrue(harness.saveState().hasUnsavedChanges)
            assertTrue(harness.saveState().canSave)
        }

    @Test
    fun `버튼 저장의 실패는 안내하고 백그라운드 저장의 실패와 충돌은 알리지 않는다`() =
        runTest(dispatcher) {
            val harness = harness()
            advanceUntilIdle()
            harness.server.queuedResults += StoryDraftSave.LimitExceeded
            harness.viewModel.onIntent(CreateKeywordIntent.ToggleProvidedTag(KeywordTarget.Genre, tagId = 1L))
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            advanceUntilIdle()
            runCurrent()

            assertEquals(listOf(DraftSaveMessage.LIMIT), harness.messages)

            harness.server.queuedResults += StoryDraftSave.Failed
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraftInBackground)
            advanceUntilIdle()
            harness.server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("다른 기기")) to 5
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraftInBackground)
            advanceUntilIdle()
            runCurrent()

            assertEquals(3, harness.server.saves.size)
            assertEquals(listOf(DraftSaveMessage.LIMIT), harness.messages)
            assertNull(harness.conflictVersion())
            assertEquals(DraftSaveStatus.IDLE, harness.saveState().status)
            assertTrue(harness.saveState().hasUnsavedChanges)
        }

    @Test
    fun `기기 안 초안의 버튼 저장이 실패해도 실패를 안내한다`() =
        runTest(dispatcher) {
            val pending = FakePendingStoryCreationStore(PendingStoryCreation.KeywordDraft(keyword("홍길동")))
            val harness = harness(pending = pending)
            advanceUntilIdle()
            pending.writeSucceeds = false
            harness.viewModel.onIntent(CreateKeywordIntent.ChangeCharacterName(KeywordTarget.Protagonist, "새 이름"))
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            advanceUntilIdle()
            runCurrent()

            assertTrue(harness.server.saves.isEmpty())
            assertEquals(listOf(DraftSaveMessage.FAILED), harness.messages)
            assertEquals("홍길동", (pending.current as PendingStoryCreation.KeywordDraft).snapshot.protagonist.name)
            assertTrue(harness.draftSavedEvents().isEmpty())
        }

    @Test
    fun `저장 중에 이탈을 확정하면 저장이 끝난 뒤에 떠난다`() =
        runTest(dispatcher) {
            val harness = harness()
            advanceUntilIdle()
            harness.viewModel.onIntent(CreateKeywordIntent.ToggleProvidedTag(KeywordTarget.Genre, tagId = 1L))
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            harness.server.gate = gate

            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()
            harness.viewModel.onIntent(CreateKeywordIntent.ConfirmLeaveFunnel)
            runCurrent()

            assertEquals(DraftSaveStatus.SAVING, harness.saveState().status)
            assertTrue(harness.effects.isEmpty())

            gate.complete(Unit)
            advanceUntilIdle()
            runCurrent()

            val stored = harness.server.stored.getValue(TEST_DRAFT_ID)
            val record = stored.first as PendingStoryCreation.KeywordDraft
            assertEquals(listOf(1L), record.snapshot.selectedGenreTagIds)
            assertEquals(listOf(CreateKeywordEffect.ExitFunnel), harness.effects)
        }

    @Test
    fun `임시 저장 이벤트는 실제로 쓴 저장에만 보낸다`() =
        runTest(dispatcher) {
            val harness = harness()
            advanceUntilIdle()
            harness.server.queuedResults += StoryDraftSave.Failed
            harness.viewModel.onIntent(CreateKeywordIntent.ToggleProvidedTag(KeywordTarget.Genre, tagId = 1L))
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            advanceUntilIdle()

            assertTrue(harness.draftSavedEvents().isEmpty())

            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            advanceUntilIdle()
            repeat(2) {
                harness.viewModel.onIntent(CreateKeywordIntent.SaveDraftInBackground)
                advanceUntilIdle()
            }

            assertEquals(2, harness.server.saves.size)
            assertEquals(listOf(AnalyticsEvent.DraftSaved(CreateStep.KEYWORD)), harness.draftSavedEvents())
        }

    @Test
    fun `새로 시작한 화면의 백그라운드 저장은 서버에 보내지 않고 저장으로 마친다`() =
        runTest(dispatcher) {
            val harness = harness()
            advanceUntilIdle()

            repeat(2) {
                harness.viewModel.onIntent(CreateKeywordIntent.SaveDraftInBackground)
                advanceUntilIdle()
            }

            // 저장할 입력이 없어 서버에 아무것도 보내지 않지만, 빈 입력을 저장한 것으로 세어 한 번 알린다.
            assertTrue(harness.server.saves.isEmpty())
            assertTrue(harness.server.deleted.isEmpty())
            assertEquals(listOf(AnalyticsEvent.DraftSaved(CreateStep.KEYWORD)), harness.draftSavedEvents())
            assertFalse(harness.saveState().canSave)
        }

    @Test
    fun `복원 직후의 백그라운드 저장은 화면에 옮긴 입력을 한 번 쓰고 버튼은 잠근 채 둔다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore()
            server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("홍길동")) to 2
            val harness = harness(server = server)
            advanceUntilIdle()

            assertFalse(harness.saveState().canSave)

            repeat(2) {
                harness.viewModel.onIntent(CreateKeywordIntent.SaveDraftInBackground)
                advanceUntilIdle()
            }

            // 저장본에 없던 빈 주변 인물 섹션을 화면이 채워 넣어, 그 모양으로 한 번 다시 쓴다.
            val save = harness.server.saves.single()
            assertEquals(2, save.baseVersion)
            val written = (save.record as PendingStoryCreation.KeywordDraft).snapshot
            assertEquals("홍길동", written.protagonist.name)
            assertEquals(1, written.supportingCharacters.size)
            assertEquals(listOf(AnalyticsEvent.DraftSaved(CreateStep.KEYWORD)), harness.draftSavedEvents())
            assertFalse(harness.saveState().canSave)
        }

    @Test
    fun `카드로 연 초안을 찾지 못하면 알리고 빈 입력으로 시작한다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore().apply { openResult = DomainResult.Success(SimpleDraftOpen.NotFound()) }
            val harness = harness(server = server, resume = true)
            advanceUntilIdle()
            runCurrent()

            assertEquals(listOf(CreateKeywordEffect.ShowDraftNotFound), harness.effects)
            assertFalse(harness.viewModel.uiState.value.isRestoring)
            assertFalse(harness.saveState().hasUnsavedChanges)
        }

    @Test
    fun `서버 초안을 읽지 못하면 다시 시도로 진입을 마치고 저장본을 되살린다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore().apply { openResult = DomainResult.Failure(DomainError.Network) }
            val harness = harness(server = server, resume = true)
            advanceUntilIdle()

            assertTrue(harness.viewModel.uiState.value.entryFailed)
            assertTrue(harness.viewModel.uiState.value.isRestoring)

            // 판정을 마치지 못한 화면의 저장은 아무것도 쓰지 않는다.
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraftInBackground)
            advanceUntilIdle()
            assertTrue(server.saves.isEmpty())

            server.openResult = null
            server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("홍길동")) to 2
            harness.viewModel.onIntent(CreateKeywordIntent.RetryEntry)
            advanceUntilIdle()

            val state = harness.viewModel.uiState.value
            assertFalse(state.entryFailed)
            assertFalse(state.isRestoring)
            assertEquals("홍길동", state.protagonist.name)
            assertFalse(harness.saveState().hasUnsavedChanges)
            assertTrue(server.saves.isEmpty())
        }

    @Test
    fun `화면이 사라져도 스토어에 넘긴 저장은 끝까지 쓴다`() =
        runTest(dispatcher) {
            val harness = harness()
            advanceUntilIdle()
            harness.viewModel.onIntent(CreateKeywordIntent.ToggleProvidedTag(KeywordTarget.Genre, tagId = 1L))
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            harness.server.gate = gate
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()

            harness.abandon()
            gate.complete(Unit)
            advanceUntilIdle()

            val stored = harness.server.stored.getValue(TEST_DRAFT_ID)
            val record = stored.first as PendingStoryCreation.KeywordDraft
            assertEquals(listOf(1L), record.snapshot.selectedGenreTagIds)
            assertEquals(listOf(AnalyticsEvent.DraftSaved(CreateStep.KEYWORD)), harness.draftSavedEvents())
        }

    @Test
    fun `저장 응답이 멈춰도 이탈은 5초를 넘겨 기다리지 않는다`() =
        runTest(dispatcher) {
            val harness = harness()
            advanceUntilIdle()
            harness.viewModel.onIntent(CreateKeywordIntent.ToggleProvidedTag(KeywordTarget.Genre, tagId = 1L))
            advanceUntilIdle()
            harness.server.gate = CompletableDeferred()
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()

            harness.viewModel.onIntent(CreateKeywordIntent.ConfirmLeaveFunnel)
            runCurrent()
            advanceTimeBy(4_999)
            runCurrent()
            assertTrue(harness.effects.isEmpty())

            advanceTimeBy(2)
            runCurrent()
            assertEquals(listOf(CreateKeywordEffect.ExitFunnel), harness.effects)
        }

    @Test
    fun `앞 저장을 기다리는 사이 로그아웃하면 이어 둔 키워드 저장은 보내지 않는다`() = queuedSaveAfterSessionChange(next = null)

    @Test
    fun `앞 저장을 기다리는 사이 다른 계정으로 바뀌면 이어 둔 키워드 저장은 보내지 않는다`() =
        queuedSaveAfterSessionChange(next = sampleProfile("user-b"))

    /** 먼저 보낸 저장은 시작한 계정의 요청이라 끝까지 간다. 뒤에 이어 둔 저장은 바뀐 세션으로 나가면 안 된다. */
    private fun queuedSaveAfterSessionChange(next: UserProfile?) =
        runTest(dispatcher) {
            val profile = FakeUserProfileRepository(sampleProfile("user-a"))
            val dao = FakePendingStoryCreationDao()
            val harness =
                harness(pending = PendingStoryCreationRoomStore(dao, profile, StandardTestDispatcher(testScheduler)))
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            harness.server.gate = gate
            harness.viewModel.onIntent(CreateKeywordIntent.ToggleProvidedTag(KeywordTarget.Genre, tagId = 1L))
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()
            harness.viewModel.onIntent(CreateKeywordIntent.ChangeCharacterName(KeywordTarget.Protagonist, "홍길동"))
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()

            profile.profile.value = null
            profile.profile.value = next
            gate.complete(Unit)
            advanceUntilIdle()
            runCurrent()

            val save = harness.server.saves.single()
            val record = save.record as PendingStoryCreation.KeywordDraft
            assertEquals("", record.snapshot.protagonist.name)
            assertTrue(dao.rows.isEmpty())
            assertTrue(harness.messages.isEmpty())
        }

    @Test
    fun `이탈 처리 없이 걷힌 화면의 서버 초안을 다시 열면 저장본을 되살리고 지우지 않는다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore()
            server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("홍길동")) to 2
            val first = harness(server = server, resume = true)
            advanceUntilIdle()
            first.viewModel.onIntent(CreateKeywordIntent.ChangeCharacterName(KeywordTarget.Protagonist, "임꺽정"))
            advanceUntilIdle()

            first.abandon()
            val second = reenter(first)
            advanceUntilIdle()
            second.viewModel.onIntent(CreateKeywordIntent.SaveDraftInBackground)
            advanceUntilIdle()

            assertTrue(server.deleted.isEmpty())
            assertEquals("홍길동", storedName(server))
            // 저장하지 않은 입력은 떠날 때처럼 버리고 저장본으로 연다.
            assertEquals("홍길동", second.viewModel.uiState.value.protagonist.name)
            assertFalse(second.saveState().hasUnsavedChanges)
        }

    @Test
    fun `이탈 처리 없이 걷힌 화면의 기기 안 초안을 다시 열면 저장본을 되살리고 지우지 않는다`() =
        runTest(dispatcher) {
            val pending = FakePendingStoryCreationStore(PendingStoryCreation.KeywordDraft(keyword("홍길동")))
            val first = harness(pending = pending, resume = true)
            advanceUntilIdle()

            first.abandon()
            val second = reenter(first)
            advanceUntilIdle()
            second.viewModel.onIntent(CreateKeywordIntent.SaveDraftInBackground)
            advanceUntilIdle()

            val record = pending.current as? PendingStoryCreation.KeywordDraft
            assertEquals("홍길동", record?.snapshot?.protagonist?.name)
            assertEquals("홍길동", second.viewModel.uiState.value.protagonist.name)
        }

    @Test
    fun `걷힌 화면의 저장이 아직 돌면 끝난 뒤의 저장본으로 다시 연다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore()
            server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("홍길동")) to 2
            val first = harness(server = server, resume = true)
            advanceUntilIdle()
            first.viewModel.onIntent(CreateKeywordIntent.ChangeCharacterName(KeywordTarget.Protagonist, "임꺽정"))
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            server.gate = gate
            first.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()

            first.abandon()
            val second = reenter(first)
            runCurrent()
            assertTrue(second.viewModel.uiState.value.isRestoring)

            gate.complete(Unit)
            advanceUntilIdle()
            second.viewModel.onIntent(CreateKeywordIntent.SaveDraftInBackground)
            advanceUntilIdle()

            assertTrue(server.deleted.isEmpty())
            assertEquals("임꺽정", storedName(server))
            assertEquals("임꺽정", second.viewModel.uiState.value.protagonist.name)
        }

    @Test
    fun `걷힌 화면의 저장 응답이 멈추면 5초 뒤 그 저장을 끊고 서버에 남은 저장본으로 다시 연다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore()
            server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("홍길동")) to 2
            val first = harness(server = server, resume = true)
            advanceUntilIdle()
            first.viewModel.onIntent(CreateKeywordIntent.ChangeCharacterName(KeywordTarget.Protagonist, "임꺽정"))
            advanceUntilIdle()
            server.gate = CompletableDeferred()
            first.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()

            first.abandon()
            val second = reenter(first)
            runCurrent()
            advanceTimeBy(4_999)
            runCurrent()
            assertTrue(second.viewModel.uiState.value.isRestoring)

            advanceTimeBy(2)
            runCurrent()

            assertFalse(second.viewModel.uiState.value.isRestoring)
            assertEquals("홍길동", second.viewModel.uiState.value.protagonist.name)
            assertEquals(2, server.stored.getValue(TEST_DRAFT_ID).second)
        }

    @Test
    fun `걷힌 화면의 저장을 기다리는 새 화면은 그 저장 상태를 그리지 않고 닫으면 묻지 않고 저장이 끝난 뒤 나간다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore()
            server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("홍길동")) to 2
            val first = harness(server = server, resume = true)
            advanceUntilIdle()
            first.viewModel.onIntent(CreateKeywordIntent.ChangeCharacterName(KeywordTarget.Protagonist, "임꺽정"))
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            server.gate = gate
            first.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()

            first.abandon()
            val second = reenter(first)
            runCurrent()
            assertEquals(DraftSaveUiState(), second.saveState())

            second.viewModel.onIntent(CreateKeywordIntent.LeaveFunnel)
            runCurrent()
            assertNull(second.viewModel.uiState.value.exitWarning)
            assertTrue(second.effects.isEmpty())

            gate.complete(Unit)
            advanceUntilIdle()
            runCurrent()

            assertEquals(listOf(CreateKeywordEffect.ExitFunnel), second.effects)
            assertEquals("임꺽정", storedName(server))
            // 떠난 뒤에는 판정을 이어 가지 않아 서버 초안을 다시 읽지 않는다.
            assertEquals(1, server.openCount)
        }

    @Test
    fun `판정 중에 백그라운드 저장을 요청하고 닫아도 앞 화면의 저장이 끝나면 나간다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore()
            server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("홍길동")) to 2
            val first = harness(server = server, resume = true)
            advanceUntilIdle()
            first.viewModel.onIntent(CreateKeywordIntent.ChangeCharacterName(KeywordTarget.Protagonist, "임꺽정"))
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            server.gate = gate
            first.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()

            first.abandon()
            val second = reenter(first)
            runCurrent()
            second.viewModel.onIntent(CreateKeywordIntent.SaveDraftInBackground)
            second.viewModel.onIntent(CreateKeywordIntent.LeaveFunnel)
            runCurrent()
            gate.complete(Unit)
            advanceUntilIdle()
            runCurrent()

            assertEquals(listOf(CreateKeywordEffect.ExitFunnel), second.effects)
            assertEquals("임꺽정", storedName(server))
            assertEquals(1, server.saves.size)
        }

    @Test
    fun `걷힌 화면의 저장이 새 화면의 판정 중에 끝나도 그 안내는 새 화면에 뜨지 않는다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore()
            server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("홍길동")) to 2
            val first = harness(server = server, resume = true)
            advanceUntilIdle()
            first.viewModel.onIntent(CreateKeywordIntent.ChangeCharacterName(KeywordTarget.Protagonist, "임꺽정"))
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            server.gate = gate
            server.queuedResults += StoryDraftSave.LimitExceeded
            first.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()

            first.abandon()
            val second = reenter(first)
            runCurrent()
            gate.complete(Unit)
            advanceUntilIdle()
            runCurrent()

            assertTrue(second.messages.isEmpty())
            assertEquals("홍길동", second.viewModel.uiState.value.protagonist.name)
        }

    @Test
    fun `진입 판정에 실패한 화면을 닫으면 묻지 않고 나간다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore().apply { openResult = DomainResult.Failure(DomainError.Network) }
            val harness = harness(server = server, resume = true)
            advanceUntilIdle()
            assertTrue(harness.viewModel.uiState.value.entryFailed)

            harness.viewModel.onIntent(CreateKeywordIntent.LeaveFunnel)
            advanceUntilIdle()
            runCurrent()

            assertNull(harness.viewModel.uiState.value.exitWarning)
            assertEquals(listOf(CreateKeywordEffect.ExitFunnel), harness.effects)
        }

    @Test
    fun `생성은 진행 중인 키워드 저장이 끝난 뒤 그 저장이 정한 서버 버전으로 생성 요청을 기록한다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore()
            server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("홍길동")) to 2
            val pending = FakePendingStoryCreationStore()
            val harness = harness(server = server, pending = pending, resume = true)
            advanceUntilIdle()
            harness.viewModel.onIntent(CreateKeywordIntent.ToggleProvidedTag(KeywordTarget.Genre, tagId = 1L))
            harness.viewModel.onIntent(CreateKeywordIntent.AddCustomTag(KeywordTarget.Protagonist, "용감함"))
            advanceUntilIdle()
            val generation = CompletableDeferred<Unit>()
            harness.repository.generationGate = generation
            val gate = CompletableDeferred<Unit>()
            server.gate = gate
            harness.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()

            harness.viewModel.onIntent(CreateKeywordIntent.GenerateStorylines)
            runCurrent()
            gate.complete(Unit)
            advanceUntilIdle()

            val record = pending.current as PendingStoryCreation.GeneratingStorylines
            // 앞 버전을 실은 요청 기록으로 복구하면 다음 서버 저장이 자기 저장과 충돌한다.
            assertEquals(ServerDraftLink(3), record.serverDraft)
            assertEquals(3, server.stored.getValue(TEST_DRAFT_ID).second)
            generation.complete(Unit)
        }

    @Test
    fun `걷힌 화면에서 끝난 저장의 안내는 다음 퍼널 화면에 뜨지 않는다`() =
        runTest(dispatcher) {
            val first = harness()
            advanceUntilIdle()
            first.viewModel.onIntent(CreateKeywordIntent.ToggleProvidedTag(KeywordTarget.Genre, tagId = 1L))
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            first.server.gate = gate
            first.server.queuedResults += StoryDraftSave.LimitExceeded
            first.viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()

            first.abandon()
            gate.complete(Unit)
            advanceUntilIdle()
            val next = reenter(first, draftId = "draft-next", resume = false)
            advanceUntilIdle()

            assertTrue(next.messages.isEmpty())
        }

    @Test
    fun `거절로 돌아온 키워드 화면은 앞선 키워드 화면을 버려진 진입으로 보지 않는다`() =
        runTest(dispatcher) {
            val first = harness()
            advanceUntilIdle()
            first.repository.queuedGenerationResults +=
                DomainResult.Failure(DomainError.Server(status = 422, code = "CONTENT_REJECTED", requestId = null))
            first.store.generate(sampleGenerationInput())
            advanceUntilIdle()

            first.abandon()
            val second = reenter(first, resume = false)
            advanceUntilIdle()

            assertTrue(second.viewModel.uiState.value.contentRejected)
            assertEquals(setOf(1L), second.viewModel.uiState.value.selectedGenreTagIds)
            assertTrue(second.saveState().hasUnsavedChanges)

            second.viewModel.onIntent(CreateKeywordIntent.LeaveFunnel)
            advanceUntilIdle()
            assertEquals(FunnelExitWarning.UNSAVED_INPUT, second.viewModel.uiState.value.exitWarning)
        }

    @Test
    fun `다시 시도를 연달아 눌러도 진입 판정은 한 번만 다시 한다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore().apply { openResult = DomainResult.Failure(DomainError.Network) }
            val harness = harness(server = server, resume = true)
            advanceUntilIdle()
            server.openResult = null
            server.stored[TEST_DRAFT_ID] = PendingStoryCreation.KeywordDraft(keyword("홍길동")) to 2

            harness.viewModel.onIntent(CreateKeywordIntent.RetryEntry)
            harness.viewModel.onIntent(CreateKeywordIntent.RetryEntry)
            advanceUntilIdle()

            assertEquals(2, server.openCount)
            assertEquals("홍길동", harness.viewModel.uiState.value.protagonist.name)
            assertFalse(harness.saveState().hasUnsavedChanges)
        }

    @Test
    fun `스토리라인 단계가 판정을 마친 세션으로 키워드 단계를 다시 열면 다시 읽지 않는다`() =
        runTest(dispatcher) {
            val server = FakeSimpleDraftStore().apply { openResult = DomainResult.Success(SimpleDraftOpen.NotFound()) }
            val repository = FakeStoryCreationRepository()
            val store =
                StorylineGenerationStore(
                    repository,
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    server,
                ).bind(TEST_DRAFT_ID)
            assertEquals(FunnelEntryOutcome.NOT_FOUND, store.ensureRestored(resume = true))

            val keyword = enter(store, repository, server, TEST_DRAFT_ID, resume = false)
            advanceUntilIdle()

            assertEquals(1, server.openCount)
            assertTrue(keyword.effects.isEmpty())
            assertFalse(keyword.viewModel.uiState.value.isRestoring)
        }

    @Test
    fun `로그아웃으로 걷힌 화면의 입력은 다시 들어온 다른 회원과 같은 회원 누구에게도 보이지 않는다`() =
        runTest(dispatcher) {
            val profile = FakeUserProfileRepository(sampleProfile("user-a"))
            val dao = FakePendingStoryCreationDao()
            val pending = PendingStoryCreationRoomStore(dao, profile, StandardTestDispatcher(testScheduler))
            pending.write(TEST_DRAFT_ID, PendingStoryCreation.KeywordDraft(keyword("홍길동")), "user-a")
            val first = harness(pending = pending, resume = true)
            advanceUntilIdle()
            first.viewModel.onIntent(CreateKeywordIntent.ChangeCharacterName(KeywordTarget.Protagonist, "임꺽정"))
            advanceUntilIdle()

            first.abandon()
            profile.profile.value = null
            profile.profile.value = sampleProfile("user-b")
            val other = reenter(first)
            advanceUntilIdle()
            other.viewModel.onIntent(CreateKeywordIntent.SaveDraftInBackground)
            advanceUntilIdle()

            assertEquals("", other.viewModel.uiState.value.protagonist.name)
            assertEquals(listOf("user-a"), dao.rows.map { it.ownerId })

            other.abandon()
            profile.profile.value = sampleProfile("user-a")
            val same = reenter(other)
            advanceUntilIdle()

            assertEquals("홍길동", same.viewModel.uiState.value.protagonist.name)
            assertFalse(same.saveState().hasUnsavedChanges)
        }

    @Test
    fun `걷힌 화면의 입력은 다른 초안으로 새로 연 화면에 남지 않는다`() =
        runTest(dispatcher) {
            val first = harness()
            advanceUntilIdle()
            first.viewModel.onIntent(CreateKeywordIntent.ChangeCharacterName(KeywordTarget.Protagonist, "홍길동"))
            advanceUntilIdle()

            first.abandon()
            val next = reenter(first, draftId = "draft-next", resume = false)
            advanceUntilIdle()

            assertEquals("", next.viewModel.uiState.value.protagonist.name)
            assertFalse(next.saveState().hasUnsavedChanges)
            assertFalse(next.saveState().canSave)
        }
}

private class Harness(
    val viewModel: CreateKeywordViewModel,
    val store: StorylineGenerationStore,
    val repository: FakeStoryCreationRepository,
    val server: FakeSimpleDraftStore,
    val tracked: List<AnalyticsEvent>,
    val effects: List<CreateKeywordEffect>,
    val messages: List<DraftSaveMessage>,
    private val screen: Job,
) {
    fun saveState(): DraftSaveUiState = viewModel.draftSave.value

    fun conflictVersion(): Int? = saveState().conflictVersion

    fun draftSavedEvents(): List<AnalyticsEvent> = tracked.filterIsInstance<AnalyticsEvent.DraftSaved>()

    /** 알림이나 링크로 퍼널이 걷힌 것처럼 이탈 처리 없이 화면과 ViewModel 을 없앤다. */
    fun abandon() {
        screen.cancel()
        viewModel.viewModelScope.cancel()
    }
}

private fun TestScope.harness(
    server: FakeSimpleDraftStore = FakeSimpleDraftStore(),
    pending: PendingStoryCreationStore = FakePendingStoryCreationStore(),
    resume: Boolean = false,
): Harness {
    val repository =
        FakeStoryCreationRepository(
            tagsResult =
                DomainResult.Success(listOf(StoryTag(id = 1, name = "로맨스", category = StoryTagCategory.GENRE))),
        )
    val store = StorylineGenerationStore(repository, pending, FakeStoryCompletionSubmitter(), this, server)
    return enter(store, repository, server, TEST_DRAFT_ID, resume)
}

/** 같은 퍼널 스토어에 키워드 화면을 새로 연다. 제작 탭 카드로 다시 들어온 경우다. */
private fun TestScope.reenter(
    previous: Harness,
    draftId: String = TEST_DRAFT_ID,
    resume: Boolean = true,
): Harness = enter(previous.store, previous.repository, previous.server, draftId, resume)

private fun TestScope.enter(
    store: StorylineGenerationStore,
    repository: FakeStoryCreationRepository,
    server: FakeSimpleDraftStore,
    draftId: String,
    resume: Boolean,
): Harness {
    val tracked = mutableListOf<AnalyticsEvent>()
    val viewModel =
        CreateKeywordViewModel(
            draftId = draftId,
            storyCreationRepository = repository,
            storylineGenerationStore = store,
            analytics =
                object : Analytics {
                    override fun track(event: AnalyticsEvent) {
                        tracked += event
                    }
                },
            tutorialProgress = FakeCreateTutorialProgress(),
            resume = resume,
        )
    val effects = mutableListOf<CreateKeywordEffect>()
    val messages = mutableListOf<DraftSaveMessage>()
    // 화면이 보이는 동안만 받는다. 걷힌 화면은 안내를 받지 않는다.
    val screen = Job(backgroundScope.coroutineContext[Job])
    backgroundScope.launch(screen) { viewModel.uiEffect.collect(effects::add) }
    backgroundScope.launch(screen) { viewModel.draftMessages.collect(messages::add) }
    return Harness(viewModel, store, repository, server, tracked, effects, messages, screen)
}

private fun storedName(server: FakeSimpleDraftStore): String {
    val record = server.stored.getValue(TEST_DRAFT_ID).first as PendingStoryCreation.KeywordDraft
    return record.snapshot.protagonist.name
}

private fun keyword(name: String): KeywordDraftSnapshot =
    KeywordDraftSnapshot(
        selectedGenreTagIds = emptyList(),
        customGenreTags = emptyList(),
        protagonist = KeywordCharacterSnapshot(name, null, emptyList(), emptyList()),
        supportingCharacters = emptyList(),
    )
