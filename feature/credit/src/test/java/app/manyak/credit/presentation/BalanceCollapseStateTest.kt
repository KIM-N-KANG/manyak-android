package app.manyak.credit.presentation

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.assertEquals
import org.junit.Test

class BalanceCollapseStateTest {
    private val state = BalanceCollapseState().apply { onCollapsibleHeightChanged(BOX_HEIGHT) }

    @Test
    fun scrollingUpCollapsesBeforeContent() {
        val connection = state.connection { LONG_CONTENT }

        val consumed = connection.onPreScroll(Offset(0f, -100f), NestedScrollSource.UserInput)

        assertEquals(-100f, consumed.y)
        assertEquals(100f, state.collapsedPx)
    }

    @Test
    fun collapsesNoFurtherThanTheBox() {
        val connection = state.connection { LONG_CONTENT }

        val consumed = connection.onPreScroll(Offset(0f, -500f), NestedScrollSource.UserInput)

        assertEquals(-BOX_HEIGHT.toFloat(), consumed.y)
        assertEquals(BOX_HEIGHT.toFloat(), state.collapsedPx)
    }

    @Test
    fun collapsesNoFurtherThanContentCanScroll() {
        val connection = state.connection { 40 }

        connection.onPreScroll(Offset(0f, -100f), NestedScrollSource.UserInput)

        assertEquals(40f, state.collapsedPx)
    }

    @Test
    fun scrollingDownLeavesCollapseToContentFirst() {
        val connection = state.connection { LONG_CONTENT }
        connection.onPreScroll(Offset(0f, -100f), NestedScrollSource.UserInput)

        val consumed = connection.onPreScroll(Offset(0f, 50f), NestedScrollSource.UserInput)

        assertEquals(0f, consumed.y)
        assertEquals(100f, state.collapsedPx)
    }

    @Test
    fun leftoverDownwardScrollExpandsOnlyWhatIsCollapsed() {
        val connection = state.connection { LONG_CONTENT }
        connection.onPreScroll(Offset(0f, -100f), NestedScrollSource.UserInput)

        val consumed = connection.onPostScroll(Offset.Zero, Offset(0f, 300f), NestedScrollSource.UserInput)

        assertEquals(100f, consumed.y)
        assertEquals(0f, state.collapsedPx)
    }

    @Test
    fun shrinkingBoxClampsCollapse() {
        state.connection { LONG_CONTENT }.onPreScroll(Offset(0f, -BOX_HEIGHT.toFloat()), NestedScrollSource.UserInput)

        state.onCollapsibleHeightChanged(120)

        assertEquals(120f, state.collapsedPx)
    }

    @Test
    fun expandResetsCollapse() {
        state.connection { LONG_CONTENT }.onPreScroll(Offset(0f, -100f), NestedScrollSource.UserInput)

        state.expand()

        assertEquals(0f, state.collapsedPx)
    }

    private companion object {
        const val BOX_HEIGHT = 200
        const val LONG_CONTENT = 10_000
    }
}
