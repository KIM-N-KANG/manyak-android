package app.manyak.create.general.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.auth.domain.SessionGate
import app.manyak.common.domain.chat.ChatStarter
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.chat.CreatedChat
import app.manyak.create.entity.StoryDraftSave
import app.manyak.create.entity.StoryTag
import app.manyak.create.entity.StoryTagCategory
import app.manyak.create.general.data.GeneralReviewWatch
import app.manyak.create.general.entity.GeneralDraftOpen
import app.manyak.create.general.entity.GeneralStoryImage
import app.manyak.create.general.entity.GeneralStorySaveResult
import app.manyak.create.testing.FakeStoryCreationRepository
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GeneralStoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    private val models = mutableListOf<GeneralStoryViewModel>()

    @After fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
    }

    @Test
    fun database_load_failure_does_not_open_a_blank_editable_draft() =
        runTest(dispatcher) {
            val drafts = GeneralDraftStoreFake().apply { openResult = DomainResult.Failure(DomainError.Network) }
            val model = model(drafts = drafts)
            advanceUntilIdle()
            assertTrue(model.uiState.value.loadFailed)
            assertFalse(model.uiState.value.inputsEnabled)
            assertFalse(model.uiState.value.loading)
            model.onIntent(GeneralEditorIntent.SaveDraft())
            advanceUntilIdle()
            assertEquals(0, drafts.saves)
        }

    @Test
    fun closing_an_untouched_new_draft_leaves_without_asking_but_input_asks_first() =
        runTest(dispatcher) {
            val model =
                model(
                    drafts =
                        GeneralDraftStoreFake().apply {
                            openResult =
                                DomainResult.Success(GeneralDraftOpen.NotFound)
                        },
                )
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Close)
            advanceUntilIdle()
            assertFalse(model.uiState.value.showExit)
            assertEquals(GeneralEditorEffect.Close, model.uiEffect.first())

            model.onIntent(
                GeneralEditorIntent.ChangeForm(
                    model.uiState.value.form
                        .copy(title = "제목"),
                ),
            )
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Close)
            advanceUntilIdle()
            assertTrue(model.uiState.value.showExit)
        }

    @Test
    fun a_save_exception_releases_the_saving_indicator() =
        runTest(dispatcher) {
            val drafts = GeneralDraftStoreFake().apply { saveFails = true }
            val model = model(drafts = drafts)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.SaveDraft())
            advanceUntilIdle()
            assertEquals(1, drafts.saves)
            assertFalse(model.uiState.value.saving)
            assertFalse(model.uiState.value.saveLocked)
        }

    @Test
    fun first_post_timeout_stops_spinner_and_blocks_duplicate_submission() =
        runTest(dispatcher) {
            val repository = GeneralEditorRepositoryFake().apply { submitResult = { awaitCancellation() } }
            val model = model(repository)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Submit)
            runCurrent()
            assertEquals(GeneralSubmitStatus.SENDING, model.uiState.value.submitStatus)
            advanceTimeBy(90_000)
            runCurrent()
            assertNotEquals(GeneralSubmitStatus.SENDING, model.uiState.value.submitStatus)
            assertEquals(GeneralSubmitStatus.UNKNOWN, model.uiState.value.submitStatus)
            model.onIntent(GeneralEditorIntent.Submit)
            runCurrent()
            assertEquals(1, repository.posts)
        }

    @Test
    fun accepted_record_failure_retries_local_record_without_posting_again() =
        runTest(dispatcher) {
            val repository = GeneralEditorRepositoryFake()
            val drafts = GeneralDraftStoreFake().apply { acceptedSucceeds = false }
            val model = model(repository, drafts)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Submit)
            advanceUntilIdle()
            assertEquals(1, repository.posts)
            assertEquals(3, drafts.acceptedWrites)
            assertEquals(GeneralSubmitStatus.RECORD_FAILED, model.uiState.value.submitStatus)
            assertFalse(model.uiState.value.inputsEnabled)
            drafts.acceptedSucceeds = true
            model.onIntent(GeneralEditorIntent.Retry)
            advanceUntilIdle()
            assertEquals(4, drafts.acceptedWrites)
            assertEquals(1, repository.posts)
            assertNotEquals(GeneralSubmitStatus.RECORD_FAILED, model.uiState.value.submitStatus)
        }

    @Test
    fun submit_waits_for_storage_but_not_the_two_second_save_cooldown() =
        runTest(dispatcher) {
            val repository = GeneralEditorRepositoryFake()
            val model = model(repository)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.SaveDraft())
            runCurrent()
            assertTrue(model.uiState.value.saveLocked)
            model.onIntent(GeneralEditorIntent.Submit)
            runCurrent()
            assertEquals(1, repository.posts)
            assertEquals(0L, testScheduler.currentTime)
        }

    @Test
    fun an_old_editor_cannot_save_or_submit_after_account_generation_changes() =
        runTest(dispatcher) {
            val gate = SessionGate()
            val repository = GeneralEditorRepositoryFake()
            val drafts = GeneralDraftStoreFake()
            val model = model(repository, drafts, gate)
            advanceUntilIdle()
            gate.raiseBarrier()
            gate.lowerBarrier()
            model.onIntent(GeneralEditorIntent.SaveDraft())
            model.onIntent(GeneralEditorIntent.Submit)
            advanceUntilIdle()
            assertEquals(0, drafts.saves)
            assertEquals(0, repository.posts)
        }

    @Test
    fun saves_chain_the_server_version_and_submit_names_the_draft() =
        runTest(dispatcher) {
            val repository = GeneralEditorRepositoryFake()
            val drafts = GeneralDraftStoreFake()
            val model = model(repository, drafts)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.SaveDraft())
            advanceUntilIdle()
            advanceTimeBy(2_001)
            model.onIntent(
                GeneralEditorIntent.ChangeForm(
                    model.uiState.value.form
                        .copy(title = "고친 제목"),
                ),
            )
            model.onIntent(GeneralEditorIntent.SaveDraft(false))
            advanceUntilIdle()
            assertEquals(listOf(3, 4), drafts.baseVersions)
            model.onIntent(GeneralEditorIntent.Submit)
            advanceUntilIdle()
            assertEquals(listOf<String?>("draft"), repository.draftIds)
        }

    @Test
    fun a_background_save_during_a_button_save_sends_the_newer_input_after_it() =
        runTest(dispatcher) {
            val drafts = GeneralDraftStoreFake().apply { gate = CompletableDeferred() }
            val model = model(drafts = drafts)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.SaveDraft())
            advanceUntilIdle()
            model.onIntent(
                GeneralEditorIntent.ChangeForm(
                    model.uiState.value.form
                        .copy(title = "고친 제목"),
                ),
            )
            model.onIntent(GeneralEditorIntent.SaveDraft(false))
            advanceUntilIdle()
            assertEquals(1, drafts.saves)

            drafts.gate?.complete(Unit)
            advanceUntilIdle()
            assertEquals(listOf(3, 4), drafts.baseVersions)
            assertEquals("고친 제목", drafts.form.title)
        }

    @Test
    fun a_background_save_after_an_unchanged_button_save_does_not_write_again() =
        runTest(dispatcher) {
            val drafts = GeneralDraftStoreFake().apply { gate = CompletableDeferred() }
            val model = model(drafts = drafts)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.SaveDraft())
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.SaveDraft(false))
            advanceUntilIdle()
            drafts.gate?.complete(Unit)
            advanceUntilIdle()
            assertEquals(1, drafts.saves)
        }

    @Test
    fun the_two_second_lock_stops_the_button_but_not_a_background_save() =
        runTest(dispatcher) {
            val drafts = GeneralDraftStoreFake()
            val model = model(drafts = drafts)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.SaveDraft())
            runCurrent()
            assertTrue(model.uiState.value.saveLocked)
            model.onIntent(
                GeneralEditorIntent.ChangeForm(
                    model.uiState.value.form
                        .copy(title = "고친 제목"),
                ),
            )
            model.onIntent(GeneralEditorIntent.SaveDraft(false))
            runCurrent()
            assertEquals(2, drafts.saves)
            assertEquals("고친 제목", drafts.form.title)

            model.onIntent(
                GeneralEditorIntent.ChangeForm(
                    model.uiState.value.form
                        .copy(title = "다시 고친 제목"),
                ),
            )
            model.onIntent(GeneralEditorIntent.SaveDraft())
            runCurrent()
            assertEquals(2, drafts.saves)
        }

    @Test
    fun a_conflict_asks_first_and_overwrite_uses_the_server_version() =
        runTest(dispatcher) {
            val drafts = GeneralDraftStoreFake().apply { saveResults += StoryDraftSave.Conflict(7) }
            val model = model(drafts = drafts)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.SaveDraft())
            advanceUntilIdle()
            assertEquals(7, model.uiState.value.draftConflictVersion)
            model.onIntent(GeneralEditorIntent.ResolveDraftConflict(overwrite = true))
            advanceUntilIdle()
            assertEquals(listOf(3, 7), drafts.baseVersions)
            assertEquals(null, model.uiState.value.draftConflictVersion)
            assertEquals(
                GeneralEditorEffect.Message(GeneralEditorMessage.DRAFT_SAVED),
                model.uiEffect.first(),
            )
        }

    @Test
    fun overwrite_during_a_queued_background_save_is_sent_after_it() =
        runTest(dispatcher) {
            val first = CompletableDeferred<Unit>()
            val drafts =
                GeneralDraftStoreFake().apply {
                    gate = first
                    saveResults += StoryDraftSave.Conflict(7)
                    // 줄 선 저장의 응답이 버전을 바꿔도 덮어쓰기는 충돌이 알려 준 버전을 기준으로 보낸다.
                    saveResults += StoryDraftSave.Saved(4)
                }
            val model = model(drafts = drafts)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.SaveDraft())
            advanceUntilIdle()
            model.onIntent(
                GeneralEditorIntent.ChangeForm(
                    model.uiState.value.form
                        .copy(title = "고친 제목"),
                ),
            )
            model.onIntent(GeneralEditorIntent.SaveDraft(false))
            advanceUntilIdle()
            val second = CompletableDeferred<Unit>()
            drafts.gate = second
            first.complete(Unit)
            advanceUntilIdle()
            assertEquals(7, model.uiState.value.draftConflictVersion)

            model.onIntent(GeneralEditorIntent.ResolveDraftConflict(overwrite = true))
            advanceUntilIdle()
            second.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf(3, 3, 7), drafts.baseVersions)
            assertEquals("고친 제목", drafts.form.title)
            assertEquals(
                GeneralEditorEffect.Message(GeneralEditorMessage.DRAFT_SAVED),
                model.uiEffect.first(),
            )
        }

    @Test
    fun a_background_save_failure_stays_silent() =
        runTest(dispatcher) {
            val drafts =
                GeneralDraftStoreFake().apply {
                    saveResults += StoryDraftSave.Conflict(7)
                    saveResults += StoryDraftSave.LimitExceeded
                }
            val model = model(drafts = drafts)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.SaveDraft(false))
            advanceUntilIdle()
            assertEquals(null, model.uiState.value.draftConflictVersion)
            model.onIntent(GeneralEditorIntent.SaveDraft())
            advanceUntilIdle()
            assertEquals(GeneralEditorEffect.Message(GeneralEditorMessage.DRAFT_LIMIT), model.uiEffect.first())
        }

    @Test
    fun a_missing_draft_is_announced_only_when_resumed_from_a_card() =
        runTest(dispatcher) {
            val missing = DomainResult.Success(GeneralDraftOpen.NotFound)
            val resumed =
                model(
                    drafts = GeneralDraftStoreFake().apply { openResult = missing },
                    entry = GeneralEditorEntry.Draft("draft", resume = true),
                )
            advanceUntilIdle()
            assertEquals(GeneralEditorEffect.Message(GeneralEditorMessage.DRAFT_NOT_FOUND), resumed.uiEffect.first())
            assertFalse(resumed.uiState.value.form.hasInput)
            assertTrue(resumed.uiState.value.inputsEnabled)

            val fresh = model(drafts = GeneralDraftStoreFake().apply { openResult = missing })
            advanceUntilIdle()
            fresh.onIntent(GeneralEditorIntent.Close)
            advanceUntilIdle()
            assertEquals(GeneralEditorEffect.Close, fresh.uiEffect.first())
        }

    @Test
    fun register_failure_message_follows_the_server_code_before_the_conflict_status() =
        runTest(dispatcher) {
            val cases =
                listOf(
                    DomainError.Server(409, null, null) to GeneralEditorMessage.PENDING,
                    DomainError.Server(409, "IMAGES_TOO_LARGE", null) to GeneralEditorMessage.IMAGES_TOO_LARGE,
                    DomainError.Server(409, "UPLOAD_NOT_FOUND", null) to GeneralEditorMessage.UPLOAD_NOT_FOUND,
                    DomainError.Server(400, null, null) to GeneralEditorMessage.REGISTER_FAILED,
                )
            for ((error, expected) in cases) {
                val repository = GeneralEditorRepositoryFake().apply { submitResult = { DomainResult.Failure(error) } }
                val model = model(repository)
                advanceUntilIdle()
                model.onIntent(GeneralEditorIntent.Submit)
                advanceUntilIdle()
                assertEquals(GeneralEditorEffect.Message(expected), model.uiEffect.first())
                assertNotEquals(GeneralSubmitStatus.UNKNOWN, model.uiState.value.submitStatus)
            }
        }

    @Test
    fun only_transport_failures_and_server_errors_leave_a_submission_uncertain() {
        assertTrue(isUncertainGeneralSubmission(DomainError.Network))
        assertTrue(isUncertainGeneralSubmission(DomainError.Serialization))
        assertTrue(isUncertainGeneralSubmission(DomainError.Server(500, null, null)))
        assertTrue(isUncertainGeneralSubmission(DomainError.Server(503, null, null)))
        assertFalse(isUncertainGeneralSubmission(DomainError.Server(499, null, null)))
        assertFalse(isUncertainGeneralSubmission(DomainError.Server(409, null, null)))
        assertFalse(isUncertainGeneralSubmission(DomainError.Unknown))
    }

    @Test
    fun an_edit_that_removes_the_cover_deletes_it_and_sends_only_the_change() =
        runTest(dispatcher) {
            val repository =
                GeneralEditorRepositoryFake().apply {
                    loadResult = { DomainResult.Success(generalStoryEditor(form = coveredForm)) }
                    updateResult = { DomainResult.Success(GeneralStorySaveResult.Updated(generalStoryEditor())) }
                }
            val analytics = RecordingAnalytics()
            val model = model(repository, entry = GeneralEditorEntry.Edit("story"), analytics = analytics)
            advanceUntilIdle()
            val original = model.uiState.value.form
            model.onIntent(GeneralEditorIntent.ChangeForm(original.copy(title = "고친 제목", cover = null)))
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Submit)
            advanceUntilIdle()

            assertEquals(1, repository.coverDeletes)
            val patch = repository.patches.single()
            assertEquals("고친 제목", patch.title)
            assertNull(patch.storySettings)
            assertNull(patch.thumbnailObjectKey)
            assertEquals(
                listOf(GeneralEditorEffect.Message(GeneralEditorMessage.UPDATED), GeneralEditorEffect.Close),
                model.uiEffect.take(2).toList(),
            )
            assertEquals(
                listOf(AnalyticsEvent.StoryEditViewed("story"), AnalyticsEvent.StoryEditCompleted("story")),
                analytics.events,
            )
        }

    @Test
    fun a_failed_patch_keeps_the_deleted_cover_as_the_new_baseline() =
        runTest(dispatcher) {
            val repository =
                GeneralEditorRepositoryFake().apply {
                    loadResult = { DomainResult.Success(generalStoryEditor(form = coveredForm)) }
                    updateResult = { DomainResult.Failure(DomainError.Server(400, null, null)) }
                }
            val model = model(repository, entry = GeneralEditorEntry.Edit("story"))
            advanceUntilIdle()
            val original = model.uiState.value.form
            model.onIntent(GeneralEditorIntent.ChangeForm(original.copy(title = "고친 제목", cover = null)))
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Submit)
            advanceUntilIdle()
            assertEquals(GeneralEditorEffect.Message(GeneralEditorMessage.UPDATE_FAILED), model.uiEffect.first())

            model.onIntent(GeneralEditorIntent.Submit)
            advanceUntilIdle()
            assertEquals(GeneralEditorEffect.Message(GeneralEditorMessage.UPDATE_FAILED), model.uiEffect.first())
            assertEquals(1, repository.coverDeletes)
            assertEquals(2, repository.patches.size)

            // 지운 표지가 서버 기준이 되어 제목만 되돌리면 바뀐 것이 없다.
            model.onIntent(GeneralEditorIntent.ChangeForm(original.copy(cover = null)))
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Close)
            advanceUntilIdle()
            assertEquals(GeneralEditorEffect.Close, model.uiEffect.first())
            assertFalse(model.uiState.value.showExit)
        }

    @Test
    fun an_unchanged_edit_closes_without_a_request() =
        runTest(dispatcher) {
            val repository =
                GeneralEditorRepositoryFake().apply {
                    loadResult = { DomainResult.Success(generalStoryEditor(form = coveredForm)) }
                }
            val model = model(repository, entry = GeneralEditorEntry.Edit("story"))
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Submit)
            advanceUntilIdle()
            assertEquals(GeneralEditorEffect.Close, model.uiEffect.first())
            assertEquals(0, repository.coverDeletes)
            assertEquals(0, repository.patches.size)
        }

    @Test
    fun a_server_error_on_the_first_post_leaves_the_result_unknown() =
        runTest(dispatcher) {
            val repository =
                GeneralEditorRepositoryFake().apply {
                    submitResult = { DomainResult.Failure(DomainError.Server(500, null, null)) }
                }
            val analytics = RecordingAnalytics()
            val model = model(repository, analytics = analytics)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Submit)
            advanceUntilIdle()

            assertEquals(GeneralEditorEffect.Message(GeneralEditorMessage.SUBMIT_UNKNOWN), model.uiEffect.first())
            assertEquals(GeneralSubmitStatus.UNKNOWN, model.uiState.value.submitStatus)
            assertNotEquals(GeneralSubmitStatus.SENDING, model.uiState.value.submitStatus)
            assertFalse(model.uiState.value.inputsEnabled)
            assertEquals(
                listOf(AnalyticsEvent.GeneralCreateViewed, AnalyticsEvent.GeneralCreateRegisterErrorShown(500)),
                analytics.events,
            )
            model.onIntent(GeneralEditorIntent.Submit)
            model.onIntent(GeneralEditorIntent.Close)
            advanceUntilIdle()
            assertEquals(1, repository.posts)
            assertTrue(model.uiState.value.showExit)
        }

    @Test
    fun closing_keeps_the_images_of_a_device_draft_until_it_reaches_the_server() =
        runTest(dispatcher) {
            val kept = GeneralEditorRepositoryFake()
            clear(model(kept, deviceDraft()))
            advanceUntilIdle()
            assertEquals(emptyList<GeneralStoryImage>(), kept.discarded)

            val moved = GeneralEditorRepositoryFake()
            val model = model(moved, deviceDraft())
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.SaveDraft())
            advanceUntilIdle()
            clear(model)
            advanceUntilIdle()
            assertEquals(listOf(deviceImage), moved.discarded)
        }

    @Test
    fun closing_after_a_recorded_acceptance_discards_every_image() =
        runTest(dispatcher) {
            val repository = GeneralEditorRepositoryFake()
            val model = model(repository, deviceDraft())
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Submit)
            advanceUntilIdle()
            clear(model)
            advanceUntilIdle()
            assertEquals(listOf(deviceImage), repository.discarded)
        }

    @Test
    fun closing_after_an_unrecorded_acceptance_keeps_the_device_draft_images() =
        runTest(dispatcher) {
            val repository = GeneralEditorRepositoryFake()
            val model = model(repository, deviceDraft().apply { acceptedSucceeds = false })
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Submit)
            advanceUntilIdle()
            assertEquals(GeneralSubmitStatus.RECORD_FAILED, model.uiState.value.submitStatus)
            clear(model)
            advanceUntilIdle()
            assertEquals(emptyList<GeneralStoryImage>(), repository.discarded)
        }

    @Test
    fun closing_during_a_submission_decides_after_the_write_ends() =
        runTest(dispatcher) {
            val response = CompletableDeferred<Unit>()
            val repository =
                GeneralEditorRepositoryFake().apply {
                    submitResult = {
                        response.await()
                        DomainResult.Success(GeneralStorySaveResult.Accepted("submission"))
                    }
                }
            val drafts = deviceDraft()
            val model = model(repository, drafts)
            advanceUntilIdle()
            model.onIntent(GeneralEditorIntent.Submit)
            runCurrent()
            clear(model)
            runCurrent()
            assertEquals(emptyList<GeneralStoryImage>(), repository.discarded)

            response.complete(Unit)
            advanceUntilIdle()
            assertEquals("submission", drafts.acceptedId)
            assertEquals(listOf(deviceImage), repository.discarded)
        }

    private val deviceImage = GeneralStoryImage("key", "file:///cover.png", "/cover.png")

    private val coveredForm = validGeneralForm().copy(cover = GeneralStoryImage("cover-key", "https://cdn/cover.png"))

    /** 서버로 옮기지 못하고 기기에 남은 저장본. 표지는 앱 파일이다. */
    private fun deviceDraft() =
        GeneralDraftStoreFake().apply {
            openResult = DomainResult.Success(GeneralDraftOpen.Local(validGeneralForm().copy(cover = deviceImage)))
        }

    /** 화면을 완전히 떠날 때처럼 ViewModel 을 정리한다. */
    private fun clear(model: GeneralStoryViewModel) {
        val store = ViewModelStore()
        ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = model as T
            },
        )[GeneralStoryViewModel::class.java]
        store.clear()
    }

    private fun TestScope.model(
        repository: GeneralEditorRepositoryFake = GeneralEditorRepositoryFake(),
        drafts: GeneralDraftStoreFake = GeneralDraftStoreFake(),
        gate: SessionGate = SessionGate(),
        entry: GeneralEditorEntry = GeneralEditorEntry.Draft("draft"),
        analytics: Analytics = NoOpAnalytics,
    ): GeneralStoryViewModel =
        GeneralStoryViewModel(
            entry = entry,
            repository = repository,
            drafts = drafts,
            catalog =
                FakeStoryCreationRepository(
                    DomainResult.Success(listOf(StoryTag(1, "판타지", StoryTagCategory.GENRE))),
                ),
            chatStarter =
                object : ChatStarter {
                    override suspend fun createChat(
                        storyId: String,
                        startSettingId: String?,
                        personaId: String?,
                    ): DomainResult<CreatedChat> = DomainResult.Success(CreatedChat("chat"))
                },
            gate = gate,
            analytics = analytics,
            writeScope = this,
            clock = GeneralEditorClock { testScheduler.currentTime },
            reviewWatch = GeneralReviewWatch { testScheduler.currentTime },
        ).also { models += it }
}
