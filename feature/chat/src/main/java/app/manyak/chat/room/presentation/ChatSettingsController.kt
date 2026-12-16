package app.manyak.chat.room.presentation

import app.manyak.chat.domain.ChatRepository
import app.manyak.chat.entity.ChatModel
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.error.valueOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 채팅마다 서버에 저장하는 모델과 긴 응답, 고를 수 있는 모델 목록. 확정 목록과 전송 잠금을 고치지 않는다.
 * ViewModel 은 상세의 저장값으로 [restore] 하고 전송 전 잔액 검사에서 [model] 과 [selected] 를 읽기만 한다.
 */
internal class ChatSettingsController(
    private val scope: CoroutineScope,
    private val chatId: String,
    private val repository: ChatRepository,
    private val emit: suspend (ChatRoomEvent) -> Unit,
    private val notify: suspend (ChatRoomEffect) -> Unit,
) {
    var model: String? = null
        private set
    private var longResponse = false
    private var models: List<ChatModel> = emptyList()

    val selected: ChatModel?
        get() = models.firstOrNull { candidate -> candidate.code == model }

    fun restore(
        model: String?,
        longResponse: Boolean,
    ) {
        this.model = model
        this.longResponse = longResponse
    }

    /** 모델 목록은 방을 그리는 데 꼭 필요하지 않아 실패해도 방을 열고, 다시 시도할 때 아직 없으면 다시 읽는다. */
    fun loadModels() {
        if (models.isNotEmpty()) return
        scope.launch {
            val loaded = repository.chatModels().valueOrNull() ?: return@launch
            models = loaded
            emit(ChatRoomEvent.ModelsLoaded(loaded))
        }
    }

    /**
     * 고른 모델을 먼저 보이고 서버에 저장한다. 저장에 실패하면 그 사이 다른 모델을 고르지 않았을 때만
     * 되돌린다. 나중 선택을 앞선 실패가 덮으면 안 된다.
     */
    suspend fun changeModel(next: String) {
        val previous = model
        if (next == previous) return
        model = next
        emit(ChatRoomEvent.ModelChanged(next))
        scope.launch {
            if (repository.changeModel(chatId, next) is DomainResult.Failure && model == next) {
                model = previous
                emit(ChatRoomEvent.ModelChanged(previous))
                notify(ChatRoomEffect.ShowModelChangeFailed)
            }
        }
    }

    /** 모델과 같이 먼저 보이고 저장하며, 실패하면 그 사이 다시 바꾸지 않았을 때만 되돌린다. */
    suspend fun changeLongResponse(next: Boolean) {
        if (next == longResponse) return
        longResponse = next
        emit(ChatRoomEvent.LongResponseEnabledChanged(next))
        scope.launch {
            if (repository.changeLongResponse(chatId, next) is DomainResult.Failure && longResponse == next) {
                longResponse = !next
                emit(ChatRoomEvent.LongResponseEnabledChanged(!next))
                notify(ChatRoomEffect.ShowLongResponseChangeFailed)
            }
        }
    }
}
