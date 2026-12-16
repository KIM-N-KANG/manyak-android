package app.manyak.chat.room.presentation

import app.manyak.chat.entity.ChatInputMode
import app.manyak.chat.entity.ChatModel
import app.manyak.chat.room.presentation.composer.ChatComposerState
import app.manyak.chat.room.presentation.composer.InputBlockType
import app.manyak.chat.room.presentation.message.appendCharacterImage
import app.manyak.chat.room.presentation.message.appendText
import app.manyak.chat.room.presentation.suggestion.ChatSuggestions
import app.manyak.chat.room.presentation.suggestion.ChoicesProgress
import app.manyak.chat.room.presentation.suggestion.chatSuggestions
import app.manyak.chat.room.presentation.tour.ChatTourStep
import app.manyak.common.presentation.credit.AttendanceOutcome
import app.manyak.common.presentation.credit.CreditHistoryChange
import app.manyak.common.presentation.credit.CreditHistoryUiState
import app.manyak.common.presentation.credit.CreditShortageUiState
import app.manyak.common.presentation.credit.reduceCreditHistory
import app.manyak.designsystem.text.PassageSegment
import app.manyak.report.presentation.StoryReportAction
import app.manyak.report.presentation.StoryReportChange
import app.manyak.report.presentation.StoryReportUiState
import app.manyak.report.presentation.reduceReport

/** 화면이 그리는 턴 하나. 사용자 입력과 AI 출력의 짝이다. */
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
 * [realtimeImage] 는 **전송 시점의 스냅샷**이다. 응답을 받는 중에 설정을 바꿔도 이미 보낸 요청은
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
    /** 이 방이 참조하는 스토리. 신고와 새 채팅의 대상이라 조회 전에는 진입점을 두지 않는다. 삭제된 스토리는 빈 문자열이다. */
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

    /** 참조 스토리가 남아 있어야 신고와 새 채팅을 둘 수 있다. */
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

    /** 건너뛰기나 뒤로가기로 [index] 자리에서 투어를 닫았다. */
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

    /** 확정 턴 목록과 진행 블록을 한 사건으로 바꾼다. 두 사건으로 나누면 한 프레임 동안 화면이 수축한다. */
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

internal fun reduceChatRoom(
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
