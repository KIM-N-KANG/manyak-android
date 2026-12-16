package app.manyak.designsystem.component

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * 목록 끝 [aheadItems] 항목 앞에 닿으면 다음 페이지를 잇는다. [enabled] 는 실패한 뒤 거짓이 되어야 한다.
 * 끝에 머무는 동안 같은 실패를 반복하게 되므로 그 자리에서는 재시도 버튼이 이어받는다.
 */
@Composable
fun LoadMoreWhenListEnds(
    listState: LazyListState,
    enabled: Boolean,
    aheadItems: Int = 0,
    onLoadMore: () -> Unit,
) {
    LoadMoreWhenEnds(listState, enabled, onLoadMore) {
        val layout = listState.layoutInfo
        isNearEnd(layout.visibleItemsInfo.lastOrNull()?.index, layout.totalItemsCount, aheadItems)
    }
}

/** [LoadMoreWhenListEnds] 의 그리드판. [aheadItems] 는 줄이 아니라 칸 수다. */
@Composable
fun LoadMoreWhenGridEnds(
    gridState: LazyGridState,
    enabled: Boolean,
    aheadItems: Int = 0,
    onLoadMore: () -> Unit,
) {
    LoadMoreWhenEnds(gridState, enabled, onLoadMore) {
        val layout = gridState.layoutInfo
        isNearEnd(layout.visibleItemsInfo.lastOrNull()?.index, layout.totalItemsCount, aheadItems)
    }
}

@Composable
private fun LoadMoreWhenEnds(
    scrollState: Any,
    enabled: Boolean,
    onLoadMore: () -> Unit,
    nearEnd: () -> Boolean,
) {
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    val currentNearEnd by rememberUpdatedState(nearEnd)

    // 스크롤 위치를 컴포지션에서 읽으면 프레임마다 다시 그린다. 배치 정보는 효과 안에서만 본다.
    LaunchedEffect(scrollState, enabled) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow { currentNearEnd() }
            .distinctUntilChanged()
            .collect { reached -> if (reached) currentOnLoadMore() }
    }
}

/** 배치 전이라 보이는 항목이 없으면 끝으로 치지 않는다. 첫 프레임에 다음 페이지를 미리 부르지 않게 한다. */
internal fun isNearEnd(
    lastVisibleIndex: Int?,
    totalItemsCount: Int,
    aheadItems: Int,
): Boolean = lastVisibleIndex != null && lastVisibleIndex >= totalItemsCount - 1 - aheadItems
