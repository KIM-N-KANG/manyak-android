package app.manyak.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** 목록 끝 감지가 언제 다음 페이지를 부르고 언제 멈추는지 본다. */
class LoadMoreWhenEndsTest {
    @get:Rule
    val compose = createComposeRule()

    private var itemCount by mutableIntStateOf(0)
    private var enabled by mutableStateOf(true)
    private var cursor by mutableStateOf("first")
    private var onLoadMore by mutableStateOf<() -> Unit>({ loads++ })
    private var loads = 0

    private fun showList(
        count: Int,
        aheadItems: Int = 0,
    ) {
        itemCount = count
        compose.setContent {
            val listState = rememberLazyListState()
            key(cursor) {
                LoadMoreWhenListEnds(
                    listState = listState,
                    enabled = enabled,
                    aheadItems = aheadItems,
                    onLoadMore = onLoadMore,
                )
            }
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag(LIST_TAG)) {
                items(itemCount) { Box(Modifier.height(ROW_HEIGHT)) }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun listShorterThanScreenLoadsOnceWithoutScrolling() {
        showList(count = 3)
        compose.runOnIdle { assertEquals(1, loads) }
    }

    @Test
    fun failureStopsUntilEnabledAgain() {
        showList(count = 3)
        enabled = false
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, loads) }
        enabled = true
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(2, loads) }
    }

    @Test
    fun newKeyRejudgesWhileStillAtEnd() {
        showList(count = 3)
        cursor = "second"
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(2, loads) }
    }

    @Test
    fun aheadItemsLoadBeforeReachingEnd() {
        showList(count = LONG_LIST, aheadItems = LONG_LIST)
        compose.runOnIdle { assertEquals(1, loads) }
    }

    @Test
    fun latestCallbackIsCalled() {
        var latest = 0
        showList(count = LONG_LIST)
        compose.runOnIdle { assertEquals(0, loads) }
        onLoadMore = { latest++ }
        compose.waitForIdle()
        compose.onNodeWithTag(LIST_TAG).performScrollToIndex(LONG_LIST - 1)
        compose.runOnIdle {
            assertEquals(0, loads)
            assertEquals(1, latest)
        }
    }

    private companion object {
        const val LIST_TAG = "list"
        const val LONG_LIST = 100
        val ROW_HEIGHT = 48.dp
    }
}
