package app.manyak.create.additionalinfo.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.entity.CompletionStage
import app.manyak.analytics.entity.CreateStep
import app.manyak.analytics.entity.CreditShortageTrigger
import app.manyak.analytics.presentation.toAnalyticsEvent
import app.manyak.common.domain.credit.AttendanceClaimer
import app.manyak.common.domain.credit.CreditPolicyRepository
import app.manyak.common.domain.credit.TrialsRepository
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.story.CreateTutorialProgress
import app.manyak.common.domain.user.UserProfileRepository
import app.manyak.common.entity.credit.CreditPolicy
import app.manyak.common.entity.credit.Trials
import app.manyak.common.entity.story.CreateTutorialStage
import app.manyak.common.entity.story.StoryVisibility
import app.manyak.common.entity.user.UserProfile
import app.manyak.common.presentation.credit.AttendanceOutcome
import app.manyak.common.presentation.credit.CreditShortageController
import app.manyak.common.presentation.credit.CreditShortageUiState
import app.manyak.common.presentation.mvi.MviViewModel
import app.manyak.common.presentation.story.CreateTutorialController
import app.manyak.create.domain.StoryCreationRepository
import app.manyak.create.entity.ArtStyle
import app.manyak.create.entity.StoryCompletionCommand
import app.manyak.create.presentation.state.FunnelEntryOutcome
import app.manyak.create.presentation.state.FunnelExitWarning
import app.manyak.create.presentation.state.StorylineGenerationState
import app.manyak.create.presentation.state.StorylineGenerationStore
import app.manyak.create.presentation.state.resultOrNull
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.UUID

/** [id]는 서버 ID가 아닌 화면 로컬 식별자다. 입력 삭제·변경의 대상 지정에 쓴다. */
data class AdditionalInfoInput(
    val id: Long,
    val value: String = "",
)

/** 화면이 그릴 스토리라인 본문과 추천 추가 정보. 생성 결과 순번대로 담긴다. */
data class AdditionalInfoStoryline(
    /** 완성 요청에 싣는 스토리라인 서버 ID. */
    val id: Long,
    val text: String,
    val recommendedInfos: List<String>,
)

data class CreateAdditionalInfoUiState(
    /**
     * 스토어가 비어 있어 진행 레코드 복원을 기다리는 중. 어떤 스토리라인을 골랐고 무엇을 입력해
     * 뒀는지 아직 모르므로 아무것도 그리지 않는다 — 재개 진입에서 빈 입력 화면이 스쳐 지나가지
     * 않게 한다.
     */
    val isRestoring: Boolean = false,
    /** 서버 초안을 읽지 못해 진입 판정이 끝나지 않았다. 다시 시도를 그린다. */
    val entryFailed: Boolean = false,
    /** 완성 요청에 싣는 간편 제작 진행 ID. 복원 전 잠깐을 제외하면 항상 있다. */
    val simpleCreationId: Long? = null,
    /** 생성 결과 스냅숏. 이 화면에 머무는 동안 재생성은 일어나지 않는다. */
    val storylines: List<AdditionalInfoStoryline> = emptyList(),
    /** 선택한 추천 추가 정보 텍스트. 완성 요청에 자유 텍스트보다 앞서 실린다. */
    val selectedRecommendations: Set<String> = emptySet(),
    val additionalInfos: List<AdditionalInfoInput> =
        List(INITIAL_INPUT_COUNT) { index -> AdditionalInfoInput(id = index.toLong()) },
    val nextInputId: Long = INITIAL_INPUT_COUNT.toLong(),
    /** 제공 화풍 목록. 받기 전이거나 받지 못했으면 null 이다. */
    val artStyles: List<ArtStyle>? = null,
    val artStylesFailed: Boolean = false,
    /** 고른 화풍 code. 필수지만 처음에는 고르지 않은 상태로 둔다. */
    val selectedArtStyle: String? = null,
    /** 화풍을 고르지 않고 완성을 눌러 푸터에 선택 안내를 띄운 상태. 화풍을 고르면 내린다. */
    val showArtStyleRequired: Boolean = false,
    /** 공개 스위치. 일반 제작과 달리 켜진 채(공개) 시작한다. */
    val visibility: StoryVisibility = StoryVisibility.PUBLIC,
    /** 완성 요청을 영속하는 중. 연타를 요청 하나로 묶고, 성공하면 화면이 제작 탭으로 대체된다. */
    val isSubmitting: Boolean = false,
    /** 이탈을 막고 띄운 경고. */
    val exitWarning: FunnelExitWarning? = null,
    /** "다시 선택하기"가 추가 정보를 버린다고 알리는 중. */
    val showReselectWarningDialog: Boolean = false,
    /** 이프 부족 시트. 닫혀 있으면 null 이다. */
    val creditShortage: CreditShortageUiState? = null,
) {
    val canAddInput: Boolean get() = additionalInfos.size < INPUT_MAX_COUNT

    /** 버리면 아쉬운 추가 정보가 있는지. 빈 입력 칸만 있는 상태는 아니다. */
    val hasAdditionalInfo: Boolean
        get() = selectedRecommendations.isNotEmpty() || additionalInfos.any { it.value.isNotBlank() }

    /** 고른 스토리라인이 복원되고 안내를 가릴 시트, 다이얼로그, 완성 요청이 없을 때만 첫 진입 안내를 받는다. */
    val tutorialScreen: CreateTutorialStage?
        get() =
            CreateTutorialStage.ADDITIONAL_INFO.takeIf {
                !isRestoring &&
                    !entryFailed &&
                    storylines.isNotEmpty() &&
                    !isSubmitting &&
                    exitWarning == null &&
                    !showReselectWarningDialog &&
                    creditShortage == null
            }

    companion object {
        const val INITIAL_INPUT_COUNT: Int = 1
        const val INPUT_MAX_COUNT: Int = 10
        const val INPUT_MAX_LENGTH: Int = 100
    }
}

sealed interface CreateAdditionalInfoIntent {
    data class ToggleRecommendation(
        val text: String,
    ) : CreateAdditionalInfoIntent

    data object AddInput : CreateAdditionalInfoIntent

    data class RemoveInput(
        val inputId: Long,
    ) : CreateAdditionalInfoIntent

    data class ChangeInput(
        val inputId: Long,
        val value: String,
    ) : CreateAdditionalInfoIntent

    /** 화풍과 공개 범위 선택. 그대로 상태를 바꾸는 사건이 된다. */
    sealed interface CompletionOptionIntent : CreateAdditionalInfoIntent

    data class SelectArtStyle(
        val code: String,
    ) : CompletionOptionIntent

    data object RetryArtStyles : CreateAdditionalInfoIntent

    /** 공개 스위치. 켜면 공개, 끄면 비공개다. */
    data class ChangeVisibility(
        val isPublic: Boolean,
    ) : CompletionOptionIntent

    data class CompleteStory(
        val storylineIndex: Int,
    ) : CreateAdditionalInfoIntent

    /** 진입 판정과 임시 저장. */
    sealed interface DraftIntent : CreateAdditionalInfoIntent

    /** 헤더의 임시 저장 버튼. */
    data object SaveDraft : DraftIntent

    /** 앱 백그라운드 전환. 실패와 충돌을 알리지 않는다. */
    data object SaveDraftInBackground : DraftIntent

    /** 진입 판정 실패 화면의 다시 시도. */
    data object RetryEntry : DraftIntent

    /** 저장 충돌 확인의 응답. 저장하기는 지금 내용으로 덮어쓴다. */
    data class ResolveDraftConflict(
        val overwrite: Boolean,
    ) : DraftIntent

    sealed interface FunnelNavigation : CreateAdditionalInfoIntent

    /** 앱 바 닫기·디바이스 뒤로가기 — 퍼널 이탈. */
    data object LeaveFunnel : FunnelNavigation

    /** 이탈 경고의 "나가기"·"그만 만들기". */
    data object ConfirmLeaveFunnel : FunnelNavigation

    data object DismissExitWarning : FunnelNavigation

    /** 하단 "다시 선택하기" — 스토리라인 단계 복귀. */
    data object ReselectStoryline : FunnelNavigation

    /** 초기화 경고 다이얼로그의 "다시 선택하기". */
    data object ConfirmReselect : FunnelNavigation

    data object DismissReselectWarning : FunnelNavigation

    /** 이프 부족 시트의 버튼과 닫기. */
    sealed interface CreditShortage : CreateAdditionalInfoIntent

    data object CreditShortageCharge : CreditShortage

    data object CreditShortageAttendance : CreditShortage

    data object CreditShortageDismissed : CreditShortage
}

sealed interface CreateAdditionalInfoEvent {
    data class RecommendationToggled(
        val text: String,
    ) : CreateAdditionalInfoEvent

    data object InputAdded : CreateAdditionalInfoEvent

    data class InputRemoved(
        val inputId: Long,
    ) : CreateAdditionalInfoEvent

    data class InputChanged(
        val inputId: Long,
        val value: String,
    ) : CreateAdditionalInfoEvent

    /** 완성 옵션(화풍 목록과 선택, 공개 범위) 사건. 따로 묶어 reduce 한다. */
    sealed interface CompletionOptionEvent : CreateAdditionalInfoEvent

    data object ArtStylesRequested : CompletionOptionEvent

    data class ArtStylesLoaded(
        val artStyles: List<ArtStyle>,
    ) : CompletionOptionEvent

    data object ArtStylesFailed : CompletionOptionEvent

    data class ArtStyleSelected(
        val code: String,
    ) : CompletionOptionEvent

    data object ArtStyleRequired : CompletionOptionEvent

    data class VisibilityChanged(
        val visibility: StoryVisibility,
    ) : CompletionOptionEvent

    data object SubmissionStarted : CreateAdditionalInfoEvent

    data object SubmissionFailed : CreateAdditionalInfoEvent

    /** 프로세스 재시작·재개 진입 복원으로 생성 결과·입력 스냅숏이 늦게 도착했다. */
    data class SnapshotRestored(
        val snapshot: CreateAdditionalInfoUiState,
    ) : CreateAdditionalInfoEvent

    data class EntryFailedChanged(
        val failed: Boolean,
    ) : CreateAdditionalInfoEvent

    data class ExitWarningChanged(
        val warning: FunnelExitWarning?,
    ) : CreateAdditionalInfoEvent

    data class ReselectWarningVisibleChanged(
        val visible: Boolean,
    ) : CreateAdditionalInfoEvent

    data class CreditShortageChanged(
        val sheet: CreditShortageUiState?,
    ) : CreateAdditionalInfoEvent
}

sealed interface CreateAdditionalInfoEffect {
    /** 완성 요청을 영속했다 — 퍼널을 걷어내고 제작 탭으로 돌아간다. 서버 응답은 기다리지 않는다. */
    data object ReturnToStudioAfterSubmission : CreateAdditionalInfoEffect

    /** 요청을 영속하지 못했다. 입력은 그대로 남고 아무것도 전송되지 않았다. */
    data object ShowSubmissionFailure : CreateAdditionalInfoEffect

    /** 퍼널 이탈 확정. */
    data object ExitFunnel : CreateAdditionalInfoEffect

    /** "다시 선택하기" 확정 — 스토리라인 단계로 pop 한다. */
    data object NavigateBackToStoryline : CreateAdditionalInfoEffect

    /** 초안을 저장하고 퍼널을 떠났다. 퍼널을 걷어내고 이프 충전을 연다. 돌아와 퍼널을 다시 열지 않는다. */
    data object OpenCreditCharge : CreateAdditionalInfoEffect

    /** 이프 부족 시트의 출석 결과. */
    data class ShowAttendanceOutcome(
        val outcome: AttendanceOutcome,
    ) : CreateAdditionalInfoEffect
}

@HiltViewModel(assistedFactory = CreateAdditionalInfoViewModel.Factory::class)
class CreateAdditionalInfoViewModel
    @AssistedInject
    constructor(
        @Assisted draftId: String,
        private val storylineGenerationStore: StorylineGenerationStore,
        private val storyCreationRepository: StoryCreationRepository,
        private val profileRepository: UserProfileRepository,
        private val creditPolicyRepository: CreditPolicyRepository,
        private val trialsRepository: TrialsRepository,
        attendance: AttendanceClaimer,
        private val analytics: Analytics,
        tutorialProgress: CreateTutorialProgress,
    ) : MviViewModel<
            CreateAdditionalInfoIntent,
            CreateAdditionalInfoUiState,
            CreateAdditionalInfoEvent,
            CreateAdditionalInfoEffect,
        >(
            storylineGenerationStore.bind(draftId).toInitialAdditionalInfoState(),
        ) {
        /**
         * 이탈·초기화·제출 처리 중. 이 전이는 스토어의 진행 미러를 비우는데, 그 사이 화면 상태를
         * 미러링하면 방금 저장한 재료를 빈 값으로 덮어쓴다. 이후 미러링을 멈춘다.
         */
        private var isLeaving = false

        private var artStylesJob: Job? = null

        /** 이프 부족 시트의 출석과 충전은 채팅방과 같아 공유 컨트롤러가 소유한다. */
        private val creditShortage =
            CreditShortageController(
                scope = viewModelScope,
                attendance = attendance,
                profiles = profileRepository,
                emit = { sheet -> dispatchEvent(CreateAdditionalInfoEvent.CreditShortageChanged(sheet)) },
                notify = { outcome -> dispatchEffect(CreateAdditionalInfoEffect.ShowAttendanceOutcome(outcome)) },
            )

        val draftSave = storylineGenerationStore.draftSave

        /** 첫 진입 안내. 화면이 보이는 동안 몰고 버튼을 받는다. */
        val tutorial =
            CreateTutorialController(
                scope = viewModelScope,
                progress = tutorialProgress,
                screen =
                    combine(uiState, draftSave) { state, save ->
                        state.tutorialScreen.takeIf { save.conflictVersion == null }
                    },
                report = { analytics.track(it.toAnalyticsEvent()) },
            )

        /** 서버 저장의 실패와 충돌 뒤 덮어쓰기 성공 안내. */
        val draftMessages = storylineGenerationStore.draftMessages

        /** 스토어가 실제로 쓰기에 성공했을 때만 부른다. */
        private val trackDraftSaved = { analytics.track(AnalyticsEvent.DraftSaved(CreateStep.ADDITIONAL_INFO)) }

        init {
            analytics.track(AnalyticsEvent.StoryCreateStepViewed(CreateStep.ADDITIONAL_INFO))
            loadArtStyles()
            viewModelScope.launch { resolveEntry() }
            viewModelScope.launch {
                // 입력, 추천 선택, 화풍, 공개 범위를 스토어에 미러링해 이탈 시 임시 저장 재료로 쓴다.
                uiState.collect { state ->
                    // 복원 전의 빈 입력을 미러링하면 되살릴 임시 저장 재료를 덮어쓴다.
                    if (state.isRestoring || isLeaving) return@collect
                    mirrorProgress(state)
                }
            }
        }

        /** 프로세스 재시작·재개 진입이면 진행 레코드나 서버 초안에서 스토어를 먼저 복원한다. */
        private suspend fun resolveEntry() {
            val outcome = storylineGenerationStore.ensureRestored()
            dispatchEvent(CreateAdditionalInfoEvent.EntryFailedChanged(outcome == FunnelEntryOutcome.FAILED))
            if (outcome == FunnelEntryOutcome.FAILED) return
            // 이 단계에 와 있으니 스토리라인 단계가 다시 이 단계로 넘기지 않게 한다.
            storylineGenerationStore.takeResumeStorylineIndex()
            if (storylineGenerationStore.state.value.resultOrNull() == null) {
                // 이어 갈 생성 결과가 없으면 스토리라인 단계가 새로 시작할지 정한다.
                isLeaving = true
                dispatchEffect(CreateAdditionalInfoEffect.NavigateBackToStoryline)
                return
            }
            if (uiState.value.isRestoring) {
                dispatchEvent(
                    CreateAdditionalInfoEvent.SnapshotRestored(
                        storylineGenerationStore.toAdditionalInfoSnapshot(),
                    ),
                )
            }
        }

        override suspend fun handleIntent(intent: CreateAdditionalInfoIntent) {
            val state = uiState.value
            when (intent) {
                is CreateAdditionalInfoIntent.ToggleRecommendation -> {
                    val selected = intent.text !in state.selectedRecommendations
                    analytics.track(AnalyticsEvent.RecommendedInfoClicked(selected))
                    dispatchEvent(CreateAdditionalInfoEvent.RecommendationToggled(intent.text))
                }

                CreateAdditionalInfoIntent.AddInput ->
                    if (state.canAddInput) {
                        analytics.track(AnalyticsEvent.AdditionalInfoAddButtonClicked)
                        dispatchEvent(CreateAdditionalInfoEvent.InputAdded)
                    }

                is CreateAdditionalInfoIntent.RemoveInput ->
                    if (state.additionalInfos.any { it.id == intent.inputId }) {
                        analytics.track(AnalyticsEvent.AdditionalInfoRemoveButtonClicked)
                        dispatchEvent(CreateAdditionalInfoEvent.InputRemoved(intent.inputId))
                    }

                is CreateAdditionalInfoIntent.ChangeInput ->
                    dispatchEvent(
                        CreateAdditionalInfoEvent.InputChanged(
                            inputId = intent.inputId,
                            value = intent.value.take(CreateAdditionalInfoUiState.INPUT_MAX_LENGTH),
                        ),
                    )

                is CreateAdditionalInfoIntent.CompletionOptionIntent -> dispatchEvent(intent.toEvent())

                CreateAdditionalInfoIntent.RetryArtStyles -> loadArtStyles()

                is CreateAdditionalInfoIntent.CompleteStory -> completeStory(state, intent.storylineIndex)

                is CreateAdditionalInfoIntent.DraftIntent -> handleDraftIntent(intent, state)

                is CreateAdditionalInfoIntent.FunnelNavigation -> handleFunnelNavigation(intent, state)

                is CreateAdditionalInfoIntent.CreditShortage -> handleCreditShortage(intent)
            }
        }

        private suspend fun handleCreditShortage(intent: CreateAdditionalInfoIntent.CreditShortage) {
            when (intent) {
                CreateAdditionalInfoIntent.CreditShortageCharge -> {
                    analytics.track(
                        AnalyticsEvent.CreditShortageChargeButtonClicked(CreditShortageTrigger.STORY_CREATE),
                    )
                    // 지금 입력을 초안으로 저장하고 퍼널을 떠난다. 저장하지 못하면 떠나지 않는다. 떠난 뒤에는 제작 탭의
                    // 초안 카드로 이어서 만들고, 충전에서 돌아와 퍼널을 다시 여는 길은 두지 않는다.
                    creditShortage.charge {
                        val state = uiState.value
                        if (!state.isRestoring) mirrorProgress(state)
                        storylineGenerationStore.saveDraftAndAwait().also { saved ->
                            if (saved) {
                                isLeaving = true
                                storylineGenerationStore.leaveFunnel()
                                dispatchEffect(CreateAdditionalInfoEffect.OpenCreditCharge)
                            }
                        }
                    }
                }

                CreateAdditionalInfoIntent.CreditShortageAttendance -> {
                    analytics.track(
                        AnalyticsEvent.CreditShortageAttendanceButtonClicked(CreditShortageTrigger.STORY_CREATE),
                    )
                    creditShortage.claimAttendance()
                }

                CreateAdditionalInfoIntent.CreditShortageDismissed -> creditShortage.dismiss()
            }
        }

        private suspend fun handleDraftIntent(
            intent: CreateAdditionalInfoIntent.DraftIntent,
            state: CreateAdditionalInfoUiState,
        ) {
            when (intent) {
                CreateAdditionalInfoIntent.SaveDraft, CreateAdditionalInfoIntent.SaveDraftInBackground -> {
                    // 미러링 수집이 UiState 보다 늦게 돌아도 저장에는 지금 입력이 들어가야 한다.
                    if (!state.isRestoring) mirrorProgress(state)
                    storylineGenerationStore.saveDraft(
                        notify = intent == CreateAdditionalInfoIntent.SaveDraft,
                        onSaved = trackDraftSaved,
                    )
                }

                CreateAdditionalInfoIntent.RetryEntry -> if (state.entryFailed) resolveEntry()

                is CreateAdditionalInfoIntent.ResolveDraftConflict ->
                    storylineGenerationStore.resolveConflict(intent.overwrite, onSaved = trackDraftSaved)
            }
        }

        private suspend fun handleFunnelNavigation(
            intent: CreateAdditionalInfoIntent.FunnelNavigation,
            state: CreateAdditionalInfoUiState,
        ) {
            when (intent) {
                CreateAdditionalInfoIntent.LeaveFunnel -> leaveFunnel(confirmed = false)

                CreateAdditionalInfoIntent.ConfirmLeaveFunnel -> {
                    analytics.track(AnalyticsEvent.CreateExitButtonClicked(CreateStep.ADDITIONAL_INFO))
                    leaveFunnel(confirmed = true)
                }

                CreateAdditionalInfoIntent.DismissExitWarning ->
                    dispatchEvent(CreateAdditionalInfoEvent.ExitWarningChanged(null))

                CreateAdditionalInfoIntent.ReselectStoryline ->
                    if (state.hasAdditionalInfo) {
                        dispatchEvent(CreateAdditionalInfoEvent.ReselectWarningVisibleChanged(visible = true))
                    } else {
                        confirmReselect()
                    }

                CreateAdditionalInfoIntent.ConfirmReselect -> {
                    dispatchEvent(CreateAdditionalInfoEvent.ReselectWarningVisibleChanged(visible = false))
                    confirmReselect()
                }

                CreateAdditionalInfoIntent.DismissReselectWarning ->
                    dispatchEvent(CreateAdditionalInfoEvent.ReselectWarningVisibleChanged(visible = false))
            }
        }

        /**
         * 저장하지 않은 편집이 있으면 미저장 경고, 저장분·진행 중 레코드만 남았으면 잃는 것 없이 닫는다는
         * 확인이다. 저장할 것도 저장된 것도 없으면 묻지 않고 나간다.
         */
        private suspend fun leaveFunnel(confirmed: Boolean) {
            val warning =
                when {
                    confirmed -> null
                    storylineGenerationStore.draftSave.value.hasUnsavedChanges ->
                        FunnelExitWarning.UNSAVED_CHANGES

                    storylineGenerationStore.hasContentToPreserve() -> FunnelExitWarning.SAVED_DRAFT
                    else -> null
                }
            if (warning != null) {
                dispatchEvent(CreateAdditionalInfoEvent.ExitWarningChanged(warning))
                return
            }
            if (confirmed) {
                dispatchEvent(CreateAdditionalInfoEvent.ExitWarningChanged(null))
            } else {
                analytics.track(AnalyticsEvent.CreateExitButtonClicked(CreateStep.ADDITIONAL_INFO))
            }
            isLeaving = true
            storylineGenerationStore.leaveFunnel()
            dispatchEffect(CreateAdditionalInfoEffect.ExitFunnel)
        }

        /**
         * 스토리라인 단계로 되돌아간다. 미러링을 먼저 끊고 스토어를 비운다 — 순서를 바꾸면
         * 남아 있던 화면 상태가 방금 비운 진행을 다시 채운다.
         */
        private suspend fun confirmReselect() {
            analytics.track(AnalyticsEvent.BackToStorylineButtonClicked)
            isLeaving = true
            storylineGenerationStore.clearAdditionalInfoProgress()
            dispatchEffect(CreateAdditionalInfoEffect.NavigateBackToStoryline)
        }

        /**
         * 완성 제출. 요청을 영속하는 데 성공해야 실행자가 전송을 시작하고 화면이 제작 탭으로 돌아간다.
         * 영속 실패는 아무것도 보내지 않은 상태이므로 입력을 그대로 두고 알린다.
         */
        private suspend fun completeStory(
            state: CreateAdditionalInfoUiState,
            storylineIndex: Int,
        ) {
            val simpleCreationId = state.simpleCreationId
            val storylineId = state.storylines.getOrNull(storylineIndex)?.id
            if (state.isSubmitting || simpleCreationId == null || storylineId == null) return
            val artStyle = state.selectedArtStyle
            if (artStyle == null) {
                dispatchEvent(CreateAdditionalInfoEvent.ArtStyleRequired)
                return
            }
            if (isStoryCreationCreditShort(
                    profileRepository.profile.value,
                    creditPolicyRepository.policy.value,
                    trialsRepository.trials.value,
                )
            ) {
                // 서버도 402 로 막지만 그때는 이미 제작 탭으로 떠난 뒤라 퍼널 안에서 알릴 수 없다.
                analytics.track(AnalyticsEvent.CreditShortageShown(CreditShortageTrigger.STORY_CREATE))
                creditShortage.open()
                return
            }
            dispatchEvent(CreateAdditionalInfoEvent.SubmissionStarted)
            val command =
                buildCompletionCommand(
                    previous = storylineGenerationStore.lastCompletionCommand,
                    simpleCreationId = simpleCreationId,
                    storylineId = storylineId,
                    additionalInfos = state.submittedAdditionalInfos(),
                    artStyle = artStyle,
                    visibility = state.visibility,
                )
            // UiState가 이벤트 채널보다 먼저 읽힌 직후에도 요청에는 최신 입력이 들어가야 한다.
            mirrorProgress(state)
            analytics.track(AnalyticsEvent.StoryCompletionRequested(simpleCreationId.toString()))
            // 제출이 스토어를 비우므로 그 뒤의 미러링을 먼저 끊는다 — 남은 화면 상태가 빈 스토어를 다시 채우면 안 된다.
            isLeaving = true
            if (storylineGenerationStore.submitCompletion(command)) {
                dispatchEffect(CreateAdditionalInfoEffect.ReturnToStudioAfterSubmission)
            } else {
                isLeaving = false
                analytics.track(AnalyticsEvent.CompleteErrorShown(CompletionStage.STORY))
                dispatchEvent(CreateAdditionalInfoEvent.SubmissionFailed)
                dispatchEffect(CreateAdditionalInfoEffect.ShowSubmissionFailure)
            }
        }

        /** 연타나 재시도가 겹쳐도 조회는 하나만 돈다. 오래 걸려도 다른 입력을 막지 않도록 따로 띄운다. */
        private fun loadArtStyles() {
            if (artStylesJob?.isActive == true) return
            artStylesJob =
                viewModelScope.launch {
                    dispatchEvent(CreateAdditionalInfoEvent.ArtStylesRequested)
                    dispatchEvent(
                        when (val result = storyCreationRepository.artStyles()) {
                            is DomainResult.Success -> CreateAdditionalInfoEvent.ArtStylesLoaded(result.value)
                            is DomainResult.Failure -> CreateAdditionalInfoEvent.ArtStylesFailed
                        },
                    )
                }
        }

        private fun mirrorProgress(state: CreateAdditionalInfoUiState) {
            storylineGenerationStore.updateAdditionalInfoProgress(
                inputs = state.additionalInfos.map(AdditionalInfoInput::value),
                recommendations = state.selectedRecommendations.toList(),
                artStyle = state.selectedArtStyle,
                visibility = state.visibility,
            )
        }

        @AssistedFactory
        interface Factory {
            fun create(draftId: String): CreateAdditionalInfoViewModel
        }

        override fun reduce(
            state: CreateAdditionalInfoUiState,
            event: CreateAdditionalInfoEvent,
        ): CreateAdditionalInfoUiState =
            when (event) {
                is CreateAdditionalInfoEvent.RecommendationToggled ->
                    state.copy(
                        selectedRecommendations =
                            if (event.text in state.selectedRecommendations) {
                                state.selectedRecommendations - event.text
                            } else {
                                state.selectedRecommendations + event.text
                            },
                    )

                CreateAdditionalInfoEvent.InputAdded ->
                    state.copy(
                        additionalInfos = state.additionalInfos + AdditionalInfoInput(id = state.nextInputId),
                        nextInputId = state.nextInputId + 1,
                    )

                is CreateAdditionalInfoEvent.InputRemoved ->
                    state.copy(additionalInfos = state.additionalInfos.filterNot { it.id == event.inputId })

                is CreateAdditionalInfoEvent.InputChanged ->
                    state.copy(
                        additionalInfos =
                            state.additionalInfos.map { input ->
                                if (input.id == event.inputId) input.copy(value = event.value) else input
                            },
                    )

                is CreateAdditionalInfoEvent.CompletionOptionEvent -> state.reduceCompletionOption(event)

                CreateAdditionalInfoEvent.SubmissionStarted, CreateAdditionalInfoEvent.SubmissionFailed ->
                    state.copy(isSubmitting = event == CreateAdditionalInfoEvent.SubmissionStarted)

                is CreateAdditionalInfoEvent.SnapshotRestored ->
                    // 복원 스냅숏이 늦게 도착하는 동안 화면 조작은 불가능했으므로 통째로 대체한다.
                    // 되살릴 레코드가 없었더라도 복원 대기는 여기서 끝난다 — 빈 화면으로 남지 않는다.
                    // 화풍 목록은 복원과 따로 받으므로 먼저 도착한 결과를 지우지 않는다.
                    event.snapshot.copy(
                        isRestoring = false,
                        selectedArtStyle = event.snapshot.selectedArtStyle.availableIn(state.artStyles),
                        artStyles = state.artStyles,
                        artStylesFailed = state.artStylesFailed,
                        isSubmitting = state.isSubmitting,
                        exitWarning = state.exitWarning,
                        showReselectWarningDialog = state.showReselectWarningDialog,
                        creditShortage = state.creditShortage,
                    )

                is CreateAdditionalInfoEvent.ExitWarningChanged -> state.copy(exitWarning = event.warning)

                is CreateAdditionalInfoEvent.EntryFailedChanged -> state.copy(entryFailed = event.failed)

                is CreateAdditionalInfoEvent.ReselectWarningVisibleChanged ->
                    state.copy(showReselectWarningDialog = event.visible)

                is CreateAdditionalInfoEvent.CreditShortageChanged -> state.copy(creditShortage = event.sheet)
            }
    }

private fun CreateAdditionalInfoIntent.CompletionOptionIntent.toEvent(): CreateAdditionalInfoEvent =
    when (this) {
        is CreateAdditionalInfoIntent.SelectArtStyle -> CreateAdditionalInfoEvent.ArtStyleSelected(code)
        is CreateAdditionalInfoIntent.ChangeVisibility ->
            CreateAdditionalInfoEvent.VisibilityChanged(
                if (isPublic) StoryVisibility.PUBLIC else StoryVisibility.PRIVATE,
            )
    }

/** 저장한 뒤 비활성화됐거나 다른 곳에서 고른 화풍이 목록에 없으면 고르지 않은 것으로 본다. 목록을 아직 모르면 그대로 둔다. */
private fun String?.availableIn(artStyles: List<ArtStyle>?): String? =
    takeIf { code -> artStyles == null || artStyles.any { it.code == code } }

private fun CreateAdditionalInfoUiState.reduceCompletionOption(
    event: CreateAdditionalInfoEvent.CompletionOptionEvent,
): CreateAdditionalInfoUiState =
    when (event) {
        CreateAdditionalInfoEvent.ArtStylesRequested -> copy(artStylesFailed = false)
        is CreateAdditionalInfoEvent.ArtStylesLoaded ->
            copy(artStyles = event.artStyles, selectedArtStyle = selectedArtStyle.availableIn(event.artStyles))
        CreateAdditionalInfoEvent.ArtStylesFailed -> copy(artStylesFailed = true)
        is CreateAdditionalInfoEvent.ArtStyleSelected ->
            copy(selectedArtStyle = event.code, showArtStyleRequired = false)
        CreateAdditionalInfoEvent.ArtStyleRequired -> copy(showArtStyleRequired = true)
        is CreateAdditionalInfoEvent.VisibilityChanged -> copy(visibility = event.visibility)
    }

/**
 * 같은 페이로드의 재시도는 requestId 를 재사용한다 — 서버가 이미 완성했다면 AI 재호출 없이
 * 저장된 결과를 돌려받아 중복 생성·중복 과금이 없다(멱등 계약). 화풍이나 공개 범위만 바꿔도 다른 페이로드다.
 * 이전 requestId 로 보내면 이전 화풍으로 만든 결과가 돌아온다. [previous] 는 영속 실패 뒤의
 * 재시도와 이전 버전 임시 저장본이 남긴 마지막 명령이다.
 */
private fun buildCompletionCommand(
    previous: StoryCompletionCommand?,
    simpleCreationId: Long,
    storylineId: Long,
    additionalInfos: List<String>,
    artStyle: String,
    visibility: StoryVisibility,
): StoryCompletionCommand {
    val reusableRequestId =
        previous
            ?.takeIf {
                it.simpleCreationId == simpleCreationId &&
                    it.storylineId == storylineId &&
                    it.additionalInfos == additionalInfos &&
                    it.artStyle == artStyle &&
                    it.visibility == visibility
            }?.requestId
    return StoryCompletionCommand(
        requestId = reusableRequestId ?: UUID.randomUUID().toString(),
        simpleCreationId = simpleCreationId,
        storylineId = storylineId,
        additionalInfos = additionalInfos,
        artStyle = artStyle,
        visibility = visibility,
    )
}

/**
 * 아는 잔액이 스토리 완성 비용에 못 미치는지. 잔액, 정책, 체험 중 하나라도 모르거나 체험이 남았으면 막지 않는다.
 * 판단은 서버(402) 몫이고, 여기서 막는 것은 확실히 모자랄 때 제작 탭으로 떠나지 않게 하는 것뿐이다.
 */
internal fun isStoryCreationCreditShort(
    profile: UserProfile?,
    policy: CreditPolicy?,
    trials: Trials?,
): Boolean {
    val balance = profile?.creditBalance ?: return false
    val cost = policy?.storyCreationCost ?: return false
    val trial = trials?.storyCreation ?: return false
    return !trial.isFree && balance < cost
}

/** 추천 채택분이 앞, 그 뒤로 공백을 정리한 자유 입력이 실린다. 빈 입력은 보내지 않는다. */
private fun CreateAdditionalInfoUiState.submittedAdditionalInfos(): List<String> =
    selectedRecommendations.toList() +
        additionalInfos.map { it.value.trim() }.filter(String::isNotEmpty)

/**
 * 스토어의 현재 상태로 첫 프레임을 만든다.
 *
 * 스토리라인 단계에서 넘어온 진입은 스토어에 결과가 있어 입력 화면이 곧바로 그려지고, 스토어가 빈
 * 재개 진입은 복원 결과를 알기 전까지 [CreateAdditionalInfoUiState.isRestoring] 으로 남는다.
 */
private fun StorylineGenerationStore.toInitialAdditionalInfoState(): CreateAdditionalInfoUiState =
    if (state.value is StorylineGenerationState.Idle) {
        CreateAdditionalInfoUiState(isRestoring = true)
    } else {
        toAdditionalInfoSnapshot()
    }

/** 스토어의 생성 결과·진행 미러로 초기 상태를 만든다. 임시 저장 복원 입력도 여기서 되살아난다. */
internal fun StorylineGenerationStore.toAdditionalInfoSnapshot(): CreateAdditionalInfoUiState {
    val result = state.value.resultOrNull()
    val storylines =
        result
            ?.storylines
            .orEmpty()
            .map { storyline ->
                AdditionalInfoStoryline(
                    id = storyline.id,
                    text = storyline.storyline,
                    recommendedInfos = storyline.recommendedInfos.map { it.text },
                )
            }
    val savedInputs = progress.additionalInfoInputs
    val inputs =
        if (savedInputs.isEmpty()) {
            List(CreateAdditionalInfoUiState.INITIAL_INPUT_COUNT) { index ->
                AdditionalInfoInput(id = index.toLong())
            }
        } else {
            savedInputs.mapIndexed { index, value -> AdditionalInfoInput(id = index.toLong(), value = value) }
        }
    // 추천 선택은 실제 추천 목록에 남아 있는 것만 복원한다 — 다른 스토리라인의 선택이 섞여
    // 완성 요청에 실리는 것을 막는다.
    val availableRecommendations = storylines.flatMapTo(mutableSetOf()) { it.recommendedInfos }
    return CreateAdditionalInfoUiState(
        simpleCreationId = result?.simpleCreationId,
        storylines = storylines,
        selectedRecommendations =
            progress.selectedRecommendations.filterTo(mutableSetOf()) { it in availableRecommendations },
        additionalInfos = inputs,
        nextInputId = inputs.size.toLong(),
        selectedArtStyle = progress.artStyle,
        visibility = progress.visibility,
    )
}
