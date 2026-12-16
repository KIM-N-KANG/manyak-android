package app.manyak.notification.inbox.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.auth.domain.SessionGate
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.presentation.mvi.MviViewModel
import app.manyak.notification.inbox.domain.NotificationInboxRepository
import app.manyak.notification.inbox.entity.NotificationUnreadCount
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class NotificationUnreadViewModel
    @Inject
    constructor(
        private val repository: NotificationInboxRepository,
        private val gate: SessionGate,
    ) : MviViewModel<Unit, NotificationUnreadCount, NotificationUnreadCount, Nothing>(NotificationUnreadCount()) {
        private var refreshJob: Job? = null

        init {
            viewModelScope.launch {
                repository.readFinished.collect {
                    // 알림함은 읽음 응답 전에 이동하므로 그 전에 시작한 조회는 읽기 전의 수를 받을 수 있다.
                    refreshJob?.cancel()
                    refresh()
                }
            }
        }

        override suspend fun handleIntent(intent: Unit) {
            if (refreshJob?.isActive == true) return
            refresh()
        }

        private fun refresh() {
            val generation = gate.currentGeneration
            refreshJob =
                viewModelScope.launch {
                    val count =
                        when (val result = repository.unreadCount()) {
                            is DomainResult.Success -> result.value
                            is DomainResult.Failure -> NotificationUnreadCount()
                        }
                    // 그사이 로그아웃이나 회원 전환이 있었으면 이전 회원의 수를 버린다.
                    if (gate.isCurrentGeneration(generation)) dispatchEvent(count)
                }
        }

        override fun reduce(
            state: NotificationUnreadCount,
            event: NotificationUnreadCount,
        ): NotificationUnreadCount = event
    }
