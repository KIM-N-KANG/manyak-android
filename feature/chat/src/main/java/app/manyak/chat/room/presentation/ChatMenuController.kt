package app.manyak.chat.room.presentation

import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.chat.domain.ChatRepository
import app.manyak.common.domain.error.DomainResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 채팅 메뉴의 새 채팅 시작하기와 공유하기. 확정 목록과 전송 잠금을 고치지 않고, 대상 스토리와 턴 수는 부르는 쪽이
 * 넘긴다. 삭제는 진행 중인 생성을 끊었다가 실패하면 다시 맞춰야 해서 ViewModel 에 둔다.
 */
internal class ChatMenuController(
    private val scope: CoroutineScope,
    private val chatId: String,
    private val repository: ChatRepository,
    private val analytics: Analytics,
    private val emit: suspend (ChatRoomEvent) -> Unit,
    private val notify: suspend (ChatRoomEffect) -> Unit,
) {
    private var newChatJob: Job? = null
    private var shareJob: Job? = null

    /**
     * [storyId] 로 채팅을 하나 더 만든다. 참조 스토리가 남아 있지 않으면 null 이다. 성공하면 화면이 지금 방을 새
     * 방으로 바꿔 열므로 잠금은 풀지 않는다. 이동 중에 항목이 되살아나 두 번째 방이 만들어지면 안 된다.
     */
    suspend fun startNewChat(storyId: String?) {
        storyId ?: return
        if (newChatJob?.isActive == true) return
        emit(ChatRoomEvent.NewChatStartChanged(inProgress = true))
        newChatJob =
            scope.launch {
                when (val result = repository.createChat(storyId)) {
                    is DomainResult.Success -> notify(ChatRoomEffect.NavigateToChat(result.value.id))

                    is DomainResult.Failure -> {
                        emit(ChatRoomEvent.NewChatStartChanged(inProgress = false))
                        notify(ChatRoomEffect.ShowNewChatFailed)
                    }
                }
            }
    }

    /**
     * 지금까지의 채팅을 웹 열람 링크로 발급한다. [turnCount] 는 발급 시점의 확정 턴 수다. 발급은 서버가 멱등이라
     * 연타를 막는 것은 요청을 아끼기 위해서다. 실패해도 시트는 남아 다시 누를 수 있다.
     */
    suspend fun share(turnCount: Int) {
        if (shareJob?.isActive == true) return
        analytics.track(AnalyticsEvent.ChatShareButtonClicked(chatId, turnNumber = turnCount))
        emit(ChatRoomEvent.ShareChanged(inProgress = true))
        shareJob =
            scope.launch {
                val result = repository.createShareLink(chatId)
                emit(ChatRoomEvent.ShareChanged(inProgress = false))
                when (result) {
                    is DomainResult.Success -> notify(ChatRoomEffect.ShareLink(result.value, turnCount))

                    is DomainResult.Failure -> notify(ChatRoomEffect.ShowShareFailed)
                }
            }
    }
}
