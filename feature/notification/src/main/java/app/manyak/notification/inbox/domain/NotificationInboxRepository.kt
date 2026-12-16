package app.manyak.notification.inbox.domain

import app.manyak.common.domain.error.DomainResult
import app.manyak.notification.inbox.entity.NotificationCategory
import app.manyak.notification.inbox.entity.NotificationPage
import app.manyak.notification.inbox.entity.NotificationUnreadCount

interface NotificationInboxRepository {
    suspend fun list(
        category: NotificationCategory,
        cursor: String? = null,
    ): DomainResult<NotificationPage>

    suspend fun unreadCount(): DomainResult<NotificationUnreadCount>

    /** 호출자가 취소돼도 요청은 끝까지 보낸다. 카드를 누르면 바로 이동해 알림함이 먼저 사라질 수 있어서다. */
    suspend fun read(id: String): DomainResult<Unit>

    suspend fun readAll(): DomainResult<Unit>
}
