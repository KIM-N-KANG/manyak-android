package app.manyak.chat.room.presentation

import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.chat.domain.ChatPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 첫 진입 안내 투어. 확정 목록과 전송 잠금을 고치지 않고, 열지 정할 때만 [isRoomEmpty] 로 확정 턴도 진행 중인
 * 생성도 없는지 본다. 화면 상태는 [emit] 으로 올려 정본은 ViewModel 에 남는다.
 */
internal class ChatTourController(
    private val scope: CoroutineScope,
    private val chatId: String,
    private val preferences: ChatPreferencesRepository,
    private val analytics: Analytics,
    private val emit: suspend (ChatRoomEvent) -> Unit,
    private val isRoomEmpty: () -> Boolean,
) {
    private var unseen = false
    private var open = false
    private var job: Job? = null

    /** 기기 기록을 읽는다. [schedule] 보다 먼저 끝나야 한다. */
    suspend fun restore() {
        unseen = !preferences.isChatTourSeen()
    }

    /**
     * 투어를 연다. 화면이 그려진 직후에 딤이 깔리지 않게 잠깐 두되, 사용자가 전송을 시도하기 전에는 떠야 해서
     * 짧다.
     *
     * 그 사이 전송이 나가 턴이 생기면 이 방에서는 건너뛰고 기록도 남기지 않는다. 다음 새 채팅에서 연다.
     */
    fun schedule() {
        if (!unseen || job?.isActive == true) return
        job =
            scope.launch {
                delay(OPEN_DELAY_MILLIS)
                if (!unseen || !isRoomEmpty()) return@launch
                unseen = false
                open = true
                analytics.track(AnalyticsEvent.ChatTourShown(chatId))
                emit(ChatRoomEvent.TourOpened)
                // 여는 순간 기록한다. 끝까지 보지 않고 나가도 다시 띄우지 않는다.
                preferences.markChatTourSeen()
            }
    }

    suspend fun handle(intent: ChatRoomIntent) {
        // 닫힌 뒤에 늦게 도착한 조작이다.
        if (!open) return
        when (intent) {
            is ChatRoomIntent.TourStepShown -> {
                analytics.track(AnalyticsEvent.ChatTourStepViewed(chatId, intent.index, intent.step.wire))
                emit(ChatRoomEvent.TourStepChanged(intent.index))
            }

            ChatRoomIntent.TourCompleted -> {
                analytics.track(AnalyticsEvent.ChatTourCompleted(chatId))
                close()
            }

            is ChatRoomIntent.TourSkipped -> {
                analytics.track(AnalyticsEvent.ChatTourSkipButtonClicked(chatId, intent.index))
                close()
            }

            else -> Unit
        }
    }

    private suspend fun close() {
        open = false
        emit(ChatRoomEvent.TourClosed)
    }

    private companion object {
        const val OPEN_DELAY_MILLIS = 200L
    }
}
