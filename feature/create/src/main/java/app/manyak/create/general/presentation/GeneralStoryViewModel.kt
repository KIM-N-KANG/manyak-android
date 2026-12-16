package app.manyak.create.general.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.auth.domain.AuthWork
import app.manyak.auth.domain.SessionGate
import app.manyak.common.domain.chat.ChatStarter
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.error.HttpStatus
import app.manyak.common.domain.error.serverStatus
import app.manyak.common.domain.story.ReviewWatch
import app.manyak.common.presentation.mvi.MviViewModel
import app.manyak.create.domain.StoryCreationRepository
import app.manyak.create.entity.StoryDraftSave
import app.manyak.create.general.domain.GeneralDraftStore
import app.manyak.create.general.domain.GeneralStoryRepository
import app.manyak.create.general.domain.buildGeneralStoryContent
import app.manyak.create.general.domain.buildGeneralStoryPatch
import app.manyak.create.general.domain.generalFieldValue
import app.manyak.create.general.domain.restoreGeneralStoryEditForm
import app.manyak.create.general.domain.restoreGeneralStoryForm
import app.manyak.create.general.domain.shouldDeleteGeneralThumbnail
import app.manyak.create.general.domain.validateGeneralStoryEdit
import app.manyak.create.general.domain.validateGeneralStoryForm
import app.manyak.create.general.entity.GeneralErrorReason
import app.manyak.create.general.entity.GeneralFieldError
import app.manyak.create.general.entity.GeneralFieldTarget
import app.manyak.create.general.entity.GeneralStoryEditBase
import app.manyak.create.general.entity.GeneralStoryEditor
import app.manyak.create.general.entity.GeneralStoryForm
import app.manyak.create.general.entity.GeneralStoryImage
import app.manyak.create.general.entity.GeneralStorySaveResult
import app.manyak.create.general.entity.GeneralSubmission
import app.manyak.create.presentation.di.FunnelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * 일반 제작과 수정 화면. 임시 저장, 등록, 심사 대기가 같은 폼과 쓰기 순서를 함께 바꾸므로 한 클래스에 둔다.
 * 나누면 저장과 등록의 순서를 여러 곳이 맞춰야 한다.
 */
@Suppress("TooManyFunctions", "LongParameterList", "LargeClass")
@HiltViewModel(assistedFactory = GeneralStoryViewModel.Factory::class)
class GeneralStoryViewModel
    @AssistedInject
    constructor(
        @Assisted val entry: GeneralEditorEntry,
        private val repository: GeneralStoryRepository,
        private val drafts: GeneralDraftStore,
        catalog: StoryCreationRepository,
        private val chatStarter: ChatStarter,
        private val gate: SessionGate,
        private val analytics: Analytics,
        @FunnelScope private val writeScope: CoroutineScope,
        private val clock: GeneralEditorClock,
        private val reviewWatch: ReviewWatch,
    ) : MviViewModel<GeneralEditorIntent, GeneralEditorState, GeneralEditorEvent, GeneralEditorEffect>(
            GeneralEditorState(),
        ) {
        private var editBase: GeneralStoryEditBase? = null
        private var initialForm: GeneralStoryForm? = null
        private val draft = (entry as? GeneralEditorEntry.Draft)?.let { GeneralDraftSession(drafts, it.draftId) }
        private var writeJob: Job? = null
        private var saveJob: Job? = null
        private var saveLockJob: Job? = null
        private var loadJob: Job? = null

        /** 쓰기 코루틴이 곧바로 읽어야 해서 상태에 싣지 않고 여기에 둔다. 화면에는 이벤트로 알린다. */
        private var accepted: GeneralAcceptance? = null
        private var validated = false
        private val touched = mutableSetOf<GeneralFieldTarget>()
        private val imagesToRelease = mutableMapOf<String, GeneralStoryImage>()
        private val generation = gate.currentGeneration
        private val isEdit: Boolean get() = entry is GeneralEditorEntry.Edit
        private val genres =
            GeneralGenreSearch(
                catalog,
                viewModelScope,
                state = { uiState.value.genreSearch },
                onState = { updateIfAlive(GeneralEditorEvent.GenreSearch(it)) },
                onCatalog = {
                    all,
                    featured,
                    failed,
                    ->
                    updateIfAlive(GeneralEditorEvent.Genres(all, failed, featured))
                },
            )
        private val uploads =
            GeneralEditorUploads(
                repository,
                viewModelScope,
                gate,
                generation,
                (entry as? GeneralEditorEntry.Edit)?.storyId,
                state = { uiState.value },
                event = ::updateIfAlive,
                apply = { changeForm(it, fromUpload = true) },
                failed = { message(GeneralEditorMessage.UPLOAD_FAILED) },
            )

        init {
            analytics.track(
                if (entry is GeneralEditorEntry.Edit) {
                    AnalyticsEvent.StoryEditViewed(entry.storyId)
                } else {
                    AnalyticsEvent.GeneralCreateViewed
                },
            )
            load()
            genres.loadCatalog()
        }

        @AssistedFactory
        interface Factory {
            fun create(entry: GeneralEditorEntry): GeneralStoryViewModel
        }

        override fun reduce(
            state: GeneralEditorState,
            event: GeneralEditorEvent,
        ): GeneralEditorState = reduceGeneralEditor(state, event)

        override suspend fun handleIntent(intent: GeneralEditorIntent) {
            if (!gate.isCurrentGeneration(generation)) return
            when (intent) {
                is GeneralEditorIntent.ChangeForm -> changeForm(intent.form)
                is GeneralEditorIntent.Blur -> {
                    touched += intent.target
                    dispatchEvent(GeneralEditorEvent.Errors(errors(uiState.value.form), false))
                }
                is GeneralEditorIntent.Upload -> uploads.upload(intent)
                GeneralEditorIntent.Submit -> submit()
                is GeneralEditorIntent.SaveDraft -> saveDraft(intent.showToast)
                GeneralEditorIntent.Retry -> retry()
                is GeneralEditorIntent.SearchGenres,
                is GeneralEditorIntent.ExpandGenres,
                GeneralEditorIntent.RetryGenres,
                -> genres.handle(intent)
                GeneralEditorIntent.Close -> requestClose()
                GeneralEditorIntent.ConfirmClose -> {
                    dispatchEvent(GeneralEditorEvent.Exit(false))
                    dispatchEffect(GeneralEditorEffect.Close)
                }
                GeneralEditorIntent.DismissClose -> dispatchEvent(GeneralEditorEvent.Exit(false))
                is GeneralEditorIntent.ResolveDraftConflict -> resolveDraftConflict(intent.overwrite)
            }
        }

        private suspend fun requestClose() {
            val state = uiState.value
            val unchangedEdit = isEdit && state.form == initialForm
            // 새로 만들면서 입력한 것도, 저장하거나 등록을 요청한 것도 없으면 잃을 것이 없어 묻지 않고 나간다.
            val nothingToLose =
                !isEdit &&
                    !state.form.hasInput &&
                    state.savedForm == null &&
                    state.submission == null &&
                    state.submittedForm == null &&
                    accepted == null &&
                    state.uploading.isEmpty()
            if ((unchangedEdit || nothingToLose) && writeJob?.isActive != true) {
                dispatchEffect(GeneralEditorEffect.Close)
            } else {
                dispatchEvent(GeneralEditorEvent.Exit(true))
            }
        }

        private fun retry() {
            if (uiState.value.submitStatus == GeneralSubmitStatus.RECORD_FAILED && entry is GeneralEditorEntry.Draft) {
                if (writeJob?.isActive == true) return
                writeJob =
                    writeScope.launch {
                        val deferred =
                            withEditorAuth(null) { work ->
                                recordAcceptance(work, entry.draftId, checkNotNull(accepted).submissionId)
                            } ?: return@launch
                        deferred.heldResult?.let { reviewFinished(checkNotNull(accepted).submissionId, it) }
                        if (deferred.closeWhenRecorded) effectIfAlive(GeneralEditorEffect.Close)
                    }
            } else {
                load()
                genres.loadCatalog()
            }
        }

        private fun load() {
            if (loadJob?.isActive == true) return
            loadJob =
                viewModelScope.launch {
                    try {
                        withEditorAuth(Unit) { work ->
                            when (val current = entry) {
                                is GeneralEditorEntry.Draft -> loadDraft(current, work)
                                is GeneralEditorEntry.Submission ->
                                    loadRemote(
                                        repository.submission(current.submissionId),
                                    )
                                is GeneralEditorEntry.Edit -> loadRemote(repository.edit(current.storyId))
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        updateIfAlive(GeneralEditorEvent.LoadFailed)
                    }
                }
        }

        private suspend fun loadDraft(
            entry: GeneralEditorEntry.Draft,
            work: AuthWork,
        ) {
            val draftId = entry.draftId
            val submissionId = drafts.acceptedSubmissionId(draftId)
            if (submissionId != null) {
                accepted = GeneralAcceptance(submissionId, GeneralAcceptance.Record.Pending())
                recordAcceptance(work, draftId, submissionId)
                loadRemote(repository.submission(submissionId), restoringAccepted = true)
            } else {
                val stored =
                    when (val result = checkNotNull(draft).open()) {
                        is DomainResult.Failure -> return updateIfAlive(GeneralEditorEvent.LoadFailed)
                        is DomainResult.Success -> result.value
                    }
                // 이어서 열려던 초안이 다른 곳에서 등록되거나 지워졌다. 같은 ID로 새로 시작해도 서버에 겹치는 초안이 없다.
                if (stored == null && entry.resume) message(GeneralEditorMessage.DRAFT_NOT_FOUND)
                val form = stored ?: uiState.value.form
                initialForm = form
                retainImages(form)
                updateIfAlive(GeneralEditorEvent.Loaded(form, stored))
            }
        }

        private suspend fun loadRemote(
            result: DomainResult<GeneralStoryEditor>,
            restoringAccepted: Boolean = false,
        ) {
            if (!gate.isCurrentGeneration(generation)) return
            when (result) {
                is DomainResult.Failure -> {
                    message(GeneralEditorMessage.LOAD_FAILED)
                    dispatchEffect(GeneralEditorEffect.Close)
                }
                is DomainResult.Success -> showRemote(result.value, restoringAccepted)
            }
        }

        private suspend fun showRemote(
            editor: GeneralStoryEditor,
            restoringAccepted: Boolean,
        ) {
            // 다시 연 초안의 제출본이면 앞서 시작한 접수 기록을 이어 간다.
            accepted = editor.submission?.let { accepted?.copy(submissionId = it.id) ?: GeneralAcceptance(it.id) }
            if (!isEdit && editor.submission?.status == "APPROVED") {
                editor.storyId?.let { dispatchEffect(GeneralEditorEffect.Approved(it)) }
                return
            }
            if (!isEdit && editor.submission?.status == "PENDING" && !restoringAccepted) {
                message(GeneralEditorMessage.PENDING)
                dispatchEffect(GeneralEditorEffect.Close)
                return
            }
            val edit =
                if (isEdit) {
                    restoreGeneralStoryEditForm(
                        editor.content,
                        editor.submission?.canResubmit == true,
                    )
                } else {
                    null
                }
            editBase = edit?.base
            val form = edit?.form ?: restoreGeneralStoryForm(editor.content)
            initialForm = form
            retainImages(form)
            if (restoringAccepted && editor.submission?.status == "PENDING") {
                accepted = accepted?.copy(reviewStartedAt = clock.now())
            }
            dispatchEvent(GeneralEditorEvent.Loaded(form, submission = editor.submission))
            editor.submission?.takeIf { it.canResubmit }?.let { showReview(it, form) }
        }

        private suspend fun changeForm(
            form: GeneralStoryForm,
            fromUpload: Boolean = false,
        ) {
            if (!uiState.value.inputsEnabled || !gate.isCurrentGeneration(generation)) return
            val previous = uiState.value.form
            if (!fromUpload) uploads.invalidateChanged(previous, form)
            retainImages(previous)
            retainImages(form)
            val changed =
                uiState.value.serverErrors.keys
                    .filter {
                        generalFieldValue(previous, it) != generalFieldValue(form, it)
                    }.toSet()
            dispatchEvent(GeneralEditorEvent.Form(form, errors(form), changed))
        }

        private fun errors(form: GeneralStoryForm): List<GeneralFieldError> {
            val allowed =
                uiState.value.genres.toSet().takeIf { it.isNotEmpty() }?.let {
                    it + if (isEdit) initialForm?.genres.orEmpty() else emptyList()
                }
            val all =
                editBase?.let { validateGeneralStoryEdit(form, it, allowed) }
                    ?: validateGeneralStoryForm(form, allowed)
            return if (validated) {
                all
            } else {
                all.filter {
                    it.target in touched &&
                        it.reason in setOf(GeneralErrorReason.TOO_SHORT, GeneralErrorReason.DUPLICATE)
                }
            }
        }

        /**
         * [overwriteVersion]이 있으면 충돌 뒤 덮어쓰기다. 헤더 버튼을 거치지 않아 성공을 직접 알리고, 줄 선 저장이 끝난 뒤
         * 그 버전을 기준으로 보낸다.
         */
        private fun saveDraft(
            showToast: Boolean,
            overwriteVersion: Int? = null,
        ) {
            val draft = draft ?: return
            val previous = saveJob?.takeIf { it.isActive }
            // 진행 중과 성공 뒤 잠금은 버튼 연타만 막는다. 백그라운드 전환 저장과 덮어쓰기는 앞 저장이 끝난 뒤 이어 보낸다.
            if (showToast && overwriteVersion == null && isSaveBusy(previous)) return
            saveJob =
                writeScope.launch {
                    previous?.join()
                    overwriteVersion?.let { draft.version = it }
                    val state = uiState.value
                    // 백그라운드 저장은 마지막으로 저장한 내용과 같으면 다시 쓰지 않는다.
                    val unchangedFrom = draft.savedForm.takeUnless { showToast }
                    if (!canSaveGeneralDraft(state, accepted?.submissionId, unchangedFrom)) return@launch
                    val form = state.form
                    saveLockJob?.cancel()
                    updateIfAlive(GeneralEditorEvent.Saving(true))
                    var saved = false
                    try {
                        val result =
                            withEditorAuth<StoryDraftSave>(StoryDraftSave.Failed) { work ->
                                gate.commit(work) { draft.save(form) } ?: StoryDraftSave.Failed
                            }
                        saved = result is StoryDraftSave.Saved
                        // 백그라운드 전환 저장(showToast 가 거짓)은 실패도 알리지 않는다.
                        result.conflictVersion(showToast)?.let { updateIfAlive(GeneralEditorEvent.DraftConflict(it)) }
                        result.toastMessage(showToast, announceSaved = overwriteVersion != null)?.let { message(it) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (showToast) message(GeneralEditorMessage.DRAFT_FAILED)
                    } finally {
                        withContext(NonCancellable) {
                            updateIfAlive(GeneralEditorEvent.Saving(false, saved, form.takeIf { saved }))
                        }
                    }
                    if (saved) {
                        saveLockJob =
                            viewModelScope.launch {
                                delay(DRAFT_SAVE_LOCK_MS)
                                updateIfAlive(GeneralEditorEvent.Saving(false))
                            }
                    }
                }
        }

        private fun isSaveBusy(previous: Job?): Boolean = previous != null || uiState.value.saveLocked

        /** 덮어쓰기는 충돌 응답의 현재 버전을 기준으로 지금 입력을 다시 보낸다. 남겨두면 서버 내용을 그대로 둔다. */
        private suspend fun resolveDraftConflict(overwrite: Boolean) {
            val version = uiState.value.draftConflictVersion ?: return
            dispatchEvent(GeneralEditorEvent.DraftConflict(null))
            if (!overwrite) return
            saveDraft(showToast = true, overwriteVersion = version)
        }

        private suspend fun submit() {
            val state = uiState.value
            if (!state.inputsEnabled || state.uploading.isNotEmpty() || writeJob?.isActive == true) return
            if (isEdit && state.form == initialForm && editBase?.sendAll != true) {
                dispatchEffect(GeneralEditorEffect.Close)
                return
            }
            validated = true
            val errors = errors(state.form)
            dispatchEvent(GeneralEditorEvent.Errors(errors, true))
            if (errors.isNotEmpty()) return
            val requiresGenres =
                editBase?.let { it.sendAll || buildGeneralStoryPatch(state.form, it).genres != null } ?: true
            if (requiresGenres && (state.genresFailed || state.genres.isEmpty())) {
                genres.loadCatalog()
                message(GeneralEditorMessage.REGISTER_FAILED)
                return
            }
            dispatchEvent(GeneralEditorEvent.Busy(true))
            writeJob = writeScope.launch { performSubmit(state.form) }
        }

        private suspend fun performSubmit(form: GeneralStoryForm) {
            var requestStarted = false
            try {
                saveJob?.join()
                withTimeout(WRITE_TIMEOUT_MS) {
                    withEditorAuth(Unit) { work ->
                        requestStarted = true
                        val result =
                            if (entry is GeneralEditorEntry.Edit) {
                                updateStory(entry.storyId, form)
                            } else {
                                val content = buildGeneralStoryContent(form)
                                // 접수와 함께 서버가 이 임시 저장본을 지우도록 초안 ID를 함께 보낸다.
                                val draftId = (entry as? GeneralEditorEntry.Draft)?.draftId
                                accepted?.let { repository.resubmit(it.submissionId, content, draftId) }
                                    ?: repository.submit(content, draftId)
                            }
                        if (!gate.isCurrentGeneration(generation)) return@withEditorAuth
                        when (result) {
                            is DomainResult.Success -> handleSaved(work, result.value, form)
                            is DomainResult.Failure -> submissionFailed(result.error)
                        }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                writeFailed(requestStarted)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                writeFailed(requestStarted)
            } finally {
                withContext(NonCancellable) { updateIfAlive(GeneralEditorEvent.Busy(false)) }
            }
        }

        private suspend fun writeFailed(requestStarted: Boolean) {
            when {
                accepted?.recorded == false -> {
                    updateIfAlive(GeneralEditorEvent.AcceptanceRecord(true))
                    message(GeneralEditorMessage.DRAFT_FAILED)
                }
                requestStarted && accepted == null && !isEdit -> markUncertain()
                else -> message(failureMessage())
            }
        }

        private suspend fun handleSaved(
            work: AuthWork,
            result: GeneralStorySaveResult,
            form: GeneralStoryForm,
        ) {
            when (result) {
                is GeneralStorySaveResult.Accepted -> {
                    val id = result.submissionId
                    accepted =
                        GeneralAcceptance(
                            id,
                            if (entry is GeneralEditorEntry.Draft) {
                                GeneralAcceptance.Record.Pending()
                            } else {
                                GeneralAcceptance.Record.Done
                            },
                            reviewStartedAt = clock.now(),
                        )
                    trackAccepted(id, form)
                    updateIfAlive(GeneralEditorEvent.Submission(GeneralSubmission(id, "PENDING"), form))
                    message(GeneralEditorMessage.REVIEWING)
                    if (entry is GeneralEditorEntry.Draft) {
                        recordAcceptance(work, entry.draftId, id)?.heldResult?.let { reviewFinished(id, it) }
                    }
                }
                is GeneralStorySaveResult.Updated -> {
                    analytics.track(AnalyticsEvent.StoryEditCompleted((entry as GeneralEditorEntry.Edit).storyId))
                    message(GeneralEditorMessage.UPDATED)
                    effectIfAlive(GeneralEditorEffect.Close)
                }
            }
        }

        /** 남기면 그동안 미룬 결과와 닫기 요청을 돌려주고, 끝내 남기지 못하면 null 을 돌려준다. */
        private suspend fun recordAcceptance(
            work: AuthWork,
            draftId: String,
            submissionId: String,
        ): GeneralAcceptance.Record.Pending? {
            repeat(ACCEPTANCE_WRITE_ATTEMPTS) { attempt ->
                if (!gate.isCurrentGeneration(generation)) return null
                val recorded =
                    try {
                        gate.commit(work) { drafts.markAccepted(draftId, submissionId) } == true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                if (recorded) {
                    val deferred = accepted?.record as? GeneralAcceptance.Record.Pending
                    accepted = accepted?.copy(record = GeneralAcceptance.Record.Done)
                    updateIfAlive(GeneralEditorEvent.AcceptanceRecord(false))
                    return deferred ?: GeneralAcceptance.Record.Pending()
                }
                if (attempt < ACCEPTANCE_WRITE_ATTEMPTS - 1) delay(ACCEPTANCE_RETRY_MS)
            }
            updateIfAlive(GeneralEditorEvent.AcceptanceRecord(true))
            message(GeneralEditorMessage.DRAFT_FAILED)
            return null
        }

        private suspend fun updateStory(
            storyId: String,
            form: GeneralStoryForm,
        ): DomainResult<GeneralStorySaveResult> {
            var base = editBase ?: return DomainResult.Failure(DomainError.Unknown)
            if (shouldDeleteGeneralThumbnail(form, base)) {
                when (val deletion = repository.deleteCover(storyId)) {
                    is DomainResult.Failure -> return deletion
                    is DomainResult.Success -> {
                        base = base.copy(originalForm = base.originalForm.copy(cover = null))
                        editBase = base
                        initialForm = initialForm?.copy(cover = null)
                    }
                }
            }
            val patch = buildGeneralStoryPatch(form, base)
            return if (patch.isEmpty) {
                DomainResult.Success(GeneralStorySaveResult.Updated(GeneralStoryEditor(buildGeneralStoryContent(form))))
            } else {
                repository.update(storyId, patch)
            }
        }

        private fun trackAccepted(
            id: String,
            form: GeneralStoryForm,
        ) {
            if (entry is GeneralEditorEntry.Edit) {
                analytics.track(AnalyticsEvent.StoryEditCompleted(entry.storyId))
            } else {
                analytics.track(
                    AnalyticsEvent.GeneralCreateCompleted(
                        id,
                        form.startSettings.size,
                        form.startSettings.sumOf { it.endings.size },
                        form.mainEvents.size,
                        (if (form.cover != null) 1 else 0) + form.supporting.count { it.image != null },
                    ),
                )
            }
        }

        private suspend fun markUncertain() {
            updateIfAlive(GeneralEditorEvent.Uncertain)
            message(GeneralEditorMessage.SUBMIT_UNKNOWN)
        }

        private suspend fun submissionFailed(error: DomainError) {
            if (!isEdit) {
                analytics.track(
                    AnalyticsEvent.GeneralCreateRegisterErrorShown(
                        error.serverStatus() ?: 0,
                    ),
                )
            }
            val server = error as? DomainError.Server
            if (!isEdit && accepted == null && isUncertainGeneralSubmission(error)) {
                markUncertain()
                return
            }
            val message =
                when {
                    server?.code == "IMAGES_TOO_LARGE" -> GeneralEditorMessage.IMAGES_TOO_LARGE
                    server?.code == "UPLOAD_NOT_FOUND" -> GeneralEditorMessage.UPLOAD_NOT_FOUND
                    server?.status == HttpStatus.CONFLICT -> GeneralEditorMessage.PENDING
                    else -> failureMessage()
                }
            message(message)
            if (server?.status == HttpStatus.CONFLICT && entry is GeneralEditorEntry.Edit) {
                val refreshed = repository.edit(entry.storyId)
                if (refreshed is DomainResult.Success) {
                    refreshed.value.submission?.let {
                        updateIfAlive(GeneralEditorEvent.Submission(it, uiState.value.form))
                    }
                }
            }
        }

        suspend fun observeReview() {
            uiState
                .map { it.submission?.takeIf { item -> item.status == "PENDING" }?.id }
                .distinctUntilChanged()
                .collectLatest { id ->
                    val started = accepted?.reviewStartedAt
                    if (id == null || started == null) return@collectLatest
                    // 화면이 보이며 결과를 기다리는 동안은 같은 제출본의 검수 완료 알림을 띄우지 않는다.
                    reviewWatch.watching(id) {
                        pollGeneralReview(
                            startedAt = started,
                            now = clock::now,
                            fetch = {
                                withEditorAuth(
                                    DomainResult.Failure(DomainError.Unauthorized),
                                ) { repository.submission(id) }
                            },
                            onResult = { editor -> settleReview { reviewFinished(id, editor) } },
                            onTimeout = { settleReview { reviewTimedOut(id) } },
                        )
                    }
                }
        }

        /**
         * 받은 결과의 처리는 화면이 멈춰도 쓰기 수명에서 끝내고, 화면이 다시 보여도 같은 회차를 다시 처리하지 않는다.
         * 승인 뒤 채팅 생성은 멱등하지 않아 다시 보내면 채팅이 하나 더 생긴다.
         */
        private fun settleReview(block: suspend () -> Unit) {
            accepted = accepted?.copy(reviewStartedAt = null)
            writeScope.launch { block() }
        }

        private suspend fun reviewTimedOut(id: String) {
            if (!gate.isCurrentGeneration(generation)) return
            if (!isEdit) analytics.track(AnalyticsEvent.GeneralCreateReviewResultShown(id, "timeout"))
            message(if (isEdit) GeneralEditorMessage.TIMEOUT_EDIT else GeneralEditorMessage.TIMEOUT_CREATE)
            val record = accepted?.record
            if (record is GeneralAcceptance.Record.Pending) {
                accepted = accepted?.copy(record = record.copy(closeWhenRecorded = true))
            } else {
                dispatchEffect(GeneralEditorEffect.Close)
            }
        }

        private suspend fun reviewFinished(
            id: String,
            editor: GeneralStoryEditor,
        ) {
            if (!gate.isCurrentGeneration(generation)) return
            val record = accepted?.record
            if (record is GeneralAcceptance.Record.Pending) {
                accepted = accepted?.copy(record = record.copy(heldResult = editor))
                return
            }
            val submission = editor.submission ?: return
            reviewWatch.shown(id, submission.status)
            if (!isEdit) {
                analytics.track(
                    AnalyticsEvent.GeneralCreateReviewResultShown(id, submission.status.lowercase()),
                )
            }
            if (submission.status == "APPROVED") {
                showApproval(editor)
            } else {
                showReview(submission, uiState.value.submittedForm ?: uiState.value.form)
                editBase = editBase?.copy(sendAll = true)
                message(GeneralEditorMessage.REJECTED)
            }
        }

        private suspend fun showApproval(editor: GeneralStoryEditor) {
            if (isEdit) {
                message(GeneralEditorMessage.UPDATED)
                dispatchEffect(GeneralEditorEffect.Close)
            } else {
                editor.storyId?.let { storyId ->
                    val chat =
                        withEditorAuth(
                            DomainResult.Failure(DomainError.Unauthorized),
                        ) { chatStarter.createChat(storyId) }
                    if (chat is DomainResult.Failure) message(GeneralEditorMessage.CHAT_FAILED)
                    effectIfAlive(GeneralEditorEffect.Approved(storyId, (chat as? DomainResult.Success)?.value?.id))
                }
            }
        }

        private suspend fun showReview(
            submission: GeneralSubmission,
            form: GeneralStoryForm,
        ) {
            val errors = generalReviewErrors(submission, form)
            dispatchEvent(GeneralEditorEvent.Review(submission, errors.fields, errors.notices))
        }

        private suspend fun <T> withEditorAuth(
            blocked: T,
            block: suspend (AuthWork) -> T,
        ): T =
            if (!gate.isCurrentGeneration(generation)) {
                blocked
            } else {
                gate.withAuthWork(onBlocked = { blocked }) { work ->
                    if (!gate.isCurrentGeneration(generation)) blocked else block(work)
                }
            }

        private fun failureMessage() =
            if (isEdit) GeneralEditorMessage.UPDATE_FAILED else GeneralEditorMessage.REGISTER_FAILED

        private suspend fun message(message: GeneralEditorMessage) = effectIfAlive(GeneralEditorEffect.Message(message))

        private suspend fun updateIfAlive(event: GeneralEditorEvent) {
            if (viewModelScope.isActive && gate.isCurrentGeneration(generation)) dispatchEvent(event)
        }

        private suspend fun effectIfAlive(effect: GeneralEditorEffect) {
            if (viewModelScope.isActive && gate.isCurrentGeneration(generation)) dispatchEffect(effect)
        }

        private fun retainImages(form: GeneralStoryForm) {
            form.localImages().forEach { image -> image.localPath?.let { imagesToRelease[it] = image } }
        }

        override fun onCleared() {
            super.onCleared()
            val candidates = imagesToRelease.values.toList()
            writeScope.launch {
                saveJob?.join()
                writeJob?.join()
                // 서버 초안의 미리보기는 다시 열 때 서버 URL로 받으므로 기기 안 저장본이 남은 경우만 파일을 둔다.
                val retained =
                    if (accepted?.recorded == true) {
                        emptySet()
                    } else {
                        draft?.localImagePaths.orEmpty()
                    }
                candidates.filterNot { it.localPath in retained }.forEach { repository.discardImage(it) }
            }
        }
    }

internal fun GeneralStoryForm.localImages(): List<GeneralStoryImage> =
    (listOfNotNull(cover) + supporting.mapNotNull { it.image }).filter { it.localPath != null }

/**
 * 서버가 접수한 제출본. 초안에서 등록하면 접수 사실을 기기에 남겨야 다시 열 때 같은 제출본을 이어 보므로,
 * 남기기 전에 받은 검수 결과와 시간 초과 뒤 닫기는 남긴 뒤로 미룬다.
 */
private data class GeneralAcceptance(
    val submissionId: String,
    val record: Record = Record.Done,
    /** 화면이 결과를 기다리는 검수 회차의 시작 시각. 결과나 시간 초과를 받으면 비워 다시 조회하지 않는다. */
    val reviewStartedAt: Long? = null,
) {
    val recorded: Boolean get() = record == Record.Done

    sealed interface Record {
        data object Done : Record

        data class Pending(
            val heldResult: GeneralStoryEditor? = null,
            val closeWhenRecorded: Boolean = false,
        ) : Record
    }
}

/** [unchangedFrom]과 같은 폼은 저장할 것이 없다고 본다. */
internal fun canSaveGeneralDraft(
    state: GeneralEditorState,
    acceptedId: String?,
    unchangedFrom: GeneralStoryForm? = null,
): Boolean {
    if (acceptedId != null || !state.inputsEnabled) return false
    if (state.uploading.isNotEmpty()) return false
    return state.form.hasInput && state.form != unchangedFrom
}

internal fun isUncertainGeneralSubmission(error: DomainError): Boolean =
    error == DomainError.Network ||
        error == DomainError.Serialization ||
        error.serverStatus()?.let { it >= HttpStatus.INTERNAL_SERVER_ERROR } == true

private const val WRITE_TIMEOUT_MS = 90_000L
private const val DRAFT_SAVE_LOCK_MS = 2_000L
private const val ACCEPTANCE_WRITE_ATTEMPTS = 3
private const val ACCEPTANCE_RETRY_MS = 1_000L
