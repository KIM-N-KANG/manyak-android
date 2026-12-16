package app.manyak.notification.inbox.presentation

import app.manyak.core.navigation.NoticeDetailRoute
import app.manyak.core.navigation.StoryDetailRoute
import app.manyak.core.navigation.StudioRoute
import app.manyak.notification.inbox.entity.InboxNotification
import app.manyak.notification.inbox.entity.NotificationCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import app.manyak.notification.R as NotificationR

class NotificationDisplayTest {
    private val item =
        InboxNotification("n", NotificationCategory.NEWS, "NOTICE", "title", noticeId = "notice", storyId = "story")

    @Test fun `허용 링크 공지 스토리 순서로 이동하고 외부 링크는 열지 않는다`() {
        assertEquals(StudioRoute, item.copy(deepLink = "https://manyak.app/studio").destination())
        assertEquals(NoticeDetailRoute("notice"), item.copy(deepLink = "https://evil.example/studio").destination())
        assertEquals(NoticeDetailRoute("notice"), item.copy(deepLink = "https://manyak.app:8443/studio").destination())
        assertEquals(StoryDetailRoute("story"), item.copy(noticeId = " ").destination())
        assertNull(item.copy(noticeId = null, storyId = null).destination())
    }

    @Test fun `공지 태그는 유형보다 우선하고 알 수 없는 값은 숨긴다`() {
        assertEquals(
            NotificationR.string.inbox_tag_promotion,
            item.copy(type = "PROMOTION", noticeTag = "PROMOTION").labelRes(),
        )
        assertEquals(NotificationR.string.inbox_notice, item.copy(noticeTag = "UNKNOWN").labelRes())
        assertEquals(
            NotificationR.string.inbox_credit_expiry,
            item.copy(type = "CREDIT_EXPIRY_REMINDER").labelRes(),
        )
        assertEquals(
            NotificationR.string.inbox_story_taken_down,
            item.copy(type = "STORY_TAKEN_DOWN").labelRes(),
        )
        assertNull(item.copy(type = "UNKNOWN").labelRes())
    }
}
