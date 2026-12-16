package app.manyak.studio.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.entity.PendingCreationStage
import app.manyak.analytics.entity.ReportSource
import app.manyak.analytics.entity.StoryListSection
import app.manyak.analytics.presentation.toAnalyticsEvent
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.story.CreateTutorialProgress
import app.manyak.common.domain.story.CreationProgressAccess
import app.manyak.common.entity.story.CompletionFailure
import app.manyak.common.entity.story.CompletionRequestStatus
import app.manyak.common.entity.story.CompletionRequestSummary
import app.manyak.common.entity.story.CreateTutorialStage
import app.manyak.common.entity.story.CreationProgressSummary
import app.manyak.common.entity.story.CreationResumePoint
import app.manyak.common.entity.story.CreationStage
import app.manyak.common.entity.story.StorySummary
import app.manyak.common.presentation.mvi.MviViewModel
import app.manyak.common.presentation.story.CreateTutorialController
import app.manyak.report.domain.ReportRepository
import app.manyak.report.presentation.StoryReportAction
import app.manyak.report.presentation.StoryReportChange
import app.manyak.report.presentation.StoryReportController
import app.manyak.report.presentation.StoryReportUiState
import app.manyak.report.presentation.reduceReport
import app.manyak.studio.domain.StudioRepository
import app.manyak.studio.entity.StorySubmission
import app.manyak.studio.entity.SubmissionStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 옵션·삭제 확인의 대상이 되는 카드. 완성 중 요청은 옵션이 없어 여기 오지 않는다. */
sealed interface StudioCard {
    data class Submission(
        val submission: StorySubmission,
    ) : StudioCard

    data class Story(
        val story: StorySummary,
    ) : StudioCard

    /** 편집 중 초안. [onServer]는 같은 ID 의 기기 안 카드와 따로 보이는 서버 간편 제작 초안이다. */
    data class Draft(
        val draftId: String,
        val onServer: Boolean = false,
    ) : StudioCard
}

data class StudioUiState(
    val isLoading: Boolean = true,
    val stories: List<StorySummary> = emptyList(),
    /** 화면에 그리는 검수 제출본. 조회에 실패하면 비우고, 검토 중 폴링은 [SubmissionSync]가 따로 이어 간다. */
    val submissions: List<StorySubmission> = emptyList(),
    val loadFailed: Boolean = false,
    /** 목록을 그린 채로 다시 읽는 중. 골격이 아니라 당김 표시자가 이 상태를 말한다. */
    val isRefreshing: Boolean = false,
    /** 편집 중 초안. 처음 임시 저장 최신순이며 레코드 존재만 확인하고 서버 조회는 하지 않는다. */
    val drafts: List<CreationProgressSummary> = emptyList(),
    /** 처음 임시 저장 최신순 완성 요청. 완료된 요청은 목록에 같은 스토리가 실리면 사라진다. */
    val completionRequests: List<CompletionRequestSummary> = emptyList(),
    /** 서버 초안 목록을 처음으로 한 번 받아 봤는지(실패 포함). */
    val draftsReady: Boolean = false,
    /** 검수 제출본 목록을 처음으로 한 번 받아 봤는지(실패 포함). */
    val submissionsReady: Boolean = false,
    /** 더보기·길게 누르기로 옵션 시트를 연 카드. null 이면 시트가 없다. */
    val optionsTarget: StudioCard? = null,
    /** 삭제 확인을 묻는 대상. null 이면 다이얼로그가 없다. */
    val deleteTarget: StudioCard? = null,
    val isDeleting: Boolean = false,
    /** 신고 시트. 대상은 옵션 시트를 연 카드다. */
    val report: StoryReportUiState = StoryReportUiState(),
    /** 신고 시트가 열려 있는 동안의 대상. 옵션 시트가 닫혀도 신고가 어느 스토리인지 남아야 한다. */
    val reportStoryId: String? = null,
) {
    val showCreateFab: Boolean get() = hasProgressCards || (!isListLoading && !loadFailed)

    /**
     * 첫 조회 중. 내 스토리, 만들고 있는 스토리, 검수 제출본이 모두 준비될 때까지 한 스켈레톤으로 덮어 카드가 따로 끼어들어
     * 목록이 밀리지 않게 한다. 완성 중 카드는 기기 안 요청이라 바로 보인다.
     */
    val isListLoading: Boolean get() = isLoading || !draftsReady || !submissionsReady

    /** 서버 스토리 목록이 비어도 초안, 제출본, 완성 요청은 목록에 유지한다. */
    val hasProgressCards: Boolean get() = hasLocalCards || submissions.isNotEmpty()

    val hasLocalCards: Boolean get() = drafts.isNotEmpty() || completionRequests.isNotEmpty()

    /** 완성 중 카드가 보이고 안내를 가릴 시트와 다이얼로그가 없을 때만 첫 진입 안내의 마지막 단계를 받는다. */
    val tutorialScreen: CreateTutorialStage?
        get() =
            CreateTutorialStage.COMPLETING.takeIf {
                completionRequests.any { it.status == CompletionRequestStatus.PENDING } &&
                    optionsTarget == null &&
                    deleteTarget == null &&
                    !report.isSheetOpen
            }
}

sealed interface StudioIntent {
    /** 선택한 카드의 편집 화면으로 간다. */
    sealed interface Edit : StudioIntent

    /** 카드 옵션 시트와 그 뒤의 삭제 확인, 신고. */
    sealed interface CardAction : StudioIntent

    /** 제작 퍼널 진입(FAB). 초안이 있어도 묻지 않고 새 초안으로 시작한다. */
    data object CreateStory : StudioIntent

    data object EditStory : Edit

    data class EditSubmission(
        val submissionId: String,
    ) : Edit

    /** 초안 카드의 "이어서 만들기". */
    data class ResumeCreation(
        val draftId: String,
        val onServer: Boolean = false,
    ) : StudioIntent

    /** 화면이 다시 보였다. 떠난 사이 바뀐 목록과 요청 상태를 서버와 맞춘다. */
    data object ScreenShown : StudioIntent

    /** 목록 조회 실패 화면의 다시 시도. */
    data object Retry : StudioIntent

    /** 목록을 당겨서 새로고침. */
    data object Refresh : StudioIntent

    /** 카드 더보기·길게 누르기 — 옵션 시트를 연다. */
    data class OpenCardOptions(
        val card: StudioCard,
    ) : CardAction

    data object CloseCardOptions : CardAction

    /** 옵션 시트의 "삭제하기" — 바로 지우지 않고 확인을 묻는다. */
    data object RequestDelete : CardAction

    /** 옵션 시트의 "신고하기" 이후 신고 시트 안의 동작. */
    data class Report(
        val action: StoryReportAction,
    ) : CardAction

    data object ConfirmDelete : CardAction

    data object DismissDeleteDialog : CardAction
}

sealed interface StudioEvent {
    /** 검수 제출본 목록의 변화. [SubmissionSync]만 낸다. */
    sealed interface SubmissionChange : StudioEvent

    /** 카드 옵션 시트에서 갈라지는 신고와 삭제의 변화. */
    sealed interface CardChange : StudioEvent

    data class SubmissionsLoaded(
        val submissions: List<StorySubmission>,
    ) : SubmissionChange

    data object SubmissionsLoadFailed : SubmissionChange

    data class SubmissionDeleted(
        val submissionId: String,
    ) : SubmissionChange

    data object LoadStarted : StudioEvent

    data object RefreshStarted : StudioEvent

    data class StoriesLoaded(
        val stories: List<StorySummary>,
    ) : StudioEvent

    data object LoadFailed : StudioEvent

    data object RefreshFailed : StudioEvent

    data class OptionsTargetChanged(
        val card: StudioCard?,
    ) : CardChange

    data class DeleteRequested(
        val card: StudioCard,
    ) : CardChange

    data class ReportTargetChanged(
        val storyId: String?,
    ) : CardChange

    data class Report(
        val change: StoryReportChange,
    ) : CardChange

    data object DeleteDialogDismissed : CardChange

    data object DeleteStarted : CardChange

    data class StoryDeleteSucceeded(
        val storyId: String,
    ) : CardChange

    /** 로컬 카드 삭제 완료. 카드 자체는 저장소 흐름이 지운다. */
    data object LocalDeleteFinished : CardChange

    data object DeleteFailed : CardChange

    data class DraftsChanged(
        val drafts: List<CreationProgressSummary>,
    ) : StudioEvent

    data class CompletionRequestsChanged(
        val requests: List<CompletionRequestSummary>,
    ) : StudioEvent

    /** 서버 초안 목록 조회가 끝났다(실패 포함). */
    data object DraftsRefreshed : StudioEvent
}

sealed interface StudioEffect {
    data object ShowSubmissionCanceled : StudioEffect

    data object ShowSubmissionCancelFailed : StudioEffect

    /** 새 스토리의 제작 방식 선택으로 진입한다. */
    data object NavigateToCreate : StudioEffect

    /** 만들고 있는 스토리 카드가 가득 차 새로 만들지 않는다. */
    data object ShowDraftLimit : StudioEffect

    /** 완성에 실패한 요청이 추가 정보 단계 초안으로 되돌아왔다. */
    data class ShowCompletionFailed(
        val failure: CompletionFailure,
    ) : StudioEffect

    data class NavigateToEdit(
        val storyId: String,
    ) : StudioEffect

    data class NavigateToSubmission(
        val submissionId: String,
    ) : StudioEffect

    /** 재개 진입 — 그 초안의 레코드 단계까지 퍼널 백스택을 쌓는다. */
    data class NavigateToResume(
        val draftId: String,
        val resumePoint: CreationResumePoint,
        val onServer: Boolean = false,
    ) : StudioEffect

    data object ShowStoryDeleted : StudioEffect

    data object ShowStoryDeleteFailed : StudioEffect

    data object ShowRefreshFailed : StudioEffect

    data object ShowReportSubmitted : StudioEffect

    data object ShowReportFailed : StudioEffect
}

/**
 * 제작 탭. 내가 만든 스토리 목록을 화면이 보일 때마다 조회하고, 편집 초안들과 완성 요청을 구독한다.
 * 검수 제출본의 조회와 삭제는 [SubmissionSync], 완료된 완성 요청의 정리는 [CompletionRequestCleanup]이 맡고,
 * 목록과 초안, 카드 옵션, 삭제, 신고의 조정이 여기 남아 함수 수 상한을 넘긴다.
 *
 * 목록은 서버가 소유하고 제작 완료로 늘어나므로, 화면을 떠났다 돌아오면 다시 읽어 맞춘다. 이미 그릴
 * 목록이 있는 갱신은 골격 없이 조용히 바꿔 끼우고 실패해도 보고 있던 목록을 지우지 않는다. 같은
 * 시점에 완성 요청의 서버 상태도 조회해, 완료된 요청은 목록에 실린 실제 스토리 카드로 바뀐다.
 *
 * 목록을 보는 중에도 서버와 맞출 수 있게 당겨서 새로고침을 둔다. 화면 복귀 갱신과 달리 사용자가
 * 명시적으로 요청한 것이라 실패를 조용히 넘기지 않고 토스트로 알린다. 검토 중인 제출본과 완성 요청은 화면이 보이는 동안만 주기적으로 조회한다.
 */
@Suppress("TooManyFunctions")
@HiltViewModel
class StudioViewModel
    @Inject
    constructor(
        private val creationProgress: CreationProgressAccess,
        private val storyRepository: StudioRepository,
        private val analytics: Analytics,
        reportRepository: ReportRepository,
        tutorialProgress: CreateTutorialProgress,
    ) : MviViewModel<StudioIntent, StudioUiState, StudioEvent, StudioEffect>(StudioUiState()) {
        private var loadJob: Job? = null
        private var deleteJob: Job? = null
        private var requestRefreshJob: Job? = null
        private var draftRefreshJob: Job? = null
        private var reloadStoriesAfterCurrent = false

        /** 초안 카드별로 보여 준 레코드 단계. 같은 레코드가 다시 흘러와도 노출을 두 번 세지 않는다. */
        private val shownDraftStages = mutableMapOf<String, PendingCreationStage>()

        private val submissionSync =
            SubmissionSync(
                scope = viewModelScope,
                repository = storyRepository,
                emit = ::dispatchEvent,
                reloadStories = { load(LoadKind.Silent, ensureFresh = true) },
            )

        private val requestCleanup =
            CompletionRequestCleanup(
                scope = viewModelScope,
                creationProgress = creationProgress,
                reloadStories = { load(LoadKind.Silent) },
            )

        /** 신고 절차는 상세·채팅방과 같아 공유 신고 컨트롤러가 소유한다. */
        private val report =
            StoryReportController(
                scope = viewModelScope,
                repository = reportRepository,
                analytics = analytics,
                source = ReportSource.STUDIO,
                emit = { change -> dispatchEvent(StudioEvent.Report(change)) },
                notify = { submitted ->
                    dispatchEffect(
                        if (submitted) StudioEffect.ShowReportSubmitted else StudioEffect.ShowReportFailed,
                    )
                },
            )

        /** 간편 제작 첫 진입 안내의 마지막 단계. 화면이 보이는 동안 몰고 버튼을 받는다. */
        val tutorial =
            CreateTutorialController(
                scope = viewModelScope,
                progress = tutorialProgress,
                screen = uiState.map { it.tutorialScreen },
                report = { analytics.track(it.toAnalyticsEvent()) },
            )

        init {
            analytics.track(AnalyticsEvent.StoryListViewed(StoryListSection.CREATED))
            viewModelScope.launch {
                creationProgress.drafts.collect { drafts ->
                    drafts.forEach { draft ->
                        val stage = draft.toStage() ?: return@forEach
                        if (shownDraftStages.put(draft.draftId, stage) != stage) {
                            analytics.track(AnalyticsEvent.ContinueBannerShown(stage))
                        }
                    }
                    shownDraftStages.keys.retainAll(drafts.mapTo(mutableSetOf()) { it.draftId })
                    dispatchEvent(StudioEvent.DraftsChanged(drafts))
                }
            }
            viewModelScope.launch {
                creationProgress.completionFailures.collect { dispatchEffect(StudioEffect.ShowCompletionFailed(it)) }
            }
            viewModelScope.launch {
                creationProgress.completionRequests.collect { requests ->
                    dispatchEvent(StudioEvent.CompletionRequestsChanged(requests))
                    requestCleanup.reconcile(requests, uiState.value.stories)
                }
            }
        }

        /**
         * 완성 중 카드가 있는 동안만 요청 상태를 주기적으로 조회한다. 화면이 STARTED 인 동안 수집해
         * 탭을 벗어나면 멈추고, 미확정 요청이 없어지면 다음 주기를 예약하지 않는다.
         */
        suspend fun drivePendingCompletionPolling() =
            pollWhile(
                uiState.map { state -> state.completionRequests.any { it.status == CompletionRequestStatus.PENDING } },
            ) { creationProgress.refreshCompletionRequests() }

        /** 폴링 호출자가 화면 수명을 소유하므로 화면을 떠나면 진행 중인 조회까지 취소된다. */
        suspend fun drivePendingSubmissionPolling() =
            coroutineScope {
                launch {
                    creationProgress.submissionChanges.collect {
                        submissionSync.requestRefresh()
                        load(LoadKind.Silent, ensureFresh = true)
                    }
                }
                pollWhile(submissionSync.hasPending) { submissionSync.refresh() }
            }

        /** [active]가 참인 동안 주기마다 [poll]을 부르고, 거짓이 되면 다음 주기를 예약하지 않는다. */
        private suspend fun pollWhile(
            active: Flow<Boolean>,
            poll: suspend () -> Unit,
        ) {
            active.distinctUntilChanged().collectLatest { on ->
                while (on) {
                    delay(PENDING_POLL_INTERVAL_MS)
                    poll()
                }
            }
        }

        override suspend fun handleIntent(intent: StudioIntent) {
            val state = uiState.value
            when (intent) {
                // 이미 그릴 목록이 있으면 갱신이 보이지 않아야 한다 — 골격이 다시 깔리면 복귀가 재진입처럼 보인다.
                StudioIntent.ScreenShown -> {
                    refreshRequests()
                    submissionSync.requestRefresh()
                    load(if (state.stories.isEmpty()) LoadKind.Blocking else LoadKind.Silent, ensureFresh = true)
                }

                StudioIntent.Retry -> {
                    refreshRequests()
                    submissionSync.requestRefresh()
                    load(LoadKind.Blocking)
                }

                StudioIntent.Refresh -> {
                    refreshRequests()
                    submissionSync.requestRefresh()
                    load(LoadKind.Refresh)
                }

                is StudioIntent.CardAction -> handleCardIntent(intent, state)

                // 초안은 여러 개를 둘 수 있어 새 제작 전에 묻지 않는다. 이어 만들기는 초안 카드가 맡는다.
                // 카드가 상한이면 새 제작의 첫 저장에 서버 자리가 없어 들어가지 않는다. 서버 목록을 받지 못했으면 보이는 카드만 센다.
                StudioIntent.CreateStory -> {
                    val full = state.drafts.size >= DRAFT_CARD_LIMIT
                    dispatchEffect(if (full) StudioEffect.ShowDraftLimit else StudioEffect.NavigateToCreate)
                }

                is StudioIntent.Edit -> editSelectedCard(intent, state)

                is StudioIntent.ResumeCreation ->
                    state.drafts
                        .firstOrNull { it.draftId == intent.draftId && it.onServer == intent.onServer }
                        ?.let { draft ->
                            draft.toStage()?.let { analytics.track(AnalyticsEvent.ContinueBannerClicked(it)) }
                            dispatchEffect(
                                StudioEffect.NavigateToResume(draft.draftId, draft.resumePoint, draft.onServer),
                            )
                        }
            }
        }

        private suspend fun editSelectedCard(
            intent: StudioIntent.Edit,
            state: StudioUiState,
        ) {
            when (intent) {
                StudioIntent.EditStory ->
                    (state.optionsTarget as? StudioCard.Story)?.let {
                        dispatchEvent(StudioEvent.OptionsTargetChanged(null))
                        dispatchEffect(StudioEffect.NavigateToEdit(it.story.id))
                    }

                is StudioIntent.EditSubmission ->
                    state.submissions
                        .firstOrNull {
                            it.id == intent.submissionId && it.status != SubmissionStatus.PENDING
                        }?.let {
                            analytics.track(
                                AnalyticsEvent.SubmissionCardClicked(it.id, it.status.name.lowercase(), "edit"),
                            )
                            dispatchEvent(StudioEvent.OptionsTargetChanged(null))
                            dispatchEffect(StudioEffect.NavigateToSubmission(it.id))
                        }
            }
        }

        /** 카드 옵션 시트의 신고와 삭제를 처리한다. */
        private suspend fun handleCardIntent(
            intent: StudioIntent.CardAction,
            state: StudioUiState,
        ) {
            when (intent) {
                is StudioIntent.OpenCardOptions -> {
                    (intent.card as? StudioCard.Story)?.let {
                        analytics.track(
                            AnalyticsEvent.StoryOptionsOpened(it.story.id),
                        )
                    }
                    dispatchEvent(StudioEvent.OptionsTargetChanged(intent.card))
                }

                StudioIntent.CloseCardOptions -> dispatchEvent(StudioEvent.OptionsTargetChanged(null))

                // 삭제하기는 시트를 닫고 확인을 묻는다 — 시트 위에 다이얼로그가 겹치지 않는다.
                StudioIntent.RequestDelete ->
                    state.optionsTarget?.let { card ->
                        (card as? StudioCard.Submission)?.submission?.let { submission ->
                            analytics.track(
                                AnalyticsEvent.SubmissionCardClicked(
                                    submissionId = submission.id,
                                    status = submission.status.name.lowercase(),
                                    action = if (submission.status == SubmissionStatus.PENDING) "cancel" else "delete",
                                ),
                            )
                        }
                        dispatchEvent(StudioEvent.OptionsTargetChanged(null))
                        dispatchEvent(StudioEvent.DeleteRequested(card))
                    }

                StudioIntent.ConfirmDelete -> confirmDelete(state.deleteTarget)

                StudioIntent.DismissDeleteDialog -> dismissDeleteDialog()

                is StudioIntent.Report -> handleReport(intent.action, state)
            }
        }

        /**
         * 신고 대상은 옵션 시트를 연 스토리 카드다. 열 때 대상을 따로 적어 두는 이유는 옵션 시트가 닫힌
         * 뒤에도 신고 시트가 어느 스토리를 보내는지 알아야 해서다.
         */
        private suspend fun handleReport(
            action: StoryReportAction,
            state: StudioUiState,
        ) {
            val storyId =
                if (action == StoryReportAction.Open) {
                    val target = (state.optionsTarget as? StudioCard.Story)?.story?.id ?: return
                    dispatchEvent(StudioEvent.OptionsTargetChanged(null))
                    dispatchEvent(StudioEvent.ReportTargetChanged(target))
                    target
                } else {
                    state.reportStoryId
                }
            report.handle(action, storyId, state.report)
        }

        private fun load(
            kind: LoadKind,
            ensureFresh: Boolean = false,
        ) {
            // 명시적 요청인 새로고침은 진행 중인 조회를 기다리지 않고 취소한 뒤 시작한다.
            if (kind == LoadKind.Refresh) {
                loadJob?.cancel()
            } else if (loadJob?.isActive == true) {
                if (ensureFresh) reloadStoriesAfterCurrent = true
                return
            }
            reloadStoriesAfterCurrent = false
            loadJob =
                viewModelScope.launch {
                    when (kind) {
                        LoadKind.Blocking -> dispatchEvent(StudioEvent.LoadStarted)
                        LoadKind.Refresh -> dispatchEvent(StudioEvent.RefreshStarted)
                        LoadKind.Silent -> Unit
                    }
                    when (val result = storyRepository.myStories()) {
                        is DomainResult.Success -> {
                            dispatchEvent(StudioEvent.StoriesLoaded(result.value))
                            requestCleanup.reconcile(uiState.value.completionRequests, result.value)
                        }

                        is DomainResult.Failure -> reportLoadFailure(kind)
                    }
                    loadJob = null
                    if (reloadStoriesAfterCurrent) load(LoadKind.Silent)
                }
        }

        /** 요청 상태와 서버 초안 조회는 목록 조회와 나란히 돈다. 이미 도는 조회가 있으면 겹쳐 시작하지 않는다. */
        private fun refreshRequests() {
            if (draftRefreshJob?.isActive != true) {
                draftRefreshJob =
                    viewModelScope.launch {
                        creationProgress.refreshDrafts()
                        dispatchEvent(StudioEvent.DraftsRefreshed)
                    }
            }
            if (requestRefreshJob?.isActive == true) return
            requestRefreshJob = viewModelScope.launch { creationProgress.refreshCompletionRequests() }
        }

        private suspend fun reportLoadFailure(kind: LoadKind) {
            when (kind) {
                LoadKind.Blocking -> {
                    analytics.track(AnalyticsEvent.StoryListLoadErrorShown(StoryListSection.CREATED))
                    dispatchEvent(StudioEvent.LoadFailed)
                }

                LoadKind.Refresh -> {
                    dispatchEvent(StudioEvent.RefreshFailed)
                    dispatchEffect(StudioEffect.ShowRefreshFailed)
                }

                LoadKind.Silent -> Unit
            }
        }

        /** 다이얼로그가 이미 닫힌 뒤 확인이 도착하면 대상이 없다. */
        private fun confirmDelete(target: StudioCard?) {
            if (target != null) delete(target)
        }

        /** 삭제가 진행 중이면 닫지 않는다 — 결과가 정해진 뒤 상태 전이가 닫는다. */
        private suspend fun dismissDeleteDialog() {
            if (deleteJob?.isActive != true) dispatchEvent(StudioEvent.DeleteDialogDismissed)
        }

        private fun delete(target: StudioCard) {
            if (deleteJob?.isActive == true) return
            deleteJob =
                viewModelScope.launch {
                    dispatchEvent(StudioEvent.DeleteStarted)
                    when (target) {
                        is StudioCard.Story -> deleteStory(target.story)

                        is StudioCard.Submission -> deleteSubmission(target.submission)

                        // 실패하면 카드와 입력이 그대로 남는다.
                        is StudioCard.Draft ->
                            finishLocalDelete(
                                creationProgress.discard(target.draftId, target.onServer),
                            )
                    }
                }
        }

        private suspend fun deleteSubmission(submission: StorySubmission) {
            val pending = submission.status == SubmissionStatus.PENDING
            if (submissionSync.delete(submission.id)) {
                if (pending) dispatchEffect(StudioEffect.ShowSubmissionCanceled)
                load(LoadKind.Silent, ensureFresh = true)
            } else {
                dispatchEvent(StudioEvent.DeleteFailed)
                dispatchEffect(
                    if (pending) StudioEffect.ShowSubmissionCancelFailed else StudioEffect.ShowStoryDeleteFailed,
                )
            }
            // 확인 중 승인되면 DELETE가 409다. 성공 여부와 무관하게 서버 결과로 카드를 맞춘다.
            submissionSync.requestRefresh()
        }

        private suspend fun deleteStory(story: StorySummary) {
            when (storyRepository.deleteStory(story.id)) {
                is DomainResult.Success -> {
                    analytics.track(AnalyticsEvent.StoryListStoryDeleted(story.id))
                    dispatchEvent(StudioEvent.StoryDeleteSucceeded(story.id))
                    dispatchEffect(StudioEffect.ShowStoryDeleted)
                }

                is DomainResult.Failure -> {
                    dispatchEvent(StudioEvent.DeleteFailed)
                    dispatchEffect(StudioEffect.ShowStoryDeleteFailed)
                }
            }
        }

        private suspend fun finishLocalDelete(deleted: Boolean) {
            if (deleted) {
                dispatchEvent(StudioEvent.LocalDeleteFinished)
            } else {
                dispatchEvent(StudioEvent.DeleteFailed)
                dispatchEffect(StudioEffect.ShowStoryDeleteFailed)
            }
        }

        override fun reduce(
            state: StudioUiState,
            event: StudioEvent,
        ): StudioUiState =
            when (event) {
                is StudioEvent.SubmissionChange -> reduceSubmissionEvent(state, event)

                StudioEvent.LoadStarted -> state.copy(isLoading = true, loadFailed = false, isRefreshing = false)

                StudioEvent.RefreshStarted -> state.copy(isRefreshing = true)

                is StudioEvent.StoriesLoaded ->
                    state.copy(
                        isLoading = false,
                        stories = event.stories,
                        loadFailed = false,
                        isRefreshing = false,
                    )

                StudioEvent.LoadFailed ->
                    state.copy(isLoading = false, stories = emptyList(), loadFailed = true, isRefreshing = false)

                // 새로고침 실패는 보고 있던 목록을 건드리지 않는다 — 알림은 토스트가 맡는다.
                StudioEvent.RefreshFailed -> state.copy(isRefreshing = false)

                is StudioEvent.CardChange -> reduceCardEvent(state, event)

                is StudioEvent.DraftsChanged -> {
                    // 시트·다이얼로그가 열린 사이 그 초안이 사라졌으면 물을 대상도 없다.
                    val drafts = event.drafts.mapTo(mutableSetOf()) { StudioCard.Draft(it.draftId, it.onServer) }

                    fun StudioCard?.isGone() = this is StudioCard.Draft && this !in drafts
                    state.copy(
                        drafts = event.drafts,
                        optionsTarget = state.optionsTarget.takeUnless { it.isGone() },
                        deleteTarget = state.deleteTarget.takeUnless { it.isGone() },
                    )
                }

                is StudioEvent.CompletionRequestsChanged -> state.copy(completionRequests = event.requests)

                StudioEvent.DraftsRefreshed -> state.copy(draftsReady = true)
            }
    }

private fun StudioUiState.withSubmissions(items: List<StorySubmission>): StudioUiState {
    fun StudioCard?.updated(): StudioCard? =
        if (this is StudioCard.Submission) {
            items.firstOrNull { it.id == submission.id }?.let(StudioCard::Submission)
        } else {
            this
        }
    return copy(
        submissions = items,
        optionsTarget = optionsTarget.updated(),
        deleteTarget = if (isDeleting) deleteTarget else deleteTarget.updated(),
    )
}

/** 검수 제출본 목록의 상태 전이. 첫 조회는 실패해도 준비된 것으로 본다. */
private fun reduceSubmissionEvent(
    state: StudioUiState,
    event: StudioEvent.SubmissionChange,
): StudioUiState =
    when (event) {
        is StudioEvent.SubmissionsLoaded -> state.withSubmissions(event.submissions).copy(submissionsReady = true)

        StudioEvent.SubmissionsLoadFailed ->
            state.copy(
                submissionsReady = true,
                submissions = emptyList(),
                optionsTarget = state.optionsTarget.takeUnless { it is StudioCard.Submission },
            )

        is StudioEvent.SubmissionDeleted ->
            state
                .copy(isDeleting = false, deleteTarget = null)
                .withSubmissions(state.submissions.filterNot { it.id == event.submissionId })
    }

/** 카드 옵션 시트에서 갈라지는 상태 전이 — 신고와 삭제. 순수 함수라 [MviViewModel.reduce] 와 같은 규칙을 따른다. */
private fun reduceCardEvent(
    state: StudioUiState,
    event: StudioEvent.CardChange,
): StudioUiState =
    when (event) {
        is StudioEvent.OptionsTargetChanged -> state.copy(optionsTarget = event.card)

        is StudioEvent.DeleteRequested -> state.copy(deleteTarget = event.card)

        is StudioEvent.ReportTargetChanged -> state.copy(reportStoryId = event.storyId)

        is StudioEvent.Report -> {
            val report = state.report.reduceReport(event.change)
            // 시트가 닫히면 대상도 함께 지운다 — 다음 신고가 지난 대상으로 나가면 안 된다.
            state.copy(report = report, reportStoryId = state.reportStoryId.takeIf { report.isSheetOpen })
        }

        StudioEvent.DeleteDialogDismissed -> state.copy(deleteTarget = null)

        StudioEvent.DeleteStarted -> state.copy(isDeleting = true)

        // 서버 재조회 대신 로컬 제거로 목록을 맞춘다 — 서버가 지운 것을 다시 물을 이유가 없다.
        is StudioEvent.StoryDeleteSucceeded ->
            state.copy(
                isDeleting = false,
                deleteTarget = null,
                stories = state.stories.filterNot { story -> story.id == event.storyId },
            )

        StudioEvent.LocalDeleteFinished -> state.copy(isDeleting = false, deleteTarget = null)

        StudioEvent.DeleteFailed -> state.copy(isDeleting = false, deleteTarget = null)
    }

/** 만들고 있는 스토리 카드 상한. 서버 초안 상한(회원당 5개)과 같고, 서버 초안 하나는 카드 많아야 한 장이다. */
private const val DRAFT_CARD_LIMIT = 5

/** 완성 중 카드가 보이는 동안의 요청 상태 조회 간격. 완성은 보통 1~4분 걸려 더 촘촘할 이유가 없다. */
private const val PENDING_POLL_INTERVAL_MS = 5_000L

/** 목록 조회를 부른 자리. 진행을 어떻게 보이고 실패를 어떻게 알릴지가 여기서 갈린다. */
private enum class LoadKind {
    /** 첫 조회·재시도. 골격을 깔고 실패하면 재시도 화면으로 바꾼다. */
    Blocking,

    /** 화면 복귀. 보고 있던 목록을 건드리지 않고, 실패해도 아무것도 알리지 않는다. */
    Silent,

    /** 당겨서 새로고침. 당김 표시자로 진행을 알리고 실패는 토스트로 알린다. */
    Refresh,
}

/** 카탈로그의 `stage` 값. 웹의 진행 레코드 단계 이름과 맞춘다. */
private fun CreationProgressSummary.toStage(): PendingCreationStage? =
    when (stage) {
        CreationStage.GENERAL_DRAFT -> null
        CreationStage.KEYWORD_DRAFT -> PendingCreationStage.KEYWORD_DRAFT
        CreationStage.STORYLINE_GENERATION -> PendingCreationStage.STORYLINE_GENERATION
        CreationStage.STORY_DRAFT -> PendingCreationStage.STORY_DRAFT
    }
