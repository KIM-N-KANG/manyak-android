package app.manyak.notification.inbox.domain

import app.manyak.common.domain.error.DomainResult
import app.manyak.notification.inbox.entity.NotificationCategory
import app.manyak.notification.inbox.entity.NotificationPage
import app.manyak.notification.inbox.entity.NotificationUnreadCount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

interface NotificationInboxRepository {
    suspend fun list(
        category: NotificationCategory,
        cursor: String? = null,
    ): DomainResult<NotificationPage>

    suspend fun unreadCount(): DomainResult<NotificationUnreadCount>

    /** 호출자가 취소돼도 요청은 끝까지 보낸다. 카드를 누르면 바로 이동해 알림함이 먼저 사라질 수 있어서다. */
    suspend fun read(id: String): DomainResult<Unit>

    suspend fun readAll(): DomainResult<Unit>

    /** [read]가 성공해 안 읽은 수가 바뀌었다. 로그아웃이나 회원 전환 전에 보낸 읽음은 알리지 않는다. */
    val readFinished: Flow<Unit> get() = emptyFlow()
}
