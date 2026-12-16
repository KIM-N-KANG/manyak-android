package app.manyak.notification.inbox.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.auth.domain.SessionGate
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.presentation.mvi.MviViewModel
import app.manyak.notification.inbox.domain.NotificationInboxRepository
import app.manyak.notification.inbox.entity.InboxNotification
import app.manyak.notification.inbox.entity.NotificationCategory
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

@HiltViewModel
class NotificationInboxViewModel
    @Inject
    constructor(
        private val repository: NotificationInboxRepository,
        private val gate: SessionGate,
    ) : MviViewModel<
            NotificationInboxIntent,
            NotificationInboxUiState,
            NotificationInboxEvent,
            NotificationInboxEffect,
        >(
            NotificationInboxUiState(),
        ) {
        // 읽기 전의 목록 응답이 낙관적으로 바꾼 읽음 상태를 되살리지 않게 한다.
        private val requests = Mutex()
        private val pageJobs = mutableMapOf<NotificationCategory, Job>()
        private val readingIds = mutableSetOf<String>()
        private var readAllJob: Job? = null

        // 모두 읽음이 낙관적으로 바꾸기 전 상태. 요청 중에 누른 카드가 원래 안 읽음이었는지 여기서 본다.
        private var beforeReadAll: NotificationInboxUiState? = null
        private var selected = NotificationCategory.NEWS

        init {
            load(selected)
        }

        override suspend fun handleIntent(intent: NotificationInboxIntent) {
            when (intent) {
                is NotificationInboxIntent.Select -> {
                    selected = intent.category
                    dispatchEvent(NotificationInboxEvent.Selected(selected))
                    if (uiState.value.pages[selected]?.loaded != true) load(selected)
                }
                NotificationInboxIntent.Refresh -> load(selected)
                NotificationInboxIntent.LoadMore -> {
                    val cursor = uiState.value.pages[selected]?.nextCursor ?: return
                    load(selected, cursor)
                }
                is NotificationInboxIntent.Open -> open(intent.item)
                NotificationInboxIntent.ReadAll -> readAll()
            }
        }

        private fun load(
            category: NotificationCategory,
            cursor: String? = null,
        ) {
            if (pageJobs[category]?.isActive == true) return
            pageJobs[category] =
                viewModelScope.launch {
                    requests.withLock {
                        dispatchEvent(NotificationInboxEvent.Loading(category, cursor != null))
                        val result = repository.list(category, cursor)
                        if (cursor == null) refreshCount()
                        when (result) {
                            is DomainResult.Success ->
                                dispatchEvent(
                                    NotificationInboxEvent.Loaded(
                                        category,
                                        result.value,
                                        cursor != null,
                                    ),
                                )
                            is DomainResult.Failure -> {
                                dispatchEvent(NotificationInboxEvent.Failed(category, result.error, cursor != null))
                                if (cursor == null && uiState.value.pages[category]?.loaded == true) {
                                    dispatchEffect(NotificationInboxEffect.RefreshFailed(result.error))
                                }
                            }
                        }
                    }
                }
        }

        private suspend fun open(item: InboxNotification) {
            val current =
                (beforeReadAll ?: uiState.value)
                    .pages[item.category]
                    ?.items
                    ?.find { it.id == item.id } ?: item
            if (!current.isRead && readingIds.add(item.id)) markRead(item)
            item.destination()?.let { dispatchEffect(NotificationInboxEffect.Navigate(it)) }
        }

        private fun markRead(item: InboxNotification) {
            val generation = gate.currentGeneration
            viewModelScope.launch {
                try {
                    // 잠금 전에 보낸다. 이동으로 화면이 걷혀도 저장소가 요청을 끝까지 보내고, 목록 조회를 기다리다 끊기지 않는다.
                    val request = async { repository.read(item.id) }
                    requests.withLock {
                        val current =
                            uiState.value.pages[item.category]
                                ?.items
                                ?.find { it.id == item.id } ?: item
                        if (!current.isRead) dispatchEvent(NotificationInboxEvent.Read(current))
                        request.await()
                        val count = repository.unreadCount() as? DomainResult.Success ?: return@withLock
                        // 그사이 로그아웃이나 회원 전환이 있었으면 이전 회원의 수를 버린다.
                        if (gate.isCurrentGeneration(generation)) {
                            dispatchEvent(NotificationInboxEvent.Counted(count.value))
                        }
                    }
                } finally {
                    readingIds.remove(item.id)
                }
            }
        }

        private fun readAll() {
            if (readAllJob?.isActive == true || uiState.value.unread.total == 0L) return
            readAllJob =
                viewModelScope.launch {
                    requests.withLock {
                        val snapshot = uiState.value
                        beforeReadAll = snapshot
                        dispatchEvent(NotificationInboxEvent.ReadingAll)
                        when (repository.readAll()) {
                            is DomainResult.Success -> dispatchEvent(NotificationInboxEvent.ReadAllFinished())
                            is DomainResult.Failure -> {
                                dispatchEvent(NotificationInboxEvent.ReadAllFinished(snapshot))
                                dispatchEffect(NotificationInboxEffect.ReadAllFailed)
                            }
                        }
                        refreshCount()
                        beforeReadAll = null
                    }
                }
        }

        private suspend fun refreshCount() {
            val count =
                when (val result = repository.unreadCount()) {
                    is DomainResult.Success -> result.value
                    is DomainResult.Failure -> return
                }
            dispatchEvent(NotificationInboxEvent.Counted(count))
        }

        override fun reduce(
            state: NotificationInboxUiState,
            event: NotificationInboxEvent,
        ): NotificationInboxUiState = reduceInbox(state, event)
    }
