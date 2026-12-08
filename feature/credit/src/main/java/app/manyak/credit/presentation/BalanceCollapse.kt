package app.manyak.credit.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 잔액 상자가 탭 내용과 함께 올라간 정도. 내용을 위로 밀면 내용보다 상자를 먼저 접고, 내용이 맨 위에 닿은 뒤
 * 더 내리면 상자를 편다. 탭 줄은 상자가 다 접히면 헤더 바로 아래에 남는다.
 */
@Stable
internal class BalanceCollapseState {
    /** 접을 수 있는 높이. 상자와 그 아래 탭 줄까지의 여백을 합친다. */
    var collapsiblePx by mutableIntStateOf(0)
        private set

    var collapsedPx by mutableFloatStateOf(0f)
        private set

    /** 상자 높이가 줄면 접힌 정도도 그 안으로 줄여, 펴는 끌기가 반응하지 않는 구간을 남기지 않는다. */
    fun onCollapsibleHeightChanged(heightPx: Int) {
        collapsiblePx = heightPx
        collapsedPx = collapsedPx.coerceAtMost(heightPx.toFloat())
    }

    /** 탭을 바꾸면 새 탭 내용이 맨 위에서 시작하므로 상자도 편다. */
    fun expand() {
        collapsedPx = 0f
    }

    /**
     * 탭 내용의 스크롤 컨테이너에 붙일 연결. [remainingForwardPx] 는 내용이 아래로 더 갈 수 있는 거리다.
     * 상자를 접으면 내용 자리가 그만큼 늘어 남은 거리도 같이 줄므로 그보다 더 접지 않는다. 그래야 짧은 내용에서
     * 상자만 올라가고 아래가 비는 일이 없다.
     *
     * 펴기는 내용이 다 쓰고 남은 끌기로만 해서, 당겨서 새로고침보다 먼저 받도록 새로고침 상자 안쪽에 붙인다.
     */
    fun connection(remainingForwardPx: () -> Int): NestedScrollConnection =
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (available.y >= 0f) return Offset.Zero
                val room = min(collapsiblePx - collapsedPx, remainingForwardPx().toFloat())
                val taken = min(-available.y, room).coerceAtLeast(0f)
                collapsedPx += taken
                return Offset(0f, -taken)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (available.y <= 0f) return Offset.Zero
                val taken = min(available.y, collapsedPx)
                collapsedPx -= taken
                return Offset(0f, taken)
            }
        }
}

/**
 * 구성 변경에서는 저장하지 않고 편 채로 다시 시작한다. 방향이 바뀌면 내용이 더 갈 수 있는 거리가 달라져,
 * 접힌 정도를 되살리면 짧아진 내용 아래가 빌 수 있다. 내용의 스크롤 위치는 그대로라 펴진 상자 아래에서 이어진다.
 */
@Composable
internal fun rememberBalanceCollapseState(): BalanceCollapseState = remember { BalanceCollapseState() }

/**
 * 상자 안 잔액 숫자 줄의 자리. 접힌 높이와 견줘 헤더 잔액이 나타나는 정도를 낸다.
 * 숫자 줄의 위아래 4분의 1은 글자 밖 여백이라, 가운데 절반이 헤더 아래 끝을 지나는 동안 0에서 1로 오른다.
 * 두 잔액이 함께 또렷한 순간이 없다.
 */
@Stable
internal class AmountLine {
    private var top by mutableFloatStateOf(0f)
    private var height by mutableFloatStateOf(0f)
    private var contentCoordinates: LayoutCoordinates? = null
    private var amountCoordinates: LayoutCoordinates? = null

    fun onContentPlaced(coordinates: LayoutCoordinates) {
        contentCoordinates = coordinates
        measure()
    }

    fun onAmountPlaced(coordinates: LayoutCoordinates) {
        amountCoordinates = coordinates
        measure()
    }

    fun revealProgress(collapsedPx: Float): Float {
        if (height <= 0f) return 0f
        return ((collapsedPx - top - height * HIDDEN_EDGE_FRACTION) / (height * REVEAL_SPAN_FRACTION))
            .coerceIn(0f, 1f)
    }

    private fun measure() {
        val content = contentCoordinates ?: return
        val amount = amountCoordinates ?: return
        if (!content.isAttached || !amount.isAttached) return
        top = content.localPositionOf(amount, Offset.Zero).y
        height = amount.size.height.toFloat()
    }
}

/** 접힌 만큼 위를 잘라 내는 상자 자리. 내용은 제 높이로 재고 위로 밀어 놓는다. */
@Composable
internal fun CollapsibleBalance(
    collapse: BalanceCollapseState,
    amountLine: AmountLine,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable =
                        measurable.measure(
                            constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity),
                        )
                    val collapsed = collapse.collapsedPx.roundToInt().coerceIn(0, placeable.height)
                    layout(placeable.width, placeable.height - collapsed) { placeable.place(0, -collapsed) }
                },
    ) {
        Column(
            modifier =
                Modifier
                    .onSizeChanged { size -> collapse.onCollapsibleHeightChanged(size.height) }
                    .onPlaced(amountLine::onContentPlaced),
        ) {
            content()
        }
    }
}

private const val HIDDEN_EDGE_FRACTION = 0.25f
private const val REVEAL_SPAN_FRACTION = 0.5f
