package app.manyak.designsystem.component

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadMoreWhenEndsTest {
    @Test
    fun lastItemVisibleIsEnd() {
        assertTrue(isNearEnd(lastVisibleIndex = 9, totalItemsCount = 10, aheadItems = 0))
    }

    @Test
    fun itemBeforeLastIsNotEndWithoutAhead() {
        assertFalse(isNearEnd(lastVisibleIndex = 8, totalItemsCount = 10, aheadItems = 0))
    }

    @Test
    fun withinAheadItemsIsNearEnd() {
        assertTrue(isNearEnd(lastVisibleIndex = 6, totalItemsCount = 10, aheadItems = 3))
        assertFalse(isNearEnd(lastVisibleIndex = 5, totalItemsCount = 10, aheadItems = 3))
    }

    @Test
    fun listShorterThanAheadIsNearEnd() {
        assertTrue(isNearEnd(lastVisibleIndex = 0, totalItemsCount = 2, aheadItems = 6))
    }

    @Test
    fun nothingVisibleIsNotEnd() {
        assertFalse(isNearEnd(lastVisibleIndex = null, totalItemsCount = 0, aheadItems = 0))
        assertFalse(isNearEnd(lastVisibleIndex = null, totalItemsCount = 10, aheadItems = 6))
    }
}
