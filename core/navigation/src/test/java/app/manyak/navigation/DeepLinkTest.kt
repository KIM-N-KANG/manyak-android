package app.manyak.navigation

import app.manyak.core.navigation.CreditChargeInitialTab
import app.manyak.core.navigation.DeepLink
import app.manyak.core.navigation.MyCreditChargeRoute
import app.manyak.core.navigation.NoticeDetailRoute
import app.manyak.core.navigation.NoticeListRoute
import app.manyak.core.navigation.StoryDetailRoute
import app.manyak.core.navigation.StudioRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkTest {
    @Test
    fun `허용한 제작 경로만 제작 탭으로 해석한다`() {
        assertEquals(StudioRoute, DeepLink.routeOf("https://manyak.app/studio"))
        assertEquals(StudioRoute, DeepLink.routeOf("https://www.manyak.app/studio/?source=push"))
        assertNull(DeepLink.routeOf("https://manyak.app/studio/submissions/s1"))
        assertNull(DeepLink.routeOf("https://evil.example/studio"))
    }

    @Test
    fun `스토리 상세와 이프 충전 경로를 해석한다`() {
        assertEquals(StoryDetailRoute("s1"), DeepLink.routeOf("https://manyak.app/stories/s1"))
        assertEquals(StoryDetailRoute("s1"), DeepLink.routeOf("https://www.manyak.app/stories/s1/"))
        assertEquals(MyCreditChargeRoute(), DeepLink.routeOf("https://manyak.app/my/credits"))
    }

    @Test
    fun `이프 충전은 tab 쿼리의 purchase, free, history를 각 탭으로 열고 나머지는 구매 탭이다`() {
        fun route(query: String) = DeepLink.routeOf("https://manyak.app/my/credits?$query")
        val purchase = MyCreditChargeRoute(CreditChargeInitialTab.PURCHASE)
        val free = MyCreditChargeRoute(CreditChargeInitialTab.FREE)
        val history = MyCreditChargeRoute(CreditChargeInitialTab.HISTORY)
        assertEquals(history, route("tab=history"))
        assertEquals(history, route("utm_source=push&utm_medium=fcm&tab=history&utm_campaign=credit_expiry"))
        assertEquals(history, DeepLink.routeOf("https://www.manyak.app/my/credits/?tab=history"))
        assertEquals(free, route("tab=free"))
        assertEquals(free, route("utm_source=push&tab=free"))
        assertEquals(purchase, route("tab=purchase"))
        assertEquals(purchase, route("tab=HISTORY"))
        assertEquals(purchase, route("tab=Free"))
        assertEquals(purchase, route("tab="))
        assertEquals(purchase, route("tab"))
        assertEquals(purchase, route("utm_source=push"))
        assertEquals(purchase, route("mytab=history"))
        assertEquals(purchase, MyCreditChargeRoute())
    }

    @Test
    fun `공지 목록과 상세 경로를 해석한다`() {
        assertEquals(NoticeListRoute, DeepLink.routeOf("https://manyak.app/notices"))
        assertEquals(NoticeDetailRoute("n1"), DeepLink.routeOf("https://manyak.app/notices/n1"))
        assertEquals(NoticeDetailRoute("n1"), DeepLink.routeOf("https://www.manyak.app/notices/n1/?utm=push"))
        assertNull(DeepLink.routeOf("https://manyak.app/notices/n1/extra"))
    }

    @Test
    fun `허용하지 않는 호스트와 스킴은 해석하지 않는다`() {
        assertNull(DeepLink.routeOf("https://evil.example/stories/s1"))
        assertNull(DeepLink.routeOf("https://manyak.app.evil.example/stories/s1"))
        assertNull(DeepLink.routeOf("http://manyak.app/stories/s1"))
        assertNull(DeepLink.routeOf("manyak.app/stories/s1"))
        assertNull(DeepLink.routeOf("not a url"))
        assertNull(DeepLink.routeOf("https://manyak.app:8443/studio"))
        assertNull(DeepLink.routeOf("https://user@manyak.app/studio"))
        assertEquals(StudioRoute, DeepLink.routeOf("https://manyak.app:443/studio"))
    }

    @Test
    fun `모르는 경로는 해석하지 않는다`() {
        assertNull(DeepLink.routeOf("https://manyak.app/"))
        assertNull(DeepLink.routeOf("https://manyak.app/stories"))
        assertNull(DeepLink.routeOf("https://manyak.app/stories/s1/extra"))
        assertNull(DeepLink.routeOf("https://manyak.app/my"))
        assertNull(DeepLink.routeOf("https://manyak.app/chats/c1"))
    }
}
