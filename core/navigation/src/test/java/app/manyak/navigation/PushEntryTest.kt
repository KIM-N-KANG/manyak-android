package app.manyak.navigation

import app.manyak.core.navigation.CreditChargeInitialTab
import app.manyak.core.navigation.MainTabsRoute
import app.manyak.core.navigation.MyCreditChargeRoute
import app.manyak.core.navigation.PushEntry
import app.manyak.core.navigation.StoryDetailRoute
import app.manyak.core.navigation.StudioRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PushEntryTest {
    @Test
    fun `검수 완료의 구형 페이로드도 제출본이 있으면 제작으로 간다`() {
        val entry = PushEntry(PushEntry.TYPE_STORY_MODERATION_COMPLETED, "submission", "me")
        assertEquals(StudioRoute, entry.routeFor("me"))
        assertEquals(MainTabsRoute, entry.copy(targetId = null).routeFor("me"))
        assertEquals(MainTabsRoute, entry.copy(deepLink = "https://evil.example/studio").routeFor("me"))
        assertEquals(MainTabsRoute, entry.routeFor("other"))
    }

    @Test
    fun `스토리 완성은 상세로, 출석 리마인드는 이프 충전으로 간다`() {
        assertEquals(
            StoryDetailRoute("s1"),
            PushEntry(PushEntry.TYPE_STORY_COMPLETED, "s1", "me").routeFor("me"),
        )
        assertEquals(
            MyCreditChargeRoute(CreditChargeInitialTab.FREE),
            PushEntry(PushEntry.TYPE_ATTENDANCE_REMINDER, "2026-09-08", "me").routeFor("me"),
        )
    }

    @Test
    fun `알 수 없는 type과 식별자 누락은 홈이다`() {
        assertEquals(MainTabsRoute, PushEntry("SOMETHING_NEW", "x", "me").routeFor("me"))
        assertEquals(MainTabsRoute, PushEntry(PushEntry.TYPE_PROMOTION, "c1", "me").routeFor("me"))
        assertEquals(MainTabsRoute, PushEntry(PushEntry.TYPE_STORY_COMPLETED, null, "me").routeFor("me"))
    }

    @Test
    fun `수신자가 현재 회원과 다르면 홈이다`() {
        assertEquals(MainTabsRoute, PushEntry(PushEntry.TYPE_STORY_COMPLETED, "s1", "other").routeFor("me"))
        assertEquals(MainTabsRoute, PushEntry(PushEntry.TYPE_STORY_COMPLETED, "s1", null).routeFor("me"))
        assertEquals(
            MainTabsRoute,
            PushEntry(PushEntry.TYPE_STORY_COMPLETED, "s1", "other", "https://manyak.app/stories/s1").routeFor("me"),
        )
    }

    @Test
    fun `deepLink가 있으면 type보다 우선하고 해석에 실패하면 홈이다`() {
        assertEquals(
            StoryDetailRoute("from-url"),
            PushEntry(PushEntry.TYPE_STORY_COMPLETED, "s1", "me", "https://manyak.app/stories/from-url").routeFor("me"),
        )
        assertEquals(
            MyCreditChargeRoute(CreditChargeInitialTab.FREE),
            PushEntry("SOMETHING_NEW", null, "me", "https://manyak.app/my/credits?tab=free").routeFor("me"),
        )
        assertEquals(
            MainTabsRoute,
            PushEntry(PushEntry.TYPE_STORY_COMPLETED, "s1", "me", "https://evil.example/stories/s1").routeFor("me"),
        )
    }

    @Test
    fun `앱 열기 링크는 수신자 비교 없이 링크의 목적지로 간다`() {
        val story = PushEntry.fromAppLink("manyak://manyak.app/stories/s1")
        assertEquals(StoryDetailRoute("s1"), story?.routeFor("me"))
        assertEquals(StoryDetailRoute("s1"), story?.routeFor("other"))
        assertEquals(MainTabsRoute, PushEntry.fromAppLink("manyak://manyak.app/")?.routeFor("me"))
        assertEquals(MainTabsRoute, PushEntry.fromAppLink("manyak://manyak.app")?.routeFor("me"))
    }

    @Test
    fun `앱 열기 링크의 쿼리도 목적지 해석에 넘긴다`() {
        assertEquals(
            MyCreditChargeRoute(CreditChargeInitialTab.FREE),
            PushEntry.fromAppLink("manyak://manyak.app/my/credits?tab=free")?.routeFor("me"),
        )
        assertEquals(
            MyCreditChargeRoute(CreditChargeInitialTab.HISTORY),
            PushEntry.fromAppLink("manyak://manyak.app/my/credits?tab=history")?.routeFor("me"),
        )
    }

    @Test
    fun `앱 열기 링크가 아니면 진입으로 받지 않는다`() {
        assertNull(PushEntry.fromAppLink("https://manyak.app/stories/s1"))
        assertNull(PushEntry.fromAppLink("manyak://evil.example/stories/s1"))
        assertNull(PushEntry.fromAppLink("not a url"))
        assertNull(PushEntry.fromAppLink(null))
    }
}
