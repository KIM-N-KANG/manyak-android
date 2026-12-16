package app.manyak.create.presentation.state

import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.story.StoryVisibility
import app.manyak.create.entity.CreationProgress
import app.manyak.create.entity.CreationRequestSnapshot
import app.manyak.create.entity.PendingStoryCreation
import app.manyak.create.entity.PendingStoryCreation.GeneratingStorylines
import app.manyak.create.entity.StoryCharacterInput
import app.manyak.create.entity.StoryCompletionCommand
import app.manyak.create.entity.StorylineGenerationCommand
import app.manyak.create.testing.FAKE_OWNER_ID
import app.manyak.create.testing.FakePendingStoryCreationStore
import app.manyak.create.testing.FakeSimpleDraftStore
import app.manyak.create.testing.FakeStoryCompletionSubmitter
import app.manyak.create.testing.FakeStoryCreationRepository
import app.manyak.create.testing.TEST_DRAFT_ID
import app.manyak.create.testing.sampleGenerationInput
import app.manyak.create.testing.sampleStorylineGeneration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StorylineGenerationStoreTest {
    @Test
    fun `생성 성공은 결과를 발행하고 최초 생성 필드를 명시한다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val store =
                StorylineGenerationStore(
                    repository,
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.generate(sampleGenerationInput())

            advanceUntilIdle()

            val command = repository.generationCommands.single()
            assertNull(command.parentCreationId)
            assertFalse(command.isRegenerated)
            assertEquals(
                sampleStorylineGeneration(),
                (store.state.value as StorylineGenerationState.Generated).result,
            )
        }

    @Test
    fun `성공 결과의 재생성은 새 요청 ID 에 직전 요청 ID 를 부모로 싣는다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val store =
                StorylineGenerationStore(
                    repository,
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.generate(sampleGenerationInput())

            advanceUntilIdle()
            store.regenerate()
            advanceUntilIdle()

            val (first, second) = repository.generationCommands
            assertNotEquals(first.requestId, second.requestId)
            assertEquals(first.requestId, second.parentCreationId)
            assertTrue(second.isRegenerated)
            assertEquals(first.genreTagIds, second.genreTagIds)
        }

    @Test
    fun `재생성 결과는 이전 스토리라인의 편집을 비우되 고른 화풍과 공개 범위는 남긴다`() =
        runTest {
            val store =
                StorylineGenerationStore(
                    FakeStoryCreationRepository(),
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            store.generate(sampleGenerationInput())
            advanceUntilIdle()
            store.markStorylineSelected(0)
            store.updateAdditionalInfoProgress(listOf("배경은 서울"), listOf("폐허 묘사"), "ANIME", StoryVisibility.PRIVATE)

            store.regenerate()
            advanceUntilIdle()

            assertEquals(CreationProgress(artStyle = "ANIME", visibility = StoryVisibility.PRIVATE), store.progress)
        }

    @Test
    fun `실패 후 다시 만들기는 같은 요청 ID 로 재시도한다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            repository.queuedGenerationResults += DomainResult.Failure(DomainError.Network)
            val store =
                StorylineGenerationStore(
                    repository,
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.generate(sampleGenerationInput())

            advanceUntilIdle()
            assertEquals(StorylineGenerationState.Failed(previousResult = null), store.state.value)

            store.regenerate()

            advanceUntilIdle()

            val (first, second) = repository.generationCommands
            assertEquals(first.requestId, second.requestId)
            assertFalse(second.isRegenerated)
            assertTrue(store.state.value is StorylineGenerationState.Generated)
        }

    @Test
    fun `재생성 실패는 직전 성공 결과를 유지한다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val store =
                StorylineGenerationStore(
                    repository,
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.generate(sampleGenerationInput())

            advanceUntilIdle()
            repository.queuedGenerationResults += DomainResult.Failure(DomainError.Network)
            store.regenerate()
            advanceUntilIdle()

            assertEquals(
                StorylineGenerationState.Failed(previousResult = sampleStorylineGeneration()),
                store.state.value,
            )
        }

    @Test
    fun `결과 직후의 재생성 연타는 버리고 잠깐 뒤의 요청만 보낸다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val store =
                StorylineGenerationStore(
                    repository,
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.generate(sampleGenerationInput())
            runCurrent()
            assertTrue(store.state.value is StorylineGenerationState.Generated)

            store.regenerate()
            runCurrent()
            assertEquals(1, repository.generationCommands.size)

            advanceTimeBy(COOLDOWN_PASSED_MILLIS)
            runCurrent()
            store.regenerate()
            advanceUntilIdle()
            assertEquals(2, repository.generationCommands.size)
        }

    @Test
    fun `직전 명령이 없으면 재생성 요청을 보내지 않는다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val store =
                StorylineGenerationStore(
                    repository,
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.regenerate()

            advanceUntilIdle()

            assertTrue(repository.generationCommands.isEmpty())
            assertEquals(StorylineGenerationState.Idle, store.state.value)
        }

    @Test
    fun `새 생성은 이전 퍼널의 결과를 버린다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val store =
                StorylineGenerationStore(
                    repository,
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.generate(sampleGenerationInput())

            advanceUntilIdle()
            repository.queuedGenerationResults += DomainResult.Failure(DomainError.Network)
            store.generate(sampleGenerationInput())
            advanceUntilIdle()

            assertEquals(StorylineGenerationState.Failed(previousResult = null), store.state.value)
        }

    @Test
    fun `생성 요청은 시작 전에 영속되고 성공 결과는 즉시 임시 저장된다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val pendingStore = FakePendingStoryCreationStore()
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.generate(sampleGenerationInput())

            advanceUntilIdle()

            val written = pendingStore.writes.first() as PendingStoryCreation.GeneratingStorylines
            assertEquals(repository.generationCommands.single().requestId, written.command.requestId)
            val draft = pendingStore.current as PendingStoryCreation.Draft
            assertEquals(sampleStorylineGeneration(), draft.generation)
            assertFalse(store.draftSave.value.hasUnsavedChanges)
        }

    @Test
    fun `네트워크 오류는 레코드를 보존하고 HTTP 오류는 즉시 지운다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val pendingStore = FakePendingStoryCreationStore()
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            repository.queuedGenerationResults += DomainResult.Failure(DomainError.Network)
            store.generate(sampleGenerationInput())
            advanceUntilIdle()
            assertTrue(pendingStore.current is PendingStoryCreation.GeneratingStorylines)

            repository.queuedGenerationResults +=
                DomainResult.Failure(DomainError.Server(status = 502, code = null, requestId = null))
            store.regenerate()
            advanceUntilIdle()
            assertNull(pendingStore.current)
        }

    @Test
    fun `첫 생성이 수위로 거절되면 레코드를 지우고 입력을 키워드 단계로 한 번 돌려준다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val pendingStore = FakePendingStoryCreationStore()
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            repository.queuedGenerationResults += DomainResult.Failure(contentRejected())
            store.generate(sampleGenerationInput())
            advanceUntilIdle()

            assertEquals(StorylineGenerationState.Rejected, store.state.value)
            assertNull(pendingStore.current)
            val rejected = store.takeRejectedKeyword()
            assertEquals(listOf(1L), rejected?.selectedGenreTagIds)
            assertEquals(listOf(2L), rejected?.protagonist?.selectedTagIds)
            assertEquals(StorylineGenerationState.Idle, store.state.value)
            assertNull(store.takeRejectedKeyword())

            // 고친 입력은 새 요청 ID 로 보낸다.
            store.generate(sampleGenerationInput())
            advanceUntilIdle()
            val (first, second) = repository.generationCommands
            assertNotEquals(first.requestId, second.requestId)
        }

    @Test
    fun `다시 만들기가 수위로 거절되면 직전 결과는 기기 안에 남기고 키워드 단계로 돌려보낸다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val pendingStore = FakePendingStoryCreationStore()
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.generate(sampleGenerationInput())
            advanceUntilIdle()
            advanceTimeBy(COOLDOWN_PASSED_MILLIS)
            repository.queuedGenerationResults += DomainResult.Failure(contentRejected())
            store.regenerate()
            advanceUntilIdle()

            assertEquals(StorylineGenerationState.Rejected, store.state.value)
            assertEquals(sampleStorylineGeneration(), (pendingStore.current as PendingStoryCreation.Draft).generation)
            assertTrue(store.takeRejectedKeyword() != null)
            // 메모리의 결과는 비워 이어지는 키워드 단계가 스토리라인 단계로 되돌아가지 않는다.
            assertNull(store.state.value.resultOrNull())
            assertTrue(store.hasSavedDraft())
        }

    @Test
    fun `재시도 409 는 실패가 아니라 복구 폴링으로 결과를 되찾는다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val pendingStore = FakePendingStoryCreationStore()
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            repository.queuedGenerationResults += DomainResult.Failure(DomainError.Network)
            store.generate(sampleGenerationInput())
            advanceUntilIdle()
            repository.queuedGenerationResults +=
                DomainResult.Failure(DomainError.Server(status = 409, code = null, requestId = null))

            store.regenerate()

            advanceUntilIdle()
            assertEquals(StorylineGenerationState.Generating, store.state.value)

            repository.queuedCreationRequestResults += DomainResult.Success(CreationRequestSnapshot.Pending)
            repository.queuedCreationRequestResults +=
                DomainResult.Success(CreationRequestSnapshot.StorylinesReady(sampleStorylineGeneration()))
            val recovery = launch { store.runStorylineRecovery() }
            advanceUntilIdle()

            assertEquals(
                sampleStorylineGeneration(),
                (store.state.value as StorylineGenerationState.Generated).result,
            )
            val retriedRequestId = repository.generationCommands.first().requestId
            assertEquals(listOf(retriedRequestId, retriedRequestId), repository.creationRequestIds)
            assertTrue(pendingStore.current is PendingStoryCreation.Draft)
            recovery.cancel()
        }

    @Test
    fun `진행 레코드 복원은 생성 중 상태로 폴링에 합류하고 실패 조회는 실패 화면으로 합류한다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val command = sampleGenerationCommand()
            val pendingStore =
                FakePendingStoryCreationStore(initial = PendingStoryCreation.GeneratingStorylines(command))
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.ensureRestored()
            assertEquals(StorylineGenerationState.Generating, store.state.value)

            repository.queuedCreationRequestResults += DomainResult.Success(CreationRequestSnapshot.Failed)
            val recovery = launch { store.runStorylineRecovery() }
            advanceUntilIdle()

            assertEquals(StorylineGenerationState.Failed(previousResult = null), store.state.value)
            assertNull(pendingStore.current)
            recovery.cancel()
        }

    @Test
    fun `임시 저장본 복원은 결과·진행 스냅숏을 되살리고 레코드를 유지한다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val progress =
                CreationProgress(
                    selectedStorylineIndex = 1,
                    activeStorylineIndex = 1,
                    additionalInfoInputs = listOf("배경은 서울"),
                    selectedRecommendations = listOf("폐허를 자세히 그려줘"),
                )
            val pendingStore =
                FakePendingStoryCreationStore(
                    initial =
                        PendingStoryCreation.Draft(
                            generationCommand = sampleGenerationCommand(),
                            generation = sampleStorylineGeneration(),
                            progress = progress,
                        ),
                )
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.ensureRestored()

            assertEquals(
                sampleStorylineGeneration(),
                (store.state.value as StorylineGenerationState.Generated).result,
            )
            assertEquals(progress, store.progress)
            assertTrue(pendingStore.current is PendingStoryCreation.Draft)

            // 복원된 명령으로 "다시 만들기" 체인이 이어진다.
            store.regenerate()
            advanceUntilIdle()
            assertEquals(sampleGenerationCommand().requestId, repository.generationCommands.single().parentCreationId)
        }

    @Test
    fun `스토리라인 진행 변경은 모아 두었다가 임시 저장에서 한 번에 나간다`() =
        runTest {
            val pendingStore = FakePendingStoryCreationStore()
            val store =
                StorylineGenerationStore(
                    FakeStoryCreationRepository(),
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            store.generate(sampleGenerationInput())
            advanceUntilIdle()

            store.updateActiveStoryline(2)
            store.markStorylineSelected(2)
            advanceUntilIdle()

            assertTrue(store.draftSave.value.hasUnsavedChanges)
            assertEquals(0, (pendingStore.current as PendingStoryCreation.Draft).progress.activeStorylineIndex)

            store.saveDraft()
            advanceUntilIdle()

            val progress = (pendingStore.current as PendingStoryCreation.Draft).progress
            assertEquals(2, progress.activeStorylineIndex)
            assertEquals(2, progress.selectedStorylineIndex)
            assertFalse(store.draftSave.value.hasUnsavedChanges)
        }

    @Test
    fun `임시 저장을 연달아 눌러도 바뀐 것이 없으면 한 번만 쓴다`() =
        runTest {
            val pendingStore = FakePendingStoryCreationStore()
            val store =
                StorylineGenerationStore(
                    FakeStoryCreationRepository(),
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            store.generate(sampleGenerationInput())
            advanceUntilIdle()
            val writesAfterGeneration = pendingStore.writes.size

            repeat(5) { store.saveDraft() }
            advanceTimeBy(DRAFT_SAVE_LOCK_MS - 1)
            runCurrent()

            assertEquals(writesAfterGeneration, pendingStore.writes.size)
            assertEquals(DraftSaveStatus.SAVED, store.draftSave.value.status)
            // 생성 성공이 이미 저장해 둬 누를 것이 없다.
            assertFalse(store.draftSave.value.canSave)

            // 내용이 바뀌면 다시 쓴다.
            store.markStorylineSelected(1)
            assertTrue(store.draftSave.value.canSave)
            store.saveDraft()
            advanceUntilIdle()

            assertEquals(writesAfterGeneration + 1, pendingStore.writes.size)
        }

    @Test
    fun `저장 뒤 버튼 잠금은 잠금 시간이 지나면 풀린다`() =
        runTest {
            val store =
                StorylineGenerationStore(
                    FakeStoryCreationRepository(),
                    FakePendingStoryCreationStore(),
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            store.generate(sampleGenerationInput())
            advanceTimeBy(DRAFT_SAVE_LOCK_MS - 1)
            runCurrent()

            assertEquals(DraftSaveStatus.SAVED, store.draftSave.value.status)

            advanceTimeBy(1)
            runCurrent()

            assertEquals(DraftSaveStatus.IDLE, store.draftSave.value.status)
        }

    @Test
    fun `생성 중에는 진행 레코드를 덮지 않도록 임시 저장을 잠근다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            repository.holdGeneration = true
            val pendingStore = FakePendingStoryCreationStore()
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.generate(sampleGenerationInput())
            advanceUntilIdle()

            assertFalse(store.draftSave.value.canSave)
            store.saveDraft()
            advanceUntilIdle()

            assertTrue(pendingStore.current is PendingStoryCreation.GeneratingStorylines)
            // 응답을 기다리는 요청을 끊어 테스트 스코프가 끝나게 한다.
            store.leaveFunnel()
        }

    @Test
    fun `임시 저장 쓰기가 실패하면 저장 완료로 표시하지 않는다`() =
        runTest {
            val pendingStore = FakePendingStoryCreationStore(writeSucceeds = false)
            val store =
                StorylineGenerationStore(
                    FakeStoryCreationRepository(),
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            store.generate(sampleGenerationInput())
            advanceUntilIdle()

            assertTrue(store.state.value is StorylineGenerationState.Generated)
            assertEquals(DraftSaveStatus.IDLE, store.draftSave.value.status)
            assertNull(pendingStore.current)
        }

    @Test
    fun `완성 제출은 초안을 요청으로 옮기고 스토어를 비운다`() =
        runTest {
            val pendingStore = FakePendingStoryCreationStore()
            val submitter = FakeStoryCompletionSubmitter()
            val store =
                StorylineGenerationStore(
                    FakeStoryCreationRepository(),
                    pendingStore,
                    submitter,
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            store.generate(sampleGenerationInput())
            advanceUntilIdle()
            store.updateAdditionalInfoProgress(listOf("배경은 서울"), emptyList(), null, StoryVisibility.PRIVATE)

            val generation = sampleStorylineGeneration()
            val command =
                StoryCompletionCommand(
                    requestId = "completion-request",
                    simpleCreationId = generation.simpleCreationId,
                    storylineId = generation.storylines.first().id,
                    additionalInfos = listOf("배경은 서울"),
                )
            assertTrue(store.submitCompletion(command))
            advanceUntilIdle()

            val request = submitter.submitted.single()
            assertEquals(TEST_DRAFT_ID, submitter.submittedDraftIds.single())
            // 완성 요청은 세션 초안 ID 를 싣는다.
            assertEquals(command.copy(draftId = TEST_DRAFT_ID), request.command)
            assertEquals(generation, request.generation)
            assertEquals(listOf("배경은 서울"), request.progress.additionalInfoInputs)
            // 제출 뒤 스토어는 다음 편집을 위해 비고, 임시 저장도 잠긴다.
            assertEquals(StorylineGenerationState.Idle, store.state.value)
            assertFalse(store.draftSave.value.canSave)
        }

    @Test
    fun `완성 영속 실패는 아무것도 보내지 않고 편집 상태를 유지한다`() =
        runTest {
            val pendingStore = FakePendingStoryCreationStore()
            val submitter = FakeStoryCompletionSubmitter(submitSucceeds = false)
            val store =
                StorylineGenerationStore(
                    FakeStoryCreationRepository(),
                    pendingStore,
                    submitter,
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            store.generate(sampleGenerationInput())
            advanceUntilIdle()
            store.updateAdditionalInfoProgress(listOf("배경은 서울"), emptyList(), null, StoryVisibility.PRIVATE)

            val generation = sampleStorylineGeneration()
            val command =
                StoryCompletionCommand(
                    requestId = "completion-request",
                    simpleCreationId = generation.simpleCreationId,
                    storylineId = generation.storylines.first().id,
                    additionalInfos = listOf("배경은 서울"),
                )
            assertFalse(store.submitCompletion(command))

            assertTrue(submitter.submitted.isEmpty())
            assertTrue(store.state.value is StorylineGenerationState.Generated)
            assertEquals(listOf("배경은 서울"), store.progress.additionalInfoInputs)
            assertTrue(store.draftSave.value.canSave)
            // 다음 시도는 같은 명령의 requestId 를 승계할 수 있다.
            assertEquals(command.copy(draftId = TEST_DRAFT_ID), store.lastCompletionCommand)
            assertTrue(pendingStore.current is PendingStoryCreation.Draft)
        }

    @Test
    fun `다른 초안을 맡으면 앞 초안을 덮지 않고 복원도 자기 초안만 한다`() =
        runTest {
            val pendingStore = FakePendingStoryCreationStore()
            val store =
                StorylineGenerationStore(
                    FakeStoryCreationRepository(),
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind("draft-a")
            store.generate(sampleGenerationInput())
            advanceUntilIdle()

            // 이탈 없이 다른 초안 카드로 들어와도 앞 초안의 결과가 새 초안에 섞이지 않는다.
            store.bind("draft-b")
            assertEquals(StorylineGenerationState.Idle, store.state.value)
            pendingStore.write("draft-b", GeneratingStorylines(sampleGenerationCommand()), FAKE_OWNER_ID)
            store.ensureRestored()

            assertEquals(StorylineGenerationState.Generating, store.state.value)
            assertTrue(pendingStore.record("draft-a") is PendingStoryCreation.Draft)
            assertEquals(2, pendingStore.all.size)
        }

    @Test
    fun `이탈은 저장하지 않은 변경을 버리고 진행 중 레코드는 유지하며 스토어를 초기화한다`() =
        runTest {
            val repository = FakeStoryCreationRepository()
            val pendingStore = FakePendingStoryCreationStore()
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)

            // 저장하지 않은 탭 변경은 마지막 저장 스냅숏을 덮지 않는다.
            store.generate(sampleGenerationInput())
            advanceUntilIdle()
            store.updateActiveStoryline(2)
            store.leaveFunnel()
            val draft = pendingStore.current as PendingStoryCreation.Draft
            assertEquals(sampleStorylineGeneration(), draft.generation)
            assertEquals(0, draft.progress.activeStorylineIndex)
            assertEquals(StorylineGenerationState.Idle, store.state.value)

            // 진행 중 레코드가 있는 이탈 — 그대로 유지한다.
            store.ensureRestored()
            repository.queuedGenerationResults += DomainResult.Failure(DomainError.Network)
            store.generate(sampleGenerationInput())
            advanceUntilIdle()
            store.leaveFunnel()
            assertTrue(pendingStore.current is PendingStoryCreation.GeneratingStorylines)

            // 남은 것이 없는 이탈 — 조용히 나간다.
            pendingStore.clear(TEST_DRAFT_ID)
            store.leaveFunnel()
            assertNull(pendingStore.current)
        }
}

private fun sampleGenerationCommand(): StorylineGenerationCommand =
    StorylineGenerationCommand(
        requestId = "restored-request",
        genreTagIds = listOf(1),
        customGenreTags = emptyList(),
        protagonist =
            StoryCharacterInput(name = null, gender = null, featureTagIds = listOf(2), customTags = emptyList()),
        supportingCharacters = emptyList(),
        parentCreationId = null,
        isRegenerated = false,
    )

private fun contentRejected(): DomainError =
    DomainError.Server(status = 422, code = "CONTENT_REJECTED", requestId = null)

private const val COOLDOWN_PASSED_MILLIS = 600L
