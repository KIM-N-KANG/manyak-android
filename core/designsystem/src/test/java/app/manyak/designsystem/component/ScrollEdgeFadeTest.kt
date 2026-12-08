package app.manyak.designsystem.component

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollEdgeFadeTest {
    @Test
    fun emptyListHasNothingLeft() {
        assertEquals(0, layout(items = emptyList(), total = 0).remainingForwardScrollPx())
    }

    @Test
    fun unseenLastItemCountsAsFar() {
        val info = layout(items = listOf(item(index = 3, offset = 900, size = 200)), total = 10)
        assertEquals(Int.MAX_VALUE, info.remainingForwardScrollPx())
    }

    @Test
    fun lastItemBelowViewportLeavesItsOverflowAndBottomPadding() {
        val info = layout(items = listOf(item(index = 9, offset = 900, size = 200)), total = 10, afterPadding = 32)
        assertEquals(132, info.remainingForwardScrollPx())
    }

    @Test
    fun scrolledToEndLeavesNothing() {
        val info = layout(items = listOf(item(index = 9, offset = 768, size = 200)), total = 10, afterPadding = 32)
        assertEquals(0, info.remainingForwardScrollPx())
    }

    @Test
    fun shortListLeavesNothing() {
        val info = layout(items = listOf(item(index = 1, offset = 100, size = 100)), total = 2)
        assertEquals(0, info.remainingForwardScrollPx())
    }

    private fun item(
        index: Int,
        offset: Int,
        size: Int,
    ): LazyListItemInfo =
        object : LazyListItemInfo {
            override val index = index
            override val key: Any = index
            override val offset = offset
            override val size = size
        }

    private fun layout(
        items: List<LazyListItemInfo>,
        total: Int,
        afterPadding: Int = 0,
    ): LazyListLayoutInfo =
        object : LazyListLayoutInfo {
            override val visibleItemsInfo = items
            override val viewportStartOffset = 0
            override val viewportEndOffset = VIEWPORT_END
            override val totalItemsCount = total
            override val viewportSize = IntSize(VIEWPORT_WIDTH, VIEWPORT_END)
            override val orientation = Orientation.Vertical
            override val reverseLayout = false
            override val beforeContentPadding = 0
            override val afterContentPadding = afterPadding
            override val mainAxisItemSpacing = 0
        }

    private companion object {
        const val VIEWPORT_END = 1000
        const val VIEWPORT_WIDTH = 400
    }
}
