package app.manyak.root

import androidx.navigation3.runtime.NavKey
import app.manyak.core.navigation.MainTabsRoute
import app.manyak.core.navigation.MyCreditChargeRoute
import app.manyak.core.navigation.MyInviteRoute
import app.manyak.core.navigation.StoryDetailRoute
import org.junit.Assert.assertEquals
import org.junit.Test

class NavBackStackOpsTest {
    /** 연타한 두 번째 누름이 같은 화면을 한 겹 더 쌓으면 뒤로가기를 두 번 눌러야 셸로 돌아온다. */
    @Test
    fun `같은 목적지는 두 번 쌓지 않고 인자가 다르면 따로 쌓는다`() {
        val stack = mutableListOf<NavKey>(MainTabsRoute)

        stack.push(MyInviteRoute)
        stack.push(MyInviteRoute)
        stack.push(MyCreditChargeRoute())
        stack.push(MyCreditChargeRoute())
        stack.push(StoryDetailRoute("a"))
        stack.push(StoryDetailRoute("b"))
        stack.push(StoryDetailRoute("a"))

        assertEquals(
            listOf(MainTabsRoute, MyInviteRoute, MyCreditChargeRoute(), StoryDetailRoute("a"), StoryDetailRoute("b")),
            stack,
        )
    }
}
