package app.manyak.notification.inbox.data

import app.manyak.auth.domain.SessionGate
import app.manyak.common.data.di.ApplicationScope
import app.manyak.common.data.time.toEpochMillisOrNull
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.error.map
import app.manyak.network.data.api.apiCall
import app.manyak.network.data.api.emptyBodyApiCall
import app.manyak.notification.inbox.domain.NotificationInboxRepository
import app.manyak.notification.inbox.entity.InboxNotification
import app.manyak.notification.inbox.entity.NotificationCategory
import app.manyak.notification.inbox.entity.NotificationPage
import app.manyak.notification.inbox.entity.NotificationUnreadCount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject

class NotificationInboxRepositoryImpl
    @Inject
    constructor(
        private val api: NotificationInboxApi,
        private val gate: SessionGate,
        @param:ApplicationScope private val applicationScope: CoroutineScope,
    ) : NotificationInboxRepository {
        private val readFinishedFlow =
            MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        override val readFinished: Flow<Unit> = readFinishedFlow.asSharedFlow()

        override suspend fun list(
            category: NotificationCategory,
            cursor: String?,
        ): DomainResult<NotificationPage> =
            apiCall { api.list(category.name, cursor) }.map { page ->
                NotificationPage(page.items.map { it.toEntity(category) }, page.nextCursor)
            }

        override suspend fun unreadCount(): DomainResult<NotificationUnreadCount> =
            apiCall { api.unreadCount() }.map { NotificationUnreadCount(it.total, it.news, it.activity) }

        override suspend fun read(id: String): DomainResult<Unit> =
            applicationScope
                .async {
                    gate.withAuthWork(onBlocked = { DomainResult.Failure(DomainError.Unauthorized) }) { work ->
                        emptyBodyApiCall { api.read(id) }.also { result ->
                            if (result is DomainResult.Success) gate.commit(work) { readFinishedFlow.tryEmit(Unit) }
                        }
                    }
                }.await()

        override suspend fun readAll(): DomainResult<Unit> = emptyBodyApiCall { api.readAll() }
    }

private fun NotificationItemDto.toEntity(category: NotificationCategory) =
    InboxNotification(
        id = notificationId,
        category = category,
        type = type,
        title = title,
        body = body,
        deepLink = deepLink,
        storyId = storyId,
        noticeId = noticeId,
        noticeTag = noticeTag,
        createdAtMillis = createdAt?.toEpochMillisOrNull(),
        isRead = readAt != null,
    )
