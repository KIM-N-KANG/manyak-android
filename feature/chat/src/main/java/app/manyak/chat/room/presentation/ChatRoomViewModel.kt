package app.manyak.chat.room.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.entity.CreditShortageTrigger
import app.manyak.analytics.entity.MessageInputMode
import app.manyak.analytics.entity.ReportSource
import app.manyak.chat.domain.ChatPreferencesRepository
import app.manyak.chat.domain.ChatRepository
import app.manyak.chat.entity.ChatDetail
import app.manyak.chat.entity.ChatInputMode
import app.manyak.chat.entity.ChatModel
import app.manyak.chat.entity.ChatStreamEvent
import app.manyak.chat.entity.GeneratingTurn
import app.manyak.chat.room.presentation.composer.ChatComposerState
import app.manyak.chat.room.presentation.composer.InputBlockType
import app.manyak.chat.room.presentation.composer.addBlock
import app.manyak.chat.room.presentation.composer.chatTurnCost
import app.manyak.chat.room.presentation.composer.removeBlock
import app.manyak.chat.room.presentation.composer.updateBlock
import app.manyak.chat.room.presentation.message.appendCharacterImage
import app.manyak.chat.room.presentation.message.appendText
import app.manyak.chat.room.presentation.suggestion.ChatSuggestions
import app.manyak.chat.room.presentation.suggestion.ChoicesProgress
import app.manyak.chat.room.presentation.suggestion.FilledSuggestion
import app.manyak.chat.room.presentation.suggestion.SuggestionOrigin
import app.manyak.chat.room.presentation.suggestion.chatSuggestions
import app.manyak.chat.room.presentation.suggestion.choiceOrigin
import app.manyak.chat.room.presentation.suggestion.composerOrigin
import app.manyak.chat.room.presentation.suggestion.normalizeSuggestion
import app.manyak.chat.room.presentation.suggestion.randomSuggestionPosition
import app.manyak.chat.room.presentation.suggestion.shouldGenerateChoices
import app.manyak.chat.room.presentation.tour.ChatTourStep
import app.manyak.common.domain.credit.AttendanceClaimer
import app.manyak.common.domain.credit.CreditPolicyRepository
import app.manyak.common.domain.credit.CreditTransactionReader
import app.manyak.common.domain.credit.TrialsRepository
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.error.map
import app.manyak.common.domain.error.valueOrNull
import app.manyak.common.domain.user.UserProfileRepository
import app.manyak.common.presentation.credit.AttendanceOutcome
import app.manyak.common.presentation.credit.CreditHistoryChange
import app.manyak.common.presentation.credit.CreditHistoryController
import app.manyak.common.presentation.credit.CreditHistoryUiState
import app.manyak.common.presentation.credit.CreditShortageController
import app.manyak.common.presentation.credit.CreditShortageUiState
import app.manyak.common.presentation.credit.reduceCreditHistory
import app.manyak.common.presentation.mvi.MviViewModel
import app.manyak.designsystem.component.isAllowedCharacterImageUrl
import app.manyak.designsystem.text.PassageSegment
import app.manyak.report.domain.ReportRepository
import app.manyak.report.presentation.StoryReportAction
import app.manyak.report.presentation.StoryReportChange
import app.manyak.report.presentation.StoryReportController
import app.manyak.report.presentation.StoryReportUiState
import app.manyak.report.presentation.reduceReport
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlin.random.Random

/** 화면이 그리는 턴 하나 — 사용자 입력과 AI 출력의 짝. */
data class ChatRoomTurn(
    val id: Long,
    val userInput: String,
    val aiOutput: String,
    /** 다음 행동 선택지. 화면은 마지막 턴의 것만 그린다. */
    val choices: List<String> = emptyList(),
    /** 이 턴에서 도달한 엔딩의 이름. */
    val reachedEnding: String? = null,
)

/**
 * 진행 중인 턴. 확정되면 확정 턴 목록과 **한 번에** 교체된다.
 *
 * [realtimeImage] 는 **전송 시점의 스냅샷**이다 — 응답을 받는 중에 설정을 바꿔도 이미 보낸 요청은
 * 그대로라, 진행 블록의 표현도 요청과 같은 값을 따라야 한다.
 */
data class StreamingTurn(
    val userInput: String,
    val realtimeImage: Boolean,
    val segments: List<PassageSegment> = emptyList(),
)

/** 사용자 입력을 그 자리에서 고치는 중인 턴과 고치던 입력. */
data class TurnEditing(
    val turnId: Long,
    val draft: String,
)

/** 원래 입력과 다른 문장이 남아 있어야 보낼 수 있다. 생성 중인지는 부르는 쪽이 따로 본다. */
internal fun canSubmitEdit(
    original: String,
    draft: String,
): Boolean = draft.isNotBlank() && draft.trim() != original.trim()

/** 응답을 바꾸거나 채팅을 새로 만드는 턴 조작의 확인 창. */
sealed interface TurnConfirm {
    data class Regenerate(
        val turnId: Long,
    ) : TurnConfirm

    /** [laterTurnCount] 는 고친 턴 뒤에 이어진 턴 수다. 0 이면 응답만 바뀐다. */
    data class Edit(
        val turnId: Long,
        val userInput: String,
        val laterTurnCount: Int,
    ) : TurnConfirm

    data class Fork(
        val turnId: Long,
    ) : TurnConfirm
}

data class ChatRoomUiState(
    val isLoading: Boolean = true,
    val storyTitle: String = "",
    val prologue: String = "",
    val turns: List<ChatRoomTurn> = emptyList(),
    val loadFailed: Boolean = false,
    val imageViewerUrl: String? = null,
    val composer: ChatComposerState = ChatComposerState(),
    val choicesEnabled: Boolean = true,
    val realtimeImageEnabled: Boolean = false,
    /** 이 채팅의 출력 분량. 채팅 응답 시트의 긴 응답 스위치가 바꾼다. */
    val longResponseEnabled: Boolean = false,
    /** 고를 수 있는 채팅 모델. 받기 전이나 실패했으면 비어 있고 헤더에 모델 버튼을 두지 않는다. */
    val models: List<ChatModel> = emptyList(),
    /** 이 채팅의 모델 코드. 헤더의 AI 모델 선택이 바꾼다. */
    val model: String? = null,
    val settingsOpen: Boolean = false,
    val realtimeImageNudgeOpen: Boolean = false,
    /** 턴이 0개인 방의 첫 입력 후보. */
    val suggestedInputs: List<String> = emptyList(),
    /** 선택지 생성의 진행 상태. 대상 턴이 마지막 턴일 때만 그린다. */
    val choicesProgress: ChoicesProgress? = null,
    /** 추천 입력 사용법 힌트를 아직 보지 않았는지. 이 방에 머무는 동안 값이 바뀌지 않는다. */
    val choicesHintUnseen: Boolean = false,
    /** 화면에 그릴 진행 블록. 응답을 다 받았는데 목록을 못 읽은 경우에는 생성이 끝난 뒤에도 남는다. */
    val streaming: StreamingTurn? = null,
    /** 진행 중인 생성. 있는 동안 전송을 잠근다. */
    val generation: GenerationKind? = null,
    /** 입력을 고치는 중인 턴. 그 턴이 목록에 없으면 편집기를 그리지 않는다. */
    val editing: TurnEditing? = null,
    val turnConfirm: TurnConfirm? = null,
    /** 포크 요청 중. 성공하면 이 방이 새 방으로 바뀐다. */
    val isForking: Boolean = false,
    /** 삭제 요청 중. 확인 다이얼로그의 버튼을 잠근다. */
    val isDeleting: Boolean = false,
    /** 이 방이 참조하는 스토리. 신고·새 채팅의 대상이라 조회 전에는 진입점을 두지 않는다. 삭제된 스토리는 빈 문자열이다. */
    val storyId: String? = null,
    val report: StoryReportUiState = StoryReportUiState(),
    /** 채팅 메뉴의 내 이프 카드에 보이는 잔액. 프로필을 아직 읽지 못했으면 null 이다. */
    val creditBalance: Long? = null,
    /** 이프 부족 시트. 닫혀 있으면 null 이다. */
    val creditShortage: CreditShortageUiState? = null,
    /** 채팅 메뉴가 보이는 이프 내역. 메뉴 화면이면 null 이다. */
    val creditHistory: CreditHistoryUiState? = null,
    /** 같은 스토리로 새 채팅을 만드는 중. 메뉴 항목을 잠그고 시트 닫기를 막는다. */
    val isStartingNewChat: Boolean = false,
    /** 공유 링크를 발급하는 중. 메뉴 항목을 잠그고 시트 닫기를 막는다. */
    val isSharing: Boolean = false,
    /** 첫 진입 안내 투어가 열려 있는지. */
    val tourOpen: Boolean = false,
    /** 투어가 보이고 있는 스텝의 자리. 열린 직후 화면이 첫 스텝을 고르기 전에는 null 이다. */
    val tourStep: Int? = null,
) {
    val selectedModel: ChatModel?
        get() = models.firstOrNull { candidate -> candidate.code == model }

    /** 전송 잠금. */
    val isStreaming: Boolean
        get() = generation != null

    /** 재생성이나 입력 수정이 대신하는 턴. 그 턴은 목록에서 자리를 지킨 채 [streaming] 으로 바뀐다. */
    val replacingTurnId: Long?
        get() = generation?.replacingTurnId

    /** 입력 수정 중. 끝나면 [replacingTurnId] 부터 새 턴 하나로 바뀌므로 그 뒤의 턴을 그리지 않는다. */
    val hidesLaterTurns: Boolean
        get() = generation is GenerationKind.Edit

    /**
     * 입력과 전송, 턴 버튼의 잠금. 포크 중에 턴을 시작하면 방이 바뀌며 받던 응답과 쓰던 입력이 사라지므로 생성 중처럼
     * 잠근다.
     */
    val isLocked: Boolean
        get() = isStreaming || isForking

    /** 참조 스토리가 남아 있어야 신고·새 채팅을 둘 수 있다. */
    val hasStory: Boolean
        get() = !storyId.isNullOrBlank() && storyTitle.isNotBlank()

    /** 컴포저와 메시지 목록이 함께 쓰는 추천 목록. */
    val suggestions: ChatSuggestions
        get() = chatSuggestions(turns.lastOrNull(), suggestedInputs, choicesEnabled)
}

sealed interface ChatRoomIntent {
    data object Retry : ChatRoomIntent

    data class OpenCharacterImage(
        val imageUrl: String,
    ) : ChatRoomIntent

    data object CloseImageViewer : ChatRoomIntent

    data class PlainTextChanged(
        val text: String,
    ) : ChatRoomIntent

    data object SituationInserted : ChatRoomIntent

    data class BlockValueChanged(
        val id: Long,
        val value: String,
    ) : ChatRoomIntent

    data class BlockAdded(
        val type: InputBlockType,
    ) : ChatRoomIntent

    data class BlockRemoved(
        val id: Long,
    ) : ChatRoomIntent

    data class InputModeChanged(
        val mode: ChatInputMode,
    ) : ChatRoomIntent

    data class ChoicesEnabledChanged(
        val enabled: Boolean,
    ) : ChatRoomIntent

    data class RealtimeImageEnabledChanged(
        val enabled: Boolean,
    ) : ChatRoomIntent

    data class LongResponseEnabledChanged(
        val enabled: Boolean,
    ) : ChatRoomIntent

    data class ModelSelected(
        val model: String,
    ) : ChatRoomIntent

    data object SettingsOpened : ChatRoomIntent

    data object SettingsClosed : ChatRoomIntent

    data object RealtimeImageNudgeDismissed : ChatRoomIntent

    data object Sent : ChatRoomIntent

    /** 추천 문장을 눌렀다. 입력창을 거치지 않고 바로 보낸다. */
    data class SuggestionSent(
        val position: Int,
    ) : ChatRoomIntent

    /** 채우기 버튼을 눌렀다. 입력창에 넣기만 한다. */
    data class SuggestionFilled(
        val position: Int,
    ) : ChatRoomIntent

    data object RandomSuggestionSent : ChatRoomIntent

    /** 잠긴 입력창을 눌렀다. 응답 생성 중이면 왜 입력할 수 없는지 알린다. */
    data object LockedComposerTapped : ChatRoomIntent

    data object ChoicesRetried : ChatRoomIntent

    /** 마지막 턴의 다시 생성 버튼. 쓸 수 있으면 확인 창을 연다. */
    data class RegenerateRequested(
        val turnId: Long,
    ) : ChatRoomIntent

    /** 사용자 입력의 입력 수정 버튼. 그 자리에 원래 입력을 채운 편집기를 연다. */
    data class EditRequested(
        val turnId: Long,
    ) : ChatRoomIntent

    data class EditDraftChanged(
        val text: String,
    ) : ChatRoomIntent

    data object EditCancelled : ChatRoomIntent

    /** 편집기의 보내기. 쓸 수 있으면 확인 창을 연다. */
    data object EditSubmitted : ChatRoomIntent

    /** AI 응답의 포크 버튼. 확인 창을 연다. */
    data class ForkRequested(
        val turnId: Long,
    ) : ChatRoomIntent

    /** 재생성, 입력 수정과 포크 확인 창의 확정. */
    data object TurnConfirmAccepted : ChatRoomIntent

    data object TurnConfirmDismissed : ChatRoomIntent

    /** 확인 다이얼로그에서 삭제를 확정했다. */
    data object DeleteConfirmed : ChatRoomIntent

    /** 앱이 백그라운드로 갔다. 회전 같은 구성 변경은 들어오지 않는다. */
    data object Backgrounded : ChatRoomIntent

    /** 앱이 다시 보인다. 처음 보일 때와 구성 변경 뒤에도 들어온다. */
    data object Foregrounded : ChatRoomIntent

    /** 헤더의 채팅 메뉴를 열었다. 이프 카드가 낡은 잔액을 보이지 않게 프로필을 다시 읽는다. */
    data object MenuOpened : ChatRoomIntent

    /** 채팅 메뉴의 새 채팅 시작하기. 이 방이 참조하는 스토리로 채팅을 하나 더 만든다. */
    data object NewChatRequested : ChatRoomIntent

    /** 채팅 메뉴의 공유하기. 지금까지의 채팅을 읽기 전용 웹 링크로 발급해 공유 시트로 보낸다. */
    data object ShareRequested : ChatRoomIntent

    data class Report(
        val action: StoryReportAction,
    ) : ChatRoomIntent

    /** 안내 투어가 [index] 자리의 스텝을 보이기 시작했다. */
    data class TourStepShown(
        val index: Int,
        val step: ChatTourStep,
    ) : ChatRoomIntent

    /** 마지막 스텝에서 완료를 눌렀다. 보일 스텝이 하나도 없던 경우도 여기로 닫는다. */
    data object TourCompleted : ChatRoomIntent

    /** 건너뛰기·뒤로가기로 [index] 자리에서 투어를 닫았다. */
    data class TourSkipped(
        val index: Int,
    ) : ChatRoomIntent

    /** 이프 부족 시트의 버튼과 닫기. */
    sealed interface CreditShortage : ChatRoomIntent

    data object CreditShortageCharge : CreditShortage

    data object CreditShortageAttendance : CreditShortage

    data object CreditShortageDismissed : CreditShortage

    /** 채팅 메뉴 안의 이프 내역. 시트를 닫지 않고 메뉴와 내역을 오간다. */
    sealed interface CreditHistory : ChatRoomIntent

    /** 이프 카드의 내역. 들어올 때마다 첫 페이지부터 다시 읽는다. */
    data object CreditHistoryOpened : CreditHistory

    /** 돌아가기, 뒤로가기나 시트 닫기로 내역을 떠났다. 다시 열면 메뉴부터 보인다. */
    data object CreditHistoryClosed : CreditHistory

    data object CreditHistoryRetried : CreditHistory

    /** 머리글의 새로고침. 받아 둔 뒷 페이지는 버리고 첫 페이지만 다시 읽는다. */
    data object CreditHistoryRefresh : CreditHistory

    /** 목록 끝에 닿았거나 다음 페이지 재시도를 눌렀다. */
    data object CreditHistoryLoadMore : CreditHistory
}

sealed interface ChatRoomEvent {
    data object LoadStarted : ChatRoomEvent

    data class ImageViewerChanged(
        val imageUrl: String?,
    ) : ChatRoomEvent

    data class Loaded(
        val storyId: String,
        val storyTitle: String,
        val prologue: String,
        val turns: List<ChatRoomTurn>,
        val suggestedInputs: List<String>,
        val model: String?,
        val longResponse: Boolean,
    ) : ChatRoomEvent

    data object LoadFailed : ChatRoomEvent

    data class PreferencesLoaded(
        val composer: ChatComposerState,
        val choicesEnabled: Boolean,
        val realtimeImageEnabled: Boolean,
        val hintUnseen: Boolean,
    ) : ChatRoomEvent

    data class ComposerChanged(
        val composer: ChatComposerState,
    ) : ChatRoomEvent

    data class ChoicesEnabledChanged(
        val enabled: Boolean,
    ) : ChatRoomEvent

    data class RealtimeImageEnabledChanged(
        val enabled: Boolean,
    ) : ChatRoomEvent

    data class LongResponseEnabledChanged(
        val enabled: Boolean,
    ) : ChatRoomEvent

    data class ModelsLoaded(
        val models: List<ChatModel>,
    ) : ChatRoomEvent

    data class ModelChanged(
        val model: String?,
    ) : ChatRoomEvent

    data class SendStarted(
        val userInput: String,
        val composer: ChatComposerState,
        val realtimeImage: Boolean,
    ) : ChatRoomEvent

    /**
     * 컴포저를 거치지 않는 생성의 진행 블록을 연다. 재생성, 입력 수정과 다른 곳에서 시작한 생성의 이어받기다.
     * [kind] 가 대신하는 턴이 있으면 그 턴을 진행 블록으로 **대체하고**, 입력 수정이면 그 뒤의 턴을 숨긴다.
     * 이어받는 생성은 서버 확정 목록과 함께 오므로 [turns] 도 같은 사건으로 바꾼다.
     */
    data class GenerationStarted(
        val turns: List<ChatRoomTurn>,
        val userInput: String,
        val realtimeImage: Boolean,
        val kind: GenerationKind,
    ) : ChatRoomEvent

    /** 다시 붙은 연결이 사건을 처음부터 다시 보낸다. 쌓아 둔 본문을 비운다. */
    data object StreamRestarted : ChatRoomEvent

    data class TokensAppended(
        val text: String,
    ) : ChatRoomEvent

    data class CharacterImageAppended(
        val name: String,
        val imageUrl: String,
    ) : ChatRoomEvent

    /** 확정 턴 목록과 진행 블록을 한 사건으로 바꾼다 — 두 사건으로 나누면 한 프레임 동안 화면이 수축한다. */
    data class TurnConfirmed(
        val turns: List<ChatRoomTurn>,
    ) : ChatRoomEvent

    data class TurnsRefreshed(
        val turns: List<ChatRoomTurn>,
    ) : ChatRoomEvent

    /** 진행 블록을 걷고 잠금을 푼다. 낙관적으로 붙였던 사용자 밴드도 함께 사라진다. */
    data object StreamCleared : ChatRoomEvent

    /** 잠금만 푼다. 응답은 다 받았는데 확정 목록을 읽지 못한 경우다. */
    data object StreamSettled : ChatRoomEvent

    data class ChoicesRequested(
        val turnId: Long,
    ) : ChatRoomEvent

    data class ChoicesFailed(
        val turnId: Long,
    ) : ChatRoomEvent

    data object DeleteStarted : ChatRoomEvent

    data object DeleteFailed : ChatRoomEvent

    data class CreditBalanceChanged(
        val balance: Long?,
    ) : ChatRoomEvent

    data class CreditShortageChanged(
        val sheet: CreditShortageUiState?,
    ) : ChatRoomEvent

    data class CreditHistoryChanged(
        val change: CreditHistoryChange,
    ) : ChatRoomEvent

    data object CreditHistoryClosed : ChatRoomEvent

    data class NewChatStartChanged(
        val inProgress: Boolean,
    ) : ChatRoomEvent

    data class ShareChanged(
        val inProgress: Boolean,
    ) : ChatRoomEvent

    data class Report(
        val change: StoryReportChange,
    ) : ChatRoomEvent

    data class SettingsChanged(
        val open: Boolean,
        val nudgeOpen: Boolean,
    ) : ChatRoomEvent

    data object TourOpened : ChatRoomEvent

    data class TourStepChanged(
        val index: Int,
    ) : ChatRoomEvent

    data object TourClosed : ChatRoomEvent

    data class EditingChanged(
        val editing: TurnEditing?,
    ) : ChatRoomEvent

    data class TurnConfirmChanged(
        val confirm: TurnConfirm?,
    ) : ChatRoomEvent

    data class ForkChanged(
        val inProgress: Boolean,
    ) : ChatRoomEvent
}

sealed interface ChatRoomEffect {
    /** [message] 가 null 이면 화면이 기본 문구를 쓴다. */
    data class ShowStreamFailure(
        val message: String?,
    ) : ChatRoomEffect

    /** 이프 부족 시트의 충전. 입력은 이 화면의 ViewModel 이 들고 있어 돌아오면 그대로 있다. */
    data object OpenCreditCharge : ChatRoomEffect

    /** 이프 부족 시트의 출석 결과. */
    data class ShowAttendanceOutcome(
        val outcome: AttendanceOutcome,
    ) : ChatRoomEffect

    /** 삭제가 끝났다. 화면이 안내하고 채팅 탭으로 돌아간다. */
    data object ChatDeleted : ChatRoomEffect

    /** 새 채팅이나 포크로 새 방이 만들어졌다. 화면이 지금 방을 새 방으로 바꿔 연다. */
    data class NavigateToChat(
        val chatId: String,
    ) : ChatRoomEffect

    data object ShowNewChatFailed : ChatRoomEffect

    data object ShowForkFailed : ChatRoomEffect

    /** 공유 링크가 발급됐다. 화면이 시트를 닫고 [turnCount] 를 넣은 문구와 함께 시스템 공유 시트로 보낸다. */
    data class ShareLink(
        val url: String,
        val turnCount: Int,
    ) : ChatRoomEffect

    data object ShowShareFailed : ChatRoomEffect

    data object ShowModelChangeFailed : ChatRoomEffect

    data object ShowLongResponseChangeFailed : ChatRoomEffect

    data object ShowDeleteFailed : ChatRoomEffect

    /** 응답 생성 중에 입력창을 눌렀다. 끝나면 입력할 수 있다고 알린다. */
    data object ShowComposerLocked : ChatRoomEffect

    data object ShowReportSubmitted : ChatRoomEffect

    data object ShowReportFailed : ChatRoomEffect
}

/**
 * 채팅방. 상세 조회 렌더에 더해 턴 진행(SSE)과 재생성, 입력 수정, 끊긴 생성의 이어받기, 포크, 추천 입력과
 * 선택지를 맡는다.
 *
 * 턴 진행, 재생성, 입력 수정, 이어받기가 확정 목록과 전송 잠금을 함께 바꾸므로 한 클래스에 둔다. 나누면 같은 정본을
 * 여러 곳이 고치게 된다.
 */
@Suppress("TooManyFunctions", "LargeClass")
@HiltViewModel(assistedFactory = ChatRoomViewModel.Factory::class)
class ChatRoomViewModel
    @AssistedInject
    constructor(
        @Assisted private val chatId: String,
        private val chatRepository: ChatRepository,
        private val reportRepository: ReportRepository,
        private val preferences: ChatPreferencesRepository,
        private val trialsRepository: TrialsRepository,
        private val creditPolicyRepository: CreditPolicyRepository,
        private val profileRepository: UserProfileRepository,
        attendance: AttendanceClaimer,
        creditTransactions: CreditTransactionReader,
        private val analytics: Analytics,
    ) : MviViewModel<ChatRoomIntent, ChatRoomUiState, ChatRoomEvent, ChatRoomEffect>(ChatRoomUiState()) {
        private var preferencesJob: Job? = null
        private var loadJob: Job? = null
        private var streamJob: Job? = null

        /** 신고 절차는 스토리 상세와 같아 공유 신고 컨트롤러가 소유한다. */
        private val report =
            StoryReportController(
                scope = viewModelScope,
                repository = reportRepository,
                analytics = analytics,
                source = ReportSource.CHAT,
                emit = { change -> dispatchEvent(ChatRoomEvent.Report(change)) },
                notify = { submitted ->
                    dispatchEffect(
                        if (submitted) ChatRoomEffect.ShowReportSubmitted else ChatRoomEffect.ShowReportFailed,
                    )
                },
            )

        /** 이프 부족 시트의 출석과 충전은 간편 제작과 같아 공유 컨트롤러가 소유한다. */
        private val creditShortage =
            CreditShortageController(
                scope = viewModelScope,
                attendance = attendance,
                profiles = profileRepository,
                emit = { sheet -> dispatchEvent(ChatRoomEvent.CreditShortageChanged(sheet)) },
                notify = { outcome -> dispatchEffect(ChatRoomEffect.ShowAttendanceOutcome(outcome)) },
            )

        /** 채팅 메뉴의 이프 내역은 이프 충전의 내역 탭과 같은 목록이라 공유 컨트롤러가 조회한다. */
        private val creditHistory =
            CreditHistoryController(
                scope = viewModelScope,
                reader = creditTransactions,
                emit = { change -> dispatchEvent(ChatRoomEvent.CreditHistoryChanged(change)) },
            )

        private var choicesJob: Job? = null
        private var choicesToggleJob: Job? = null
        private var regenerateCooldownJob: Job? = null
        private var deleteJob: Job? = null
        private var newChatJob: Job? = null
        private var shareJob: Job? = null
        private var tourJob: Job? = null
        private var realtimeImageNudgeJob: Job? = null
        private var realtimeImageNudgePending = false

        /**
         * 의도 처리기가 읽는 정본.
         *
         * `uiState` 를 읽어 다음 값을 만들지 않는다 — 사건은 별도 코루틴이 reduce 하므로 앞서 보낸
         * 사건이 아직 반영되지 않았을 수 있고, 그러면 빠르게 친 입력이나 방금 받은 선택지가 조용히
         * 어긋난다. 이 값들은 단일 소비자인 [handleIntent] 와 그것이 띄운 작업 안에서만 바뀐다.
         */
        private var composer = ChatComposerState()
        private var turns: List<ChatRoomTurn> = emptyList()
        private var suggestedInputs: List<String> = emptyList()
        private var choicesEnabled = true
        private var realtimeImageEnabled = false
        private var model: String? = null
        private var longResponse = false
        private var models: List<ChatModel> = emptyList()
        private var hintUnseen = false
        private var tourUnseen = false
        private var tourOpen = false

        /**
         * 따라가는 생성의 수명. 화면 잠금은 이 값이 열리고 끝나는 순간 같은 사건으로 바뀐다. [streamJob] 은 수신을
         * 끊어도 서버에서 생성이 이어지고 생성이 끝난 뒤에도 잠깐 살아 있어 가드로 쓰지 않는다.
         */
        private var generation: Generation = Generation.Idle

        private val isGenerating: Boolean
            get() = generation is Generation.Active

        /**
         * 앱이 보이는지. 끊는 순간에 받는 중이 아니었던 생성(삭제를 기다리거나 결과를 확정하는 중)도 나중에 이어받을 때
         * 이 값을 보고 받지 않는다. 화면이 보이기 전에 시작한 첫 진입의 수신을 멈추지 않도록 보이는 것으로 시작한다.
         */
        private var isForeground = true

        /** 채우기로 입력창에 넣어 둔 추천 원문. 전송에 성공하면 비운다. */
        private var filled: FilledSuggestion? = null

        /** 입력을 고치는 중인 턴. 수정이 완료돼야 비우고 실패와 거절에는 남겨 다시 보낼 수 있게 한다. */
        private var editing: TurnEditing? = null

        private var turnConfirm: TurnConfirm? = null

        /** 포크 요청 중인지. 성공한 뒤에는 방이 바뀔 때까지 켜 둔다. */
        private var isForking = false

        private val random = Random.Default

        private val suggestions: ChatSuggestions
            get() = chatSuggestions(turns.lastOrNull(), suggestedInputs, choicesEnabled)

        init {
            analytics.track(AnalyticsEvent.ChatViewed(chatId))
            preferencesJob =
                viewModelScope.launch {
                    composer = composer.convertTo(preferences.inputMode())
                    choicesEnabled = preferences.choicesEnabled()
                    realtimeImageEnabled = preferences.realtimeImageEnabled()
                    hintUnseen = !preferences.isChoicesHintSeen()
                    tourUnseen = !preferences.isChatTourSeen()
                    dispatchEvent(
                        ChatRoomEvent.PreferencesLoaded(
                            composer = composer,
                            choicesEnabled = choicesEnabled,
                            realtimeImageEnabled = realtimeImageEnabled,
                            hintUnseen = hintUnseen,
                        ),
                    )
                }
            viewModelScope.launch {
                profileRepository.profile.collect { profile ->
                    dispatchEvent(ChatRoomEvent.CreditBalanceChanged(profile?.creditBalance))
                }
            }
            load()
        }

        override suspend fun handleIntent(intent: ChatRoomIntent) {
            if (isForking && intent.isLockedWhileForking) return
            intent.analyticsEvent(chatId, composer)?.let(analytics::track)
            handleComposerAction(intent)
        }

        private suspend fun handleComposerAction(intent: ChatRoomIntent) {
            when (intent) {
                ChatRoomIntent.Retry -> load()

                ChatRoomIntent.SettingsOpened -> dispatchEvent(ChatRoomEvent.SettingsChanged(true, false))

                ChatRoomIntent.SettingsClosed -> dispatchEvent(ChatRoomEvent.SettingsChanged(false, false))

                ChatRoomIntent.RealtimeImageNudgeDismissed -> dispatchEvent(ChatRoomEvent.SettingsChanged(true, false))

                is ChatRoomIntent.PlainTextChanged -> updateComposer(composer.copy(plainText = intent.text))

                is ChatRoomIntent.BlockValueChanged ->
                    updateComposer(composer.copy(blocks = composer.blocks.updateBlock(intent.id, intent.value)))

                is ChatRoomIntent.BlockAdded ->
                    updateComposer(composer.copy(blocks = composer.blocks.addBlock(intent.type)))

                is ChatRoomIntent.BlockRemoved ->
                    updateComposer(composer.copy(blocks = composer.blocks.removeBlock(intent.id)))

                is ChatRoomIntent.InputModeChanged -> {
                    updateComposer(composer.convertTo(intent.mode))
                    preferences.setInputMode(intent.mode)
                }

                is ChatRoomIntent.ChoicesEnabledChanged -> {
                    choicesEnabled = intent.enabled
                    // 끄면 그리지도 만들지도 않는다. 켜는 순간은 생성 시점 중 하나다.
                    choicesJob?.cancel()
                    dispatchEvent(ChatRoomEvent.ChoicesEnabledChanged(intent.enabled))
                    preferences.setChoicesEnabled(intent.enabled)
                    // 켜기·끄기를 연타하면 그때마다 생성 요청이 나간다. 스위치는 바로 바꾸되
                    // 생성은 손이 멈춘 뒤 마지막 값으로만 한 번 보낸다.
                    choicesToggleJob?.cancel()
                    choicesToggleJob =
                        viewModelScope.launch {
                            delay(CHOICES_TOGGLE_DEBOUNCE_MILLIS)
                            generateChoices()
                        }
                }

                is ChatRoomIntent.RealtimeImageEnabledChanged -> {
                    realtimeImageEnabled = intent.enabled
                    dispatchEvent(ChatRoomEvent.RealtimeImageEnabledChanged(intent.enabled))
                    preferences.setRealtimeImageEnabled(intent.enabled)
                }

                ChatRoomIntent.Sent -> {
                    val userInput = composer.toUserInput()
                    val origin = composerOrigin(userInput, filled)
                    startTurn(userInput, inputMode = composer.mode.messageInputMode) { realtimeImage ->
                        chatRepository.turnStream(chatId, userInput, origin, realtimeImage, turns.lastOrNull()?.id)
                    }
                }

                else -> handleRoomAction(intent)
            }
        }

        private suspend fun handleRoomAction(intent: ChatRoomIntent) {
            when (intent) {
                is ChatRoomIntent.OpenCharacterImage ->
                    if (isAllowedCharacterImageUrl(intent.imageUrl)) {
                        analytics.track(AnalyticsEvent.ChatCharacterImageClicked(chatId))
                        dispatchEvent(ChatRoomEvent.ImageViewerChanged(intent.imageUrl))
                    }

                ChatRoomIntent.CloseImageViewer -> dispatchEvent(ChatRoomEvent.ImageViewerChanged(null))

                ChatRoomIntent.DeleteConfirmed -> delete()

                ChatRoomIntent.Backgrounded, ChatRoomIntent.Foregrounded ->
                    onForegroundChanged(foreground = intent == ChatRoomIntent.Foregrounded)

                is ChatRoomIntent.LongResponseEnabledChanged -> changeLongResponse(intent.enabled)

                is ChatRoomIntent.ModelSelected -> changeModel(intent.model)

                // 실패는 캐시된 잔액을 그대로 두는 것으로 흡수한다.
                ChatRoomIntent.MenuOpened -> viewModelScope.launch { profileRepository.refresh() }

                ChatRoomIntent.NewChatRequested -> startNewChat()

                ChatRoomIntent.ShareRequested -> share()

                is ChatRoomIntent.Report ->
                    report.handle(
                        intent.action,
                        uiState.value.storyId.takeIf { uiState.value.hasStory },
                        uiState.value.report,
                    )

                else -> handleTurnAction(intent)
            }
        }

        /** 확정 턴의 버튼과 그 확인 창. 다시 생성, 입력 수정과 포크다. */
        private suspend fun handleTurnAction(intent: ChatRoomIntent) {
            when (intent) {
                is ChatRoomIntent.RegenerateRequested -> requestRegenerate(intent.turnId)

                is ChatRoomIntent.EditRequested -> openEditor(intent.turnId)

                is ChatRoomIntent.EditDraftChanged ->
                    editing?.let { current -> updateEditing(current.copy(draft = intent.text)) }

                ChatRoomIntent.EditCancelled -> updateEditing(null)

                ChatRoomIntent.EditSubmitted -> submitEdit()

                is ChatRoomIntent.ForkRequested -> requestFork(intent.turnId)

                ChatRoomIntent.TurnConfirmAccepted -> acceptTurnConfirm()

                ChatRoomIntent.TurnConfirmDismissed -> showTurnConfirm(null)

                else -> handleSuggestion(intent)
            }
        }

        private suspend fun handleCreditShortage(intent: ChatRoomIntent.CreditShortage) {
            when (intent) {
                ChatRoomIntent.CreditShortageCharge -> {
                    analytics.track(AnalyticsEvent.CreditShortageChargeButtonClicked(CreditShortageTrigger.CHAT_TURN))
                    creditShortage.charge {
                        dispatchEffect(ChatRoomEffect.OpenCreditCharge)
                        true
                    }
                }

                ChatRoomIntent.CreditShortageAttendance -> {
                    analytics.track(
                        AnalyticsEvent.CreditShortageAttendanceButtonClicked(CreditShortageTrigger.CHAT_TURN),
                    )
                    creditShortage.claimAttendance()
                }

                ChatRoomIntent.CreditShortageDismissed -> creditShortage.dismiss()
            }
        }

        private suspend fun handleCreditHistory(intent: ChatRoomIntent.CreditHistory) {
            when (intent) {
                ChatRoomIntent.CreditHistoryOpened, ChatRoomIntent.CreditHistoryRetried -> creditHistory.load()

                ChatRoomIntent.CreditHistoryLoadMore ->
                    uiState.value.creditHistory?.let { history -> creditHistory.loadMore(history) }

                ChatRoomIntent.CreditHistoryRefresh ->
                    uiState.value.creditHistory?.let { history -> creditHistory.refresh(history) }

                // 읽던 페이지를 먼저 버린다. 닫은 뒤 늦게 온 응답이 내역 화면을 되살리지 않는다.
                ChatRoomIntent.CreditHistoryClosed -> {
                    creditHistory.cancel()
                    dispatchEvent(ChatRoomEvent.CreditHistoryClosed)
                }
            }
        }

        /** 시트를 연다. 보낸 입력은 이미 컴포저에 그대로 있거나 되돌아가 있다. */
        private suspend fun showCreditShortage() {
            analytics.track(AnalyticsEvent.CreditShortageShown(CreditShortageTrigger.CHAT_TURN))
            creditShortage.open()
        }

        /** 클릭은 확인 전에 센다. 확인 창을 닫아도 버튼을 누른 것이다. */
        private suspend fun requestRegenerate(turnId: Long) {
            // 화면이 본 마지막 턴과 지금 마지막 턴이 다르면 낡은 클릭이다.
            val turn = turns.lastOrNull()?.takeIf { last -> last.id == turnId } ?: return
            analytics.track(AnalyticsEvent.RegenerateTurnButtonClicked(chatId, turnNumber = turns.size))
            if (canConfirmGeneration()) showTurnConfirm(TurnConfirm.Regenerate(turn.id))
        }

        private suspend fun regenerate(turnId: Long) {
            val turn = turns.lastOrNull()?.takeIf { last -> last.id == turnId } ?: return
            startTurn(userInput = turn.userInput, kind = GenerationKind.Regenerate(turn.id)) { realtimeImage ->
                chatRepository.regenerateTurn(chatId, turn.id, realtimeImage)
            }
        }

        private suspend fun openEditor(turnId: Long) {
            // 생성 중에는 버튼이 잠겨 있다. 접근성 서비스의 반복 클릭도 같이 버린다.
            if (isGenerating) return
            val index = turns.indexOfFirst { turn -> turn.id == turnId }
            if (index == -1) return
            analytics.track(AnalyticsEvent.ChatEditButtonClicked(chatId, turnNumber = index + 1))
            updateEditing(TurnEditing(turnId = turnId, draft = turns[index].userInput))
        }

        /** 앞뒤 공백을 뺀 입력을 보낸다. 확인 창은 뒤 턴이 사라지는지에 따라 문구와 색이 다르다. */
        private suspend fun submitEdit() {
            val current = editing ?: return
            val index = turns.indexOfFirst { turn -> turn.id == current.turnId }
            if (index == -1 || !canSubmitEdit(turns[index].userInput, current.draft)) return
            if (!canConfirmGeneration()) return
            showTurnConfirm(
                TurnConfirm.Edit(
                    turnId = current.turnId,
                    userInput = current.draft.trim(),
                    laterTurnCount = turns.lastIndex - index,
                ),
            )
        }

        private suspend fun edit(confirm: TurnConfirm.Edit) {
            startTurn(userInput = confirm.userInput, kind = GenerationKind.Edit(confirm.turnId)) { realtimeImage ->
                chatRepository.editTurn(chatId, confirm.turnId, confirm.userInput, realtimeImage)
            }
        }

        private suspend fun requestFork(turnId: Long) {
            if (isGenerating) return
            val index = turns.indexOfFirst { turn -> turn.id == turnId }
            if (index == -1) return
            analytics.track(AnalyticsEvent.ChatForkButtonClicked(chatId, turnNumber = index + 1))
            showTurnConfirm(TurnConfirm.Fork(turnId))
        }

        /** 성공하면 화면이 지금 방을 새 방으로 바꿔 열므로 새 채팅처럼 잠금을 풀지 않는다. */
        private suspend fun fork(turnId: Long) {
            // 확인 창이 그려지기 전에 전송이 끼어들 수 있다. 그 응답은 방이 바뀌며 사라진다.
            if (isGenerating) return
            isForking = true
            dispatchEvent(ChatRoomEvent.ForkChanged(inProgress = true))
            viewModelScope.launch {
                when (val result = chatRepository.forkChat(chatId, turnId)) {
                    is DomainResult.Success -> dispatchEffect(ChatRoomEffect.NavigateToChat(result.value.id))

                    is DomainResult.Failure -> {
                        isForking = false
                        dispatchEvent(ChatRoomEvent.ForkChanged(inProgress = false))
                        dispatchEffect(ChatRoomEffect.ShowForkFailed)
                    }
                }
            }
        }

        /**
         * 이프를 쓰는 생성의 확인 창을 열어도 되는지. 생성 중이면 버리고, 이프가 확실히 모자라면 확인 없이
         * 시트를 연다. 확인한 뒤에 모자란다고 알리면 조작 하나를 헛되이 시킨다.
         */
        private suspend fun canConfirmGeneration(): Boolean {
            if (isGenerating) return false
            if (isCreditShort()) {
                showCreditShortage()
                return false
            }
            return true
        }

        private suspend fun acceptTurnConfirm() {
            // 연타로 두 번 들어온 확정은 이미 닫힌 창의 것이다.
            val confirm = turnConfirm ?: return
            showTurnConfirm(null)
            when (confirm) {
                is TurnConfirm.Regenerate -> regenerate(confirm.turnId)
                is TurnConfirm.Edit -> edit(confirm)
                is TurnConfirm.Fork -> fork(confirm.turnId)
            }
        }

        private suspend fun showTurnConfirm(confirm: TurnConfirm?) {
            turnConfirm = confirm
            dispatchEvent(ChatRoomEvent.TurnConfirmChanged(confirm))
        }

        private suspend fun updateEditing(next: TurnEditing?) {
            editing = next
            dispatchEvent(ChatRoomEvent.EditingChanged(next))
        }

        private suspend fun updateComposer(next: ChatComposerState) {
            composer = next
            dispatchEvent(ChatRoomEvent.ComposerChanged(next))
        }

        private fun load() {
            if (loadJob?.isActive == true) return
            loadJob =
                viewModelScope.launch {
                    dispatchEvent(ChatRoomEvent.LoadStarted)
                    if (models.isEmpty()) loadModels()
                    // 힌트 노출 판정이 기기 설정에 기대므로 설정을 먼저 읽는다.
                    preferencesJob?.join()
                    // 화면에 들어올 때마다 새로 읽는다. 나가 있는 동안 서버가 생성을 이어 가므로 이전에 받은 상세로는
                    // 생성 중인 턴과 새로 저장된 턴을 알 수 없다.
                    when (val result = chatRepository.chatDetail(chatId)) {
                        is DomainResult.Success -> {
                            turns = result.value.turns.map { turn -> turn.toUi() }
                            suggestedInputs = result.value.suggestedInputs
                            model = result.value.model
                            longResponse = result.value.longResponse
                            dispatchEvent(
                                ChatRoomEvent.Loaded(
                                    storyId = result.value.storyId,
                                    storyTitle = result.value.storyTitle,
                                    prologue = result.value.prologue,
                                    turns = turns,
                                    suggestedInputs = suggestedInputs,
                                    model = model,
                                    longResponse = longResponse,
                                ),
                            )
                            // 화면을 떠나도 서버는 생성을 마치고 체험을 쓰는데, 떠난 화면은 그 완료를 보지 못한다.
                            // 비용 배지와 잔액 선검사가 낡은 체험 잔여를 보지 않게 들어올 때 다시 읽는다.
                            viewModelScope.launch { trialsRepository.refresh() }
                            // 보이는 순간 열람으로 기록한다. 상태는 그대로 둬 이 방에서는 계속 보인다.
                            if (hintUnseen && turns.isEmpty()) preferences.markChoicesHintSeen()
                            val generating = result.value.generatingTurn
                            if (generating != null) {
                                // 들어오자마자 생성 중 화면을 보이고 이어받는다. 입력은 받는 동안과 같이 잠긴다.
                                streamJob = viewModelScope.launch { follow(first = null, generating = generating) }
                            } else {
                                // 나가 있는 동안 저장된 턴은 선택지 없이 남아 있을 수 있다.
                                generateChoices()
                            }
                            if (turns.isEmpty()) scheduleTour()
                        }

                        is DomainResult.Failure -> {
                            analytics.track(AnalyticsEvent.ChatLoadErrorShown(chatId))
                            dispatchEvent(ChatRoomEvent.LoadFailed)
                        }
                    }
                }
        }

        /**
         * 채팅을 지운다.
         *
         * **확정하기 전에 진행 중인 생성과 선택지 생성을 끊는다.** 결과를 확정하는 중이어도 끊는다. 지운 채팅에
         * 턴을 계속 붙이면 서버가 거절하고, 그 실패 안내가 삭제 안내와 겹쳐 뜬다. 삭제에 실패하면 끊은 작업을 서버
         * 상태에 다시 맞춘다.
         *
         * 없는 채팅(404)은 데이터 계층이 이미 성공으로 접어 준다.
         */
        private fun delete() {
            if (deleteJob?.isActive == true) return
            val interrupted = generation as? Generation.Active
            // 끊긴 생성은 잠근 채 확정 단계로 둔다. 백그라운드 복귀가 되살리지 않고 삭제 결과가 다음을 정한다.
            interrupted?.let { active -> generation = active.copy(phase = Generation.Phase.SETTLING) }
            val choicesInterrupted = choicesJob?.isActive == true
            streamJob?.cancel()
            choicesJob?.cancel()
            realtimeImageNudgeJob?.cancel()
            realtimeImageNudgePending = false
            deleteJob =
                viewModelScope.launch {
                    dispatchEvent(ChatRoomEvent.DeleteStarted)
                    when (chatRepository.deleteChat(chatId)) {
                        is DomainResult.Success -> dispatchEffect(ChatRoomEffect.ChatDeleted)

                        is DomainResult.Failure -> {
                            dispatchEvent(ChatRoomEvent.DeleteFailed)
                            dispatchEffect(ChatRoomEffect.ShowDeleteFailed)
                            if (interrupted != null) {
                                streamJob = viewModelScope.launch { resyncGeneration(interrupted.kind) }
                            } else if (choicesInterrupted) {
                                generateChoices()
                            }
                        }
                    }
                }
        }

        /**
         * 삭제가 끊은 생성을 상세로 다시 맞춘다. 생성 중이면 이어받고, 끝났으면 진행 블록을 걷고 확정 목록을 보인다.
         * 상세를 읽지 못해도 잠금은 푼다. 결과를 모르는 채 끊겼고 삭제 실패를 이미 알렸으므로 실패 안내는 띄우지 않는다.
         */
        private suspend fun resyncGeneration(kind: GenerationKind) {
            val detail = reloadTurns()
            val generating = detail?.generatingTurn
            if (generating != null) {
                follow(first = null, generating = generating)
                return
            }
            // 끊긴 동안 끝난 생성이 체험과 이프를 썼을 수 있다.
            refreshCredits()
            endWithTurns(detail)
            // 고친 턴이 새 턴으로 바뀌었으면 편집기가 붙을 자리가 없다.
            val replaced = turns.none { turn -> turn.id == kind.replacingTurnId }
            if (kind is GenerationKind.Edit && editing?.turnId == kind.turnId && replaced) updateEditing(null)
        }

        /**
         * 같은 스토리로 채팅을 하나 더 만든다. 성공하면 화면이 지금 방을 새 방으로 바꿔 열므로 잠금은 풀지
         * 않는다 — 이동 중에 항목이 되살아나 두 번째 방이 만들어지면 안 된다.
         */
        private suspend fun startNewChat() {
            val state = uiState.value
            if (!state.hasStory) return
            val storyId = state.storyId ?: return
            if (newChatJob?.isActive == true) return
            dispatchEvent(ChatRoomEvent.NewChatStartChanged(inProgress = true))
            newChatJob =
                viewModelScope.launch {
                    when (val result = chatRepository.createChat(storyId)) {
                        is DomainResult.Success -> dispatchEffect(ChatRoomEffect.NavigateToChat(result.value.id))

                        is DomainResult.Failure -> {
                            dispatchEvent(ChatRoomEvent.NewChatStartChanged(inProgress = false))
                            dispatchEffect(ChatRoomEffect.ShowNewChatFailed)
                        }
                    }
                }
        }

        /** 모델 목록은 방을 그리는 데 꼭 필요하지 않아 실패해도 방을 열고, 다시 시도할 때 함께 다시 읽는다. */
        private fun loadModels() {
            viewModelScope.launch {
                val loaded = chatRepository.chatModels().valueOrNull() ?: return@launch
                models = loaded
                dispatchEvent(ChatRoomEvent.ModelsLoaded(loaded))
            }
        }

        /**
         * 고른 모델을 먼저 보이고 서버에 저장한다. 저장에 실패하면 그 사이 다른 모델을 고르지 않았을 때만
         * 되돌린다 — 나중 선택을 앞선 실패가 덮으면 안 된다.
         */
        private suspend fun changeModel(next: String) {
            val previous = model
            if (next == previous) return
            model = next
            dispatchEvent(ChatRoomEvent.ModelChanged(next))
            viewModelScope.launch {
                if (chatRepository.changeModel(chatId, next) is DomainResult.Failure && model == next) {
                    model = previous
                    dispatchEvent(ChatRoomEvent.ModelChanged(previous))
                    dispatchEffect(ChatRoomEffect.ShowModelChangeFailed)
                }
            }
        }

        /** 모델과 같이 먼저 보이고 저장하며, 실패하면 그 사이 다시 바꾸지 않았을 때만 되돌린다. */
        private suspend fun changeLongResponse(next: Boolean) {
            if (next == longResponse) return
            longResponse = next
            dispatchEvent(ChatRoomEvent.LongResponseEnabledChanged(next))
            viewModelScope.launch {
                if (chatRepository.changeLongResponse(chatId, next) is DomainResult.Failure && longResponse == next) {
                    longResponse = !next
                    dispatchEvent(ChatRoomEvent.LongResponseEnabledChanged(!next))
                    dispatchEffect(ChatRoomEffect.ShowLongResponseChangeFailed)
                }
            }
        }

        /** 발급은 서버가 멱등이라 연타를 막는 것은 요청을 아끼기 위해서다. 실패해도 시트는 남아 다시 누를 수 있다. */
        private suspend fun share() {
            if (shareJob?.isActive == true) return
            val turnCount = turns.size
            analytics.track(AnalyticsEvent.ChatShareButtonClicked(chatId, turnNumber = turnCount))
            dispatchEvent(ChatRoomEvent.ShareChanged(inProgress = true))
            shareJob =
                viewModelScope.launch {
                    val result = chatRepository.createShareLink(chatId)
                    dispatchEvent(ChatRoomEvent.ShareChanged(inProgress = false))
                    when (result) {
                        is DomainResult.Success -> dispatchEffect(ChatRoomEffect.ShareLink(result.value, turnCount))

                        is DomainResult.Failure -> dispatchEffect(ChatRoomEffect.ShowShareFailed)
                    }
                }
        }

        private suspend fun handleSuggestion(intent: ChatRoomIntent) {
            when (intent) {
                // 추천 문장은 입력창을 거치지 않고 바로 보낸다.
                is ChatRoomIntent.SuggestionSent -> {
                    val current = suggestions
                    val text =
                        current.items
                            .getOrNull(intent.position)
                            ?.trim()
                            .orEmpty()
                    if (text.isEmpty()) return
                    val userInput = normalizeSuggestion(text)
                    val origin = choiceOrigin(intent.position, current.sourceTurnId)
                    analytics.track(
                        AnalyticsEvent.ChoiceOptionSelected(chatId, turns.nextTurnNumber(), intent.position),
                    )
                    startTurn(userInput, inputMode = MessageInputMode.CHOICE) { realtimeImage ->
                        chatRepository.turnStream(chatId, userInput, origin, realtimeImage, turns.lastOrNull()?.id)
                    }
                }

                is ChatRoomIntent.SuggestionFilled -> {
                    val current = suggestions
                    val text = current.items.getOrNull(intent.position) ?: return
                    analytics.track(
                        AnalyticsEvent.ChoiceFillButtonClicked(chatId, turns.nextTurnNumber(), intent.position),
                    )
                    filled =
                        FilledSuggestion(
                            text = text,
                            position = intent.position,
                            sourceTurnId = current.sourceTurnId,
                        )
                    updateComposer(composer.filledWith(text))
                }

                ChatRoomIntent.LockedComposerTapped ->
                    if (isGenerating) dispatchEffect(ChatRoomEffect.ShowComposerLocked)

                ChatRoomIntent.RandomSuggestionSent ->
                    randomSuggestionPosition(suggestions.items, random)?.let { position ->
                        handleSuggestion(ChatRoomIntent.SuggestionSent(position))
                    }

                ChatRoomIntent.ChoicesRetried -> generateChoices()

                is ChatRoomIntent.CreditShortage -> handleCreditShortage(intent)

                is ChatRoomIntent.CreditHistory -> handleCreditHistory(intent)

                else -> handleTour(intent)
            }
        }

        /**
         * 첫 진입 안내 투어를 연다. 화면이 그려진 직후에 딤이 깔리지 않게 잠깐 두되, 사용자가 전송을 시도하기
         * 전에는 떠야 해서 짧다.
         *
         * 그 사이 전송이 나가 턴이 생기면 이 방에서는 건너뛰고 기록도 남기지 않는다 — 다음 새 채팅에서 연다.
         */
        private fun scheduleTour() {
            if (!tourUnseen || tourJob?.isActive == true) return
            tourJob =
                viewModelScope.launch {
                    delay(TOUR_OPEN_DELAY_MILLIS)
                    if (!tourUnseen || isGenerating || turns.isNotEmpty()) return@launch
                    tourUnseen = false
                    tourOpen = true
                    analytics.track(AnalyticsEvent.ChatTourShown(chatId))
                    dispatchEvent(ChatRoomEvent.TourOpened)
                    // 여는 순간 기록한다. 끝까지 보지 않고 나가도 다시 띄우지 않는다.
                    preferences.markChatTourSeen()
                }
        }

        private suspend fun handleTour(intent: ChatRoomIntent) {
            // 닫힌 뒤에 늦게 도착한 조작이다.
            if (!tourOpen) return
            when (intent) {
                is ChatRoomIntent.TourStepShown -> {
                    analytics.track(AnalyticsEvent.ChatTourStepViewed(chatId, intent.index, intent.step.wire))
                    dispatchEvent(ChatRoomEvent.TourStepChanged(intent.index))
                }

                ChatRoomIntent.TourCompleted -> {
                    analytics.track(AnalyticsEvent.ChatTourCompleted(chatId))
                    closeTour()
                }

                is ChatRoomIntent.TourSkipped -> {
                    analytics.track(AnalyticsEvent.ChatTourSkipButtonClicked(chatId, intent.index))
                    closeTour()
                }

                else -> Unit
            }
        }

        private suspend fun closeTour() {
            tourOpen = false
            dispatchEvent(ChatRoomEvent.TourClosed)
        }

        /**
         * 턴 하나를 연다.
         *
         * **진행 중인 생성을 직접 확인해 두 번째 요청을 버린다.** 버튼을 잠그는 것만으로는 연타와
         * 접근성 서비스의 반복 클릭을 막지 못하고, 턴은 되돌릴 수 없는 쓰기다.
         *
         * [stream] 은 지금 설정의 실시간 이미지 값을 받는다. 요청과 진행 블록이 같은 스냅샷을 쓰게 하려고
         * 여기서 한 번만 읽는다.
         */
        private suspend fun startTurn(
            userInput: String,
            kind: GenerationKind = GenerationKind.Continue,
            inputMode: MessageInputMode? = null,
            stream: (realtimeImage: Boolean) -> Flow<ChatStreamEvent>,
        ) {
            // 스트림을 만들기 전에 막는다. 진행 중에 또 만들면 버린 요청이 서버 기록에 남는다.
            if (isGenerating) return
            // 스트림이 끝난 직후의 재생성 연타는 곧바로 또 보낸다. 이어쓰기는 새 입력이라 막지 않는다.
            if (kind != GenerationKind.Continue && regenerateCooldownJob?.isActive == true) return
            if (userInput.isBlank()) return
            if (isCreditShort()) {
                // 서버도 402 로 막지만, 그 뒤에 되돌리면 보낸 모습이 잠깐 보였다 사라진다. 아는 잔액으로
                // 먼저 걸러 컴포저를 건드리지 않는다.
                showCreditShortage()
                return
            }
            // 실제로 열리는 턴만 센다 — 잠금·빈 입력으로 걸러진 탭은 전송이 아니다.
            if (inputMode != null) {
                analytics.track(AnalyticsEvent.MessageInputSubmitted(chatId, turns.nextTurnNumber(), inputMode))
            }

            // 상태를 바꾸기 전에 만든다 — 출처 판정이 아직 비우지 않은 채우기 기억을 봐야 한다.
            val realtimeImage = realtimeImageEnabled
            val events = stream(realtimeImage)
            // 이어쓰기만 컴포저를 비운다. 재생성과 입력 수정은 쓰던 초안을 건드리지 않는다.
            // 다음 턴의 입력이 앞 턴에서 채운 문장과 대조되면 안 된다.
            val sent = if (kind == GenerationKind.Continue) SentInput(composer = composer, filled = filled) else null
            if (sent != null) {
                filled = null
                composer = composer.cleared()
            }
            generation = Generation.Active(kind, Generation.Phase.RECEIVING, sent)
            choicesJob?.cancel()
            realtimeImageNudgeJob?.cancel()
            streamJob =
                viewModelScope.launch {
                    dispatchEvent(
                        if (kind == GenerationKind.Continue) {
                            ChatRoomEvent.SendStarted(
                                userInput = userInput,
                                composer = composer,
                                realtimeImage = realtimeImage,
                            )
                        } else {
                            ChatRoomEvent.GenerationStarted(
                                turns = turns,
                                userInput = userInput,
                                realtimeImage = realtimeImage,
                                kind = kind,
                            )
                        },
                    )
                    follow(first = events, generating = null)
                    regenerateCooldownJob = viewModelScope.launch { delay(REGENERATE_COOLDOWN_MILLIS) }
                }
        }

        /**
         * 백그라운드에서는 기기가 프로세스를 얼리거나 연결을 끊어 재연결이 헛돌고, 그 실패 안내가 돌아온 화면에
         * 뜬다. 방을 나갈 때처럼 수신만 멈추고(서버는 생성을 계속한다) 돌아오면 상세로 다시 맞춘다. 결과를 확정하는
         * 중에는 끊지 않고, 확정이 다른 생성으로 이어지면 그 생성을 받지 않고 멈춘다.
         */
        private fun onForegroundChanged(foreground: Boolean) {
            isForeground = foreground
            val active = generation as? Generation.Active ?: return
            if (!foreground && active.phase == Generation.Phase.RECEIVING) {
                streamJob?.cancel()
                generation = active.copy(phase = Generation.Phase.PAUSED)
            } else if (foreground && active.phase == Generation.Phase.PAUSED) {
                generation = active.copy(phase = Generation.Phase.SETTLING)
                streamJob =
                    viewModelScope.launch {
                        // 나가 있는 동안의 결과를 모르니 끝내 받지 못한 것과 같이 상세로 판단하되, 같은 생성도 다시
                        // 따라간다. 받는 동안 확정 목록은 바뀌지 않아 지금 목록이 기준이다.
                        settleLost(active.kind, lostGenerationId = null, baseTurnCount = turns.size)
                            ?.let { generating -> follow(first = null, generating = generating) }
                    }
            }
        }

        /**
         * 생성을 끝까지 따라가 결과로 화면을 확정한다. 끝난 자리에서 다른 생성이 진행 중이면 그 생성을
         * 이어받는다.
         *
         * 방을 나가면 수신만 멈춘다. 이 작업이 취소될 뿐 서버는 생성을 계속하고, 다시 들어오면 상세의
         * 생성 중인 턴으로 이어받는다.
         *
         * @param first 처음 연결. `null` 이면 [generating] 에 재연결부터 붙는다
         */
        private suspend fun follow(
            first: Flow<ChatStreamEvent>?,
            generating: GeneratingTurn?,
        ) {
            var connection = first
            var next = generating
            while (true) {
                if (next != null) {
                    beginResume(next)
                    // 백그라운드라 멈춰 둔 생성은 돌아올 때 상세로 다시 맞춘다. 그 사이 돌아왔으면 복귀가 이미 맡았다.
                    if ((generation as? Generation.Active)?.phase != Generation.Phase.RECEIVING) return
                }
                // 끊긴 뒤 새 턴이 저장됐는지 가리는 기준이다. 받는 동안 확정 목록은 바뀌지 않는다.
                val baseTurnCount = turns.size
                val end =
                    followGeneration(
                        first = connection,
                        generationId = next?.generationId,
                        resume = { generationId -> chatRepository.resumeGeneration(chatId, generationId) },
                        findGenerationId = {
                            chatRepository.chatDetail(chatId).map { detail -> detail.generatingTurn?.generationId }
                        },
                        onEvent = { event -> event.progressEvent()?.let { progress -> dispatchEvent(progress) } },
                    )
                // 취소되면 여기 오지 않아 끊은 쪽이 정한 단계가 남는다.
                val active = (generation as Generation.Active).copy(phase = Generation.Phase.SETTLING)
                generation = active
                next = settle(end, active, baseTurnCount) ?: return
                connection = null
            }
        }

        private suspend fun beginResume(target: GeneratingTurn) {
            val kind = target.kind
            val phase = if (isForeground) Generation.Phase.RECEIVING else Generation.Phase.PAUSED
            generation = Generation.Active(kind, phase)
            choicesJob?.cancel()
            realtimeImageNudgeJob?.cancel()
            dispatchEvent(
                ChatRoomEvent.GenerationStarted(
                    turns = turns,
                    userInput = target.userInput,
                    // 서버가 알려 주지 않아 지금 설정을 따른다. 진행 블록의 로딩 모양에만 쓰인다.
                    realtimeImage = realtimeImageEnabled,
                    kind = kind,
                ),
            )
        }

        /**
         * 아는 잔액이 이번 턴 비용에 못 미치는지. 잔액이나 정책을 모르면 막지 않는다. 체험만 모르면 체험을
         * 빼고 적용가로 판단한다. 판단은 서버 몫이고, 여기서 막는 것은 모자랄 때 왕복을 줄이는 것뿐이다.
         */
        private fun isCreditShort(): Boolean {
            val balance = profileRepository.profile.value?.creditBalance ?: return false
            val selected = models.firstOrNull { candidate -> candidate.code == model }
            val cost =
                chatTurnCost(
                    selected?.turnCost,
                    model,
                    creditPolicyRepository.policy.value,
                    trialsRepository.trials.value,
                    realtimeImageEnabled,
                    promotionTurnCost = selected?.promotionTurnCost,
                )
            val required = cost.discounted ?: cost.withoutTrials ?: return false
            return balance < required
        }

        /**
         * 끝난 결과로 화면을 확정한다. 이어받을 다른 생성이 있으면 돌려준다.
         *
         * 잠금은 확정에 필요한 조회가 모두 끝난 뒤 [endGeneration] 으로 푼다. 먼저 풀면 그 사이 누른 전송이
         * 가드에 막혀 조용히 사라지고, 다른 생성을 이어받는 경우 화면이 풀렸다 다시 잠긴다.
         */
        private suspend fun settle(
            end: GenerationEnd,
            active: Generation.Active,
            baseTurnCount: Int,
        ): GeneratingTurn? =
            when (end) {
                GenerationEnd.Completed -> {
                    completeTurn(active.kind, reloadTurns())
                    null
                }

                is GenerationEnd.Failed -> {
                    failTurn(active, end.message)
                    null
                }

                is GenerationEnd.Rejected -> settleRejected(active, end.error)

                is GenerationEnd.Lost -> settleLost(active.kind, end.generationId, baseTurnCount)
            }

        /**
         * 턴이 저장됐다. [detail] 을 읽지 못했으면 이어쓰기는 **진행 블록을 걷지 않고 잠금만 푼다.** 턴은 이미
         * 저장됐으므로 블록을 지우면 방금 받은 이야기가 화면에서 사라진다.
         */
        private suspend fun completeTurn(
            kind: GenerationKind,
            detail: ChatDetail?,
        ) {
            // 완료 순간의 설정으로 판단한다. 저장을 기다리는 중 토글이 바뀌어도 다시 판단하지 않는다.
            val imageWasEnabled = realtimeImageEnabled
            if (kind == GenerationKind.Continue && preferences.recordCompletedTurn() == NUDGE_TURN_COUNT) {
                realtimeImageNudgePending = !imageWasEnabled
            }
            refreshCredits()
            if (detail != null) {
                endGeneration(ChatRoomEvent.TurnConfirmed(turns))
                // 고친 턴은 새 턴으로 바뀌어 편집기가 붙을 자리가 없다.
                if (kind is GenerationKind.Edit && editing?.turnId == kind.turnId) updateEditing(null)
                generateChoices()
            } else {
                // 재생성과 입력 수정은 대상 턴이 목록에 그대로 있어 블록만 걷으면 기존 본문이 돌아온다.
                endGeneration(
                    if (kind == GenerationKind.Continue) ChatRoomEvent.StreamSettled else ChatRoomEvent.StreamCleared,
                )
                dispatchEffect(ChatRoomEffect.ShowStreamFailure(null))
            }
        }

        /**
         * 서버가 생성을 실패로 끝냈다(`error` 사건).
         *
         * **블록을 걷는 것이 곧 복원이다.** 이어쓰기면 낙관적으로 붙였던 밴드가 사라지고, 재생성이면 자리를 지키고
         * 있던 대상 턴이, 입력 수정이면 숨겼던 뒤의 턴과 고치던 입력이 그대로 다시 보인다. 실패로 끝나도 저장된 턴이
         * 있을 수 있어 확정 상태를 다시 읽은 뒤 알린다.
         */
        private suspend fun failTurn(
            active: Generation.Active,
            message: String?,
        ) {
            val detail = reloadTurns()
            restoreSent(active.sent)
            endWithTurns(detail)
            showStreamFailure(active.kind, message)
        }

        /**
         * 처음 연결이 열리지 못했다. 402 는 이프 안내로 끝난다.
         *
         * 그 밖에는 요청이 서버에 닿았거나 다른 곳의 생성과 부딪혔을 수 있어 상세를 다시 읽고, 생성이
         * 진행 중이면 잠금을 풀지 않고 그 생성을 이어받는다. 409 는 서버가 받지 않은 요청이라 안내 없이 최신 상태만
         * 보인다. 생성 중(`CHAT_TURN_IN_PROGRESS`)이면 상세에 생성 중인 턴이 있어 이어받고, 낡은 화면
         * (`CHAT_TURN_STALE`)이나 엔딩 도달(`CHAT_ENDED`)이면 최신 턴이 보인다.
         */
        private suspend fun settleRejected(
            active: Generation.Active,
            error: DomainError,
        ): GeneratingTurn? {
            val status = (error as? DomainError.Server)?.status
            if (status == HTTP_PAYMENT_REQUIRED) {
                restoreSent(active.sent)
                endGeneration(ChatRoomEvent.StreamCleared)
                showCreditShortage()
                return null
            }
            val detail = reloadTurns()
            restoreSent(active.sent)
            detail?.generatingTurn?.let { generating -> return generating }
            endWithTurns(detail)
            if (status != HTTP_CONFLICT) showStreamFailure(active.kind, null)
            return null
        }

        /**
         * 다시 붙어도 끝내 받지 못했다. 상세로 판단한다.
         *
         * 다른 생성이 진행 중이면 그 생성을 이어받는다. 따라가던 생성이 아직 진행 중이어도 곧바로 다시
         * 따라가지 않는다. 시도를 다 쓴 생성을 또 따라가면 끝없이 반복하고, 재진입이나 다시 보내기(409)로
         * 이어받을 수 있다. 이어쓰기는 새 턴이 저장됐으면, 입력 수정은 대상 턴이 숨겨졌으면 실패 안내 없이
         * 완료로 보인다. 재생성은 상세만으로 성공과 실패를 가리지 못해 확정 본문만 보인다.
         *
         * 서버에 닿은 입력이라 컴포저로 되돌리지 않는다.
         */
        private suspend fun settleLost(
            kind: GenerationKind,
            lostGenerationId: String?,
            baseTurnCount: Int,
        ): GeneratingTurn? {
            val detail = reloadTurns()
            val generating = detail?.generatingTurn
            if (generating != null && generating.generationId != lostGenerationId) return generating
            if (kind is GenerationKind.Regenerate) {
                // 결과를 모른 채 끝났어도 서버는 생성과 과금을 마쳤을 수 있다.
                refreshCredits()
                endWithTurns(detail)
                return null
            }
            val saved =
                if (kind is GenerationKind.Edit) {
                    turns.none { turn -> turn.id == kind.turnId }
                } else {
                    turns.size > baseTurnCount
                }
            if (detail != null && saved) {
                completeTurn(kind, detail)
            } else {
                endWithTurns(detail)
                showStreamFailure(kind, null)
            }
            return null
        }

        /**
         * 끝난 생성이 체험 한 회와 이프를 썼을 수 있다. 다음 턴의 비용 배지와 잔액 선검사가 낡은 값을 보지 않게
         * 둘 다 다시 읽는다.
         */
        private fun refreshCredits() {
            viewModelScope.launch { trialsRepository.refresh() }
            viewModelScope.launch { profileRepository.refresh() }
        }

        /** 생성을 끝내며 같은 사건으로 화면 잠금을 푼다. 가드와 화면 잠금이 어긋나는 틈을 두지 않는다. */
        private suspend fun endGeneration(event: ChatRoomEvent) {
            generation = Generation.Idle
            dispatchEvent(event)
            scheduleRealtimeImageNudge()
        }

        /**
         * 진행 블록을 걷고 잠금을 푼다. 다시 읽은 확정 목록이 있으면 같은 사건으로 바꾸고 마지막 턴의 선택지를
         * 만든다. 두 사건으로 나누면 한 프레임 동안 화면이 수축한다.
         */
        private suspend fun endWithTurns(detail: ChatDetail?) {
            if (detail == null) {
                endGeneration(ChatRoomEvent.StreamCleared)
                return
            }
            endGeneration(ChatRoomEvent.TurnConfirmed(turns))
            generateChoices()
        }

        /**
         * 서버가 받지 않은 입력을 컴포저로 되돌린다. 이프가 모자라거나 요청이 닿지 못한 실패에 사용자가 쓴 문장을
         * 없앨 이유가 없다. 받는 동안 컴포저는 잠겨 있어 새 초안을 덮지 않는다.
         */
        private suspend fun restoreSent(sent: SentInput?) {
            sent ?: return
            filled = sent.filled
            updateComposer(sent.composer)
        }

        private suspend fun showStreamFailure(
            kind: GenerationKind,
            message: String?,
        ) {
            analytics.track(AnalyticsEvent.StreamErrorShown(chatId, turns.activeTurnNumber(kind.replacingTurnId)))
            dispatchEffect(ChatRoomEffect.ShowStreamFailure(message))
        }

        /**
         * 상세를 다시 읽어 확정 목록을 맞춘다. 읽지 못하면 목록을 그대로 두고 `null` 이다. 이전 값을 새
         * 응답처럼 쓰면 끝난 생성을 진행 중으로 보고 다시 붙는다.
         */
        private suspend fun reloadTurns(): ChatDetail? {
            val detail = (chatRepository.chatDetail(chatId) as? DomainResult.Success)?.value ?: return null
            turns = detail.turns.map { turn -> turn.toUi() }
            suggestedInputs = detail.suggestedInputs
            return detail
        }

        /**
         * 마지막 턴의 선택지를 만든다. 조건을 만족하지 않으면 아무것도 하지 않는다.
         *
         * **응답 본문으로 그리지 않는다** — 200 은 저장이 끝났다는 신호일 뿐이고 화면은 상세를 다시
         * 읽어 `turns[].choices` 로 그린다. 그래서 생성이 끝나도 조회에 실패하면 실패로 남긴다.
         *
         * 진행 상태를 **대상 턴에 묶어** 늦게 끝난 요청이 최신 상태를 덮지 않게 한다.
         */
        private fun generateChoices() {
            val lastTurn = turns.lastOrNull() ?: return
            if (!shouldGenerateChoices(lastTurn, choicesEnabled, isGenerating)) return

            val turnId = lastTurn.id
            choicesJob?.cancel()
            choicesJob =
                viewModelScope.launch {
                    dispatchEvent(ChatRoomEvent.ChoicesRequested(turnId))
                    val generated = chatRepository.generateChoices(chatId, turnId)
                    val detail = if (generated is DomainResult.Success) chatRepository.chatDetail(chatId) else null
                    if (detail is DomainResult.Success) {
                        turns = detail.value.turns.map { turn -> turn.toUi() }
                        dispatchEvent(ChatRoomEvent.TurnsRefreshed(turns))
                    } else {
                        dispatchEvent(ChatRoomEvent.ChoicesFailed(turnId))
                    }
                }
        }

        private fun scheduleRealtimeImageNudge() {
            if (!realtimeImageNudgePending || isGenerating) return
            realtimeImageNudgeJob?.cancel()
            realtimeImageNudgeJob =
                viewModelScope.launch {
                    delay(NUDGE_DELAY_MILLIS)
                    if (!isGenerating && realtimeImageNudgePending) {
                        realtimeImageNudgePending = false
                        dispatchEvent(ChatRoomEvent.SettingsChanged(open = true, nudgeOpen = true))
                    }
                }
        }

        override fun reduce(
            state: ChatRoomUiState,
            event: ChatRoomEvent,
        ): ChatRoomUiState = reduceChatRoom(state, event)

        @AssistedFactory
        interface Factory {
            fun create(chatId: String): ChatRoomViewModel
        }

        private companion object {
            /** 이프가 모자랄 때의 응답. */
            const val HTTP_PAYMENT_REQUIRED = 402

            /** 서버가 받지 않은 요청. 다른 생성이 진행 중이거나 화면의 마지막 턴이 낡았거나 엔딩에 도달했다. */
            const val HTTP_CONFLICT = 409

            const val CHOICES_TOGGLE_DEBOUNCE_MILLIS = 500L
            const val TOUR_OPEN_DELAY_MILLIS = 200L
            const val REGENERATE_COOLDOWN_MILLIS = 500L
            const val NUDGE_DELAY_MILLIS = 500L
            const val NUDGE_TURN_COUNT = 2
        }
    }

private fun reduceChatRoom(
    state: ChatRoomUiState,
    event: ChatRoomEvent,
): ChatRoomUiState =
    when (event) {
        is ChatRoomEvent.SettingsChanged ->
            state.copy(settingsOpen = event.open, realtimeImageNudgeOpen = event.nudgeOpen)

        is ChatRoomEvent.ImageViewerChanged -> state.copy(imageViewerUrl = event.imageUrl)

        ChatRoomEvent.LoadStarted -> state.copy(isLoading = true, loadFailed = false)

        is ChatRoomEvent.Loaded ->
            state.copy(
                isLoading = false,
                storyId = event.storyId,
                storyTitle = event.storyTitle,
                prologue = event.prologue,
                turns = event.turns,
                suggestedInputs = event.suggestedInputs,
                model = event.model,
                longResponseEnabled = event.longResponse,
            )

        is ChatRoomEvent.Report -> state.copy(report = state.report.reduceReport(event.change))

        ChatRoomEvent.LoadFailed -> state.copy(isLoading = false, loadFailed = true)

        is ChatRoomEvent.PreferencesLoaded ->
            state.copy(
                composer = event.composer,
                choicesEnabled = event.choicesEnabled,
                realtimeImageEnabled = event.realtimeImageEnabled,
                choicesHintUnseen = event.hintUnseen,
            )

        is ChatRoomEvent.ComposerChanged -> state.copy(composer = event.composer)

        is ChatRoomEvent.ChoicesEnabledChanged -> state.copy(choicesEnabled = event.enabled)

        is ChatRoomEvent.RealtimeImageEnabledChanged -> state.copy(realtimeImageEnabled = event.enabled)

        is ChatRoomEvent.LongResponseEnabledChanged -> state.copy(longResponseEnabled = event.enabled)

        ChatRoomEvent.DeleteStarted,
        ChatRoomEvent.DeleteFailed,
        is ChatRoomEvent.CreditBalanceChanged,
        is ChatRoomEvent.CreditShortageChanged,
        is ChatRoomEvent.CreditHistoryChanged,
        ChatRoomEvent.CreditHistoryClosed,
        is ChatRoomEvent.NewChatStartChanged,
        is ChatRoomEvent.ShareChanged,
        is ChatRoomEvent.ModelsLoaded,
        is ChatRoomEvent.ModelChanged,
        -> reduceMenu(state, event)

        else -> reduceTurn(state, event)
    }

/** 헤더 메뉴에서 갈라지는 상태 전이. 삭제, 새 채팅, 공유, 이프 잔액과 내역. */
private fun reduceMenu(
    state: ChatRoomUiState,
    event: ChatRoomEvent,
): ChatRoomUiState =
    when (event) {
        ChatRoomEvent.DeleteStarted -> state.copy(isDeleting = true)

        ChatRoomEvent.DeleteFailed -> state.copy(isDeleting = false)

        is ChatRoomEvent.CreditBalanceChanged -> state.copy(creditBalance = event.balance)

        is ChatRoomEvent.CreditShortageChanged -> state.copy(creditShortage = event.sheet)

        is ChatRoomEvent.CreditHistoryChanged ->
            state.copy(
                creditHistory = (state.creditHistory ?: CreditHistoryUiState()).reduceCreditHistory(event.change),
            )

        ChatRoomEvent.CreditHistoryClosed -> state.copy(creditHistory = null)

        is ChatRoomEvent.NewChatStartChanged -> state.copy(isStartingNewChat = event.inProgress)

        is ChatRoomEvent.ShareChanged -> state.copy(isSharing = event.inProgress)

        is ChatRoomEvent.ModelsLoaded -> state.copy(models = event.models)

        is ChatRoomEvent.ModelChanged -> state.copy(model = event.model)

        else -> state
    }

/** 턴 진행 사건. 한 `when` 에 모으면 분기가 읽기 어려울 만큼 늘어난다. */
private fun reduceTurn(
    state: ChatRoomUiState,
    event: ChatRoomEvent,
): ChatRoomUiState =
    when (event) {
        is ChatRoomEvent.SendStarted ->
            state.copy(
                composer = event.composer,
                streaming = StreamingTurn(userInput = event.userInput, realtimeImage = event.realtimeImage),
                generation = GenerationKind.Continue,
                choicesProgress = null,
            )

        is ChatRoomEvent.GenerationStarted ->
            state.copy(
                turns = event.turns,
                streaming = StreamingTurn(userInput = event.userInput, realtimeImage = event.realtimeImage),
                generation = event.kind,
                choicesProgress = null,
            )

        ChatRoomEvent.StreamRestarted -> state.copy(streaming = state.streaming?.copy(segments = emptyList()))

        is ChatRoomEvent.TokensAppended ->
            state.copy(
                streaming = state.streaming?.let { it.copy(segments = it.segments.appendText(event.text)) },
            )

        is ChatRoomEvent.CharacterImageAppended ->
            state.copy(
                streaming =
                    state.streaming?.let {
                        it.copy(segments = it.segments.appendCharacterImage(event.name, event.imageUrl))
                    },
            )

        is ChatRoomEvent.TurnConfirmed -> state.copy(turns = event.turns, streaming = null, generation = null)

        is ChatRoomEvent.TurnsRefreshed -> state.copy(turns = event.turns, choicesProgress = null)

        ChatRoomEvent.StreamCleared -> state.copy(streaming = null, generation = null)

        ChatRoomEvent.StreamSettled -> state.copy(generation = null)

        else -> reduceChoices(state, event)
    }

private fun reduceChoices(
    state: ChatRoomUiState,
    event: ChatRoomEvent,
): ChatRoomUiState =
    when (event) {
        is ChatRoomEvent.ChoicesRequested -> state.copy(choicesProgress = ChoicesProgress(event.turnId))

        is ChatRoomEvent.ChoicesFailed ->
            state.copy(choicesProgress = ChoicesProgress(event.turnId, failed = true))

        ChatRoomEvent.TourOpened -> state.copy(tourOpen = true, tourStep = null)

        is ChatRoomEvent.TourStepChanged -> state.copy(tourStep = event.index)

        ChatRoomEvent.TourClosed -> state.copy(tourOpen = false, tourStep = null)

        is ChatRoomEvent.EditingChanged -> state.copy(editing = event.editing)

        is ChatRoomEvent.TurnConfirmChanged -> state.copy(turnConfirm = event.confirm)

        is ChatRoomEvent.ForkChanged -> state.copy(isForking = event.inProgress)

        else -> state
    }

/** 진행 블록에 쌓을 사건. 다시 붙은 연결은 `started` 부터 처음부터 다시 보내므로 쌓아 둔 본문을 비운다. */
private fun ChatStreamEvent.progressEvent(): ChatRoomEvent? =
    when (this) {
        is ChatStreamEvent.Started -> ChatRoomEvent.StreamRestarted
        is ChatStreamEvent.Token -> ChatRoomEvent.TokensAppended(text)
        is ChatStreamEvent.CharacterImage -> ChatRoomEvent.CharacterImageAppended(name, imageUrl)
        else -> null
    }

/** 이어쓰기 스트림. 출처는 서버가 선택 결과를 기록하는 데만 쓰인다. */
private fun ChatRepository.turnStream(
    chatId: String,
    userInput: String,
    origin: SuggestionOrigin,
    realtimeImage: Boolean,
    lastTurnId: Long?,
): Flow<ChatStreamEvent> =
    streamTurn(
        chatId = chatId,
        userInput = userInput,
        userSource = origin.userSource,
        sourceTurnId = origin.sourceTurnId,
        choiceOrder = origin.choiceOrder,
        realtimeImage = realtimeImage,
        lastTurnId = lastTurnId,
    )

private fun app.manyak.chat.entity.ChatTurn.toUi(): ChatRoomTurn =
    ChatRoomTurn(
        id = id,
        userInput = userInput,
        aiOutput = aiOutput,
        choices = choices,
        reachedEnding = reachedEnding,
    )

/** 다음에 열릴 턴의 번호. 웹과 같이 1부터 센다. */
private fun List<ChatRoomTurn>.nextTurnNumber(): Int = size + 1

/** 진행 중인 턴의 번호. 재생성과 입력 수정이면 대상 턴의 자리, 이어쓰기면 새 자리다. */
private fun List<ChatRoomTurn>.activeTurnNumber(replacingTurnId: Long?): Int {
    val index = indexOfFirst { turn -> turn.id == replacingTurnId }
    return if (index == -1) size + 1 else index + 1
}

/** 포크 중에 버리는 조작. 새 턴을 시작하거나 추천을 입력칸에 채우는 것과 두 번째 포크다. */
private val ChatRoomIntent.isLockedWhileForking: Boolean
    get() =
        when (this) {
            ChatRoomIntent.Sent,
            is ChatRoomIntent.SuggestionSent,
            is ChatRoomIntent.SuggestionFilled,
            ChatRoomIntent.RandomSuggestionSent,
            is ChatRoomIntent.RegenerateRequested,
            is ChatRoomIntent.EditRequested,
            ChatRoomIntent.EditSubmitted,
            is ChatRoomIntent.ForkRequested,
            -> true

            else -> false
        }

private val ChatInputMode.messageInputMode: MessageInputMode
    get() = if (this == ChatInputMode.BLOCK) MessageInputMode.BLOCK else MessageInputMode.PLAIN

/**
 * 컴포저 조작 의도가 만드는 분석 이벤트. 상태를 바꾸기 전의 [composer] 를 봐야 하므로 처리기 첫 줄에서 부른다 —
 * 같은 모드 재선택은 이동이 아니고, 지우는 블럭의 종류는 지우기 전에만 알 수 있다.
 */
private fun ChatRoomIntent.analyticsEvent(
    chatId: String,
    composer: ChatComposerState,
): AnalyticsEvent? =
    when (this) {
        ChatRoomIntent.Retry -> AnalyticsEvent.ChatRetryButtonClicked(chatId)
        ChatRoomIntent.SituationInserted -> AnalyticsEvent.SituationInsertButtonClicked(chatId)
        is ChatRoomIntent.BlockAdded -> AnalyticsEvent.AddBlockButtonClicked(chatId, type.name.lowercase())
        is ChatRoomIntent.BlockRemoved ->
            composer.blocks
                .firstOrNull { block -> block.id == id }
                ?.let { block -> AnalyticsEvent.RemoveBlockButtonClicked(chatId, block.type.name.lowercase()) }
        is ChatRoomIntent.InputModeChanged ->
            AnalyticsEvent.ChatInputModeSelected(chatId, mode.name.lowercase()).takeIf { mode != composer.mode }
        is ChatRoomIntent.ChoicesEnabledChanged -> AnalyticsEvent.ChoicesToggleClicked(chatId, enabled)
        else -> null
    }
