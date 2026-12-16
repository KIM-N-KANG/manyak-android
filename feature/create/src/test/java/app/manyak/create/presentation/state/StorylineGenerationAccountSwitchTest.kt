package app.manyak.create.presentation.state

import app.manyak.common.domain.error.DomainResult
import app.manyak.create.data.database.FakePendingStoryCreationDao
import app.manyak.create.data.database.PendingStoryCreationRoomStore
import app.manyak.create.entity.CreationRequestSnapshot
import app.manyak.create.entity.KeywordCharacterSnapshot
import app.manyak.create.entity.KeywordDraftSnapshot
import app.manyak.create.entity.PendingStoryCreation
import app.manyak.create.testing.FakeSimpleDraftStore
import app.manyak.create.testing.FakeStoryCompletionSubmitter
import app.manyak.create.testing.FakeStoryCreationRepository
import app.manyak.create.testing.FakeUserProfileRepository
import app.manyak.create.testing.TEST_DRAFT_ID
import app.manyak.create.testing.sampleGenerationInput
import app.manyak.create.testing.sampleProfile
import app.manyak.create.testing.sampleStorylineGeneration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 생성을 기다리는 사이 로그인한 회원이 바뀌는 경우. 실제 Room 저장소 구현으로 소유자 격리를 확인한다. */
@OptIn(ExperimentalCoroutinesApi::class)
class StorylineGenerationAccountSwitchTest {
    @Test
    fun `생성 중 회원이 바뀐 뒤 도착한 결과는 새 회원의 초안이 되지 않고 시작한 회원의 생성 중 기록이 남는다`() =
        runTest {
            val repository = FakeStoryCreationRepository().apply { generationGate = CompletableDeferred() }
            val profile = FakeUserProfileRepository(sampleProfile("user-a"))
            val dao = FakePendingStoryCreationDao()
            val pendingStore = PendingStoryCreationRoomStore(dao, profile, StandardTestDispatcher(testScheduler))
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            store.generate(sampleGenerationInput())
            runCurrent()

            profile.profile.value = null
            profile.profile.value = sampleProfile("user-b")
            repository.generationGate?.complete(Unit)
            advanceUntilIdle()

            assertTrue(pendingStore.drafts.first().isEmpty())
            assertEquals("user-a", dao.rows.single().ownerId)

            // 시작한 회원이 다시 로그인해 카드로 열면 남은 생성 중 기록으로 결과를 되찾는다.
            profile.profile.value = sampleProfile("user-a")
            val record = pendingStore.read(TEST_DRAFT_ID) as PendingStoryCreation.GeneratingStorylines
            assertEquals(repository.generationCommands.single(), record.command)
            val reopened =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            reopened.ensureRestored(resume = true)
            repository.queuedCreationRequestResults +=
                DomainResult.Success(CreationRequestSnapshot.StorylinesReady(sampleStorylineGeneration()))
            val recovery = launch { reopened.runStorylineRecovery() }
            advanceUntilIdle()

            assertEquals(StorylineGenerationState.Generated(sampleStorylineGeneration()), reopened.state.value)
            assertTrue(pendingStore.read(TEST_DRAFT_ID) is PendingStoryCreation.Draft)
            assertEquals("user-a", dao.rows.single().ownerId)
            recovery.cancel()
        }

    @Test
    fun `퍼널을 걷지 않은 채 시작한 회원이 돌아오면 같은 스토어의 결과를 그 회원의 초안으로 저장한다`() =
        runTest {
            val repository = FakeStoryCreationRepository().apply { generationGate = CompletableDeferred() }
            val profile = FakeUserProfileRepository(sampleProfile("user-a"))
            val dao = FakePendingStoryCreationDao()
            val pendingStore = PendingStoryCreationRoomStore(dao, profile, StandardTestDispatcher(testScheduler))
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            store.generate(sampleGenerationInput())
            runCurrent()
            profile.profile.value = sampleProfile("user-b")
            repository.generationGate?.complete(Unit)
            advanceUntilIdle()

            profile.profile.value = sampleProfile("user-a")
            store.bind(TEST_DRAFT_ID).ensureRestored(resume = true)

            assertTrue(store.saveDraftAndAwait())
            assertTrue(pendingStore.read(TEST_DRAFT_ID) is PendingStoryCreation.Draft)
            assertEquals("user-a", dao.rows.single().ownerId)
        }

    @Test
    fun `첫 생성 중 기록 저장이 실패한 뒤 회원이 바뀌고 이탈하면 새 회원의 기록을 만들지 않는다`() =
        runTest {
            val repository = FakeStoryCreationRepository().apply { generationGate = CompletableDeferred() }
            val profile = FakeUserProfileRepository(sampleProfile("user-a"))
            val dao = FakePendingStoryCreationDao().apply { failUpsert = true }
            val pendingStore = PendingStoryCreationRoomStore(dao, profile, StandardTestDispatcher(testScheduler))
            val store =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            store.generate(sampleGenerationInput())
            runCurrent()
            dao.failUpsert = false

            profile.profile.value = sampleProfile("user-b")
            store.leaveFunnel()
            advanceUntilIdle()

            assertTrue(dao.rows.isEmpty())
        }

    @Test
    fun `복구 폴링 중인 생성에서 회원이 바뀐 뒤 이탈하면 새 회원의 기록을 만들지 않는다`() =
        runTest {
            val repository = FakeStoryCreationRepository().apply { generationGate = CompletableDeferred() }
            val profile = FakeUserProfileRepository(sampleProfile("user-a"))
            val dao = FakePendingStoryCreationDao()
            val pendingStore = PendingStoryCreationRoomStore(dao, profile, StandardTestDispatcher(testScheduler))
            val started =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            started.generate(sampleGenerationInput())
            runCurrent()
            started.leaveFunnel()
            advanceUntilIdle()
            val reopened =
                StorylineGenerationStore(
                    repository,
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            reopened.ensureRestored(resume = true)
            assertEquals(StorylineGenerationState.Generating, reopened.state.value)

            // 로그아웃 정리로 시작한 회원의 행이 지워진 뒤 다른 회원이 로그인한 경우다.
            dao.rows.clear()
            profile.profile.value = sampleProfile("user-b")
            reopened.leaveFunnel()
            advanceUntilIdle()

            assertTrue(dao.rows.isEmpty())
        }

    @Test
    fun `키워드 저장을 요청한 뒤 회원이 바뀌면 기기 안 키워드 초안을 쓰지 않는다`() =
        runTest {
            val profile = FakeUserProfileRepository(sampleProfile("user-a"))
            val dao = FakePendingStoryCreationDao()
            val pendingStore = PendingStoryCreationRoomStore(dao, profile, StandardTestDispatcher(testScheduler))
            val before = keyword("홍길동")
            pendingStore.write(TEST_DRAFT_ID, PendingStoryCreation.KeywordDraft(before), "user-a")
            val store =
                StorylineGenerationStore(
                    FakeStoryCreationRepository(),
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    FakeSimpleDraftStore(),
                ).bind(TEST_DRAFT_ID)
            store.ensureRestored(resume = true)
            store.startKeywordDraft(baseline = before, stored = store.takeRestoredKeyword())
            // 입력을 모두 지워 저장하면 행은 지워지고 세션은 기기 안 세션으로 남는다.
            store.updateKeyword(keyword(""))
            store.saveDraft()
            advanceUntilIdle()
            assertTrue(dao.rows.isEmpty())

            store.updateKeyword(keyword("임꺽정"))
            store.saveDraft()
            profile.profile.value = sampleProfile("user-b")
            advanceUntilIdle()

            assertTrue(dao.rows.isEmpty())
        }

    @Test
    fun `스토리라인 서버 저장을 기다리는 사이 회원이 바뀌면 이어 둔 저장은 보내지 않는다`() =
        runTest {
            val profile = FakeUserProfileRepository(sampleProfile("user-a"))
            val dao = FakePendingStoryCreationDao()
            val pendingStore = PendingStoryCreationRoomStore(dao, profile, StandardTestDispatcher(testScheduler))
            val server = FakeSimpleDraftStore()
            val store =
                StorylineGenerationStore(
                    FakeStoryCreationRepository(),
                    pendingStore,
                    FakeStoryCompletionSubmitter(),
                    this,
                    server,
                ).bind(TEST_DRAFT_ID)
            store.ensureRestored()
            store.generate(sampleGenerationInput())
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            server.gate = gate
            store.markStorylineSelected(0)
            store.saveDraft()
            runCurrent()
            store.markStorylineSelected(1)
            store.saveDraft()

            profile.profile.value = sampleProfile("user-b")
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, server.saves.size)
        }

    private fun keyword(name: String): KeywordDraftSnapshot =
        KeywordDraftSnapshot(
            selectedGenreTagIds = emptyList(),
            customGenreTags = emptyList(),
            protagonist = KeywordCharacterSnapshot(name, null, emptyList(), emptyList()),
            supportingCharacters = emptyList(),
        )
}
