package app.manyak.designsystem.component

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import app.manyak.designsystem.theme.ManyakTheme

/** 골격 조각 하나. 한 화면의 조각들은 [rememberSkeletonPulseAlpha] 하나를 공유해 함께 맥동시킨다. */
@Composable
fun SkeletonPlaceholder(
    alpha: Float,
    modifier: Modifier = Modifier,
    shape: Shape = ManyakTheme.shapes.pill,
) {
    Box(
        modifier =
            modifier
                .alpha(alpha)
                .clip(shape)
                // 보조 배경색은 화면 바탕과 거의 같아 맥동으로 옅어지면 빈 화면과 구분되지 않는다.
                .background(ManyakTheme.colors.border),
    )
}

/**
 * [sizer] 를 보이지 않게 그려 실제 글줄, 뱃지, 버튼과 같은 크기를 잡고 그 자리를 골격으로 채운다.
 * 높이를 dp 로 박아 두면 글자 크기를 바꿨을 때 골격과 실제 화면의 높이가 어긋나 내용이 올 때 튄다.
 */
@Composable
fun SkeletonSizedBy(
    alpha: Float,
    modifier: Modifier = Modifier,
    shape: Shape = ManyakTheme.shapes.pill,
    sizer: @Composable () -> Unit,
) {
    Box(modifier = modifier) {
        InvisibleSizer(sizer)
        SkeletonPlaceholder(modifier = Modifier.matchParentSize(), alpha = alpha, shape = shape)
    }
}

/**
 * 글 한 줄 자리의 막대. 자리 높이는 [style] 로 그린 실제 한 줄과 같고, 막대는 그 가운데 글자 높이로 둔다.
 * 행간을 자르지 않는 읽기용 글은 줄 상자가 글자보다 커서 상자 전체를 칠하면 덩어리처럼 보인다. 폭은 [modifier] 로 정한다.
 */
@Composable
fun SkeletonTextLine(
    alpha: Float,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        InvisibleSizer { Text(text = "", style = style, maxLines = 1) }
        SkeletonSizedBy(alpha = alpha, modifier = Modifier.fillMaxWidth()) {
            Text(text = "", style = style.copy(lineHeight = TextUnit.Unspecified), maxLines = 1)
        }
    }
}

/**
 * [lines] 줄 글 자리. 같은 줄 수의 실제 글과 높이가 같고, 줄마다 글자 높이의 막대를 실제 줄 위치에 둔다.
 * 마지막 줄은 [lastLineWidthFraction] 폭만 그려 문단 끝처럼 보이게 한다. 폭은 [modifier] 로 정한다.
 */
@Composable
fun SkeletonTextLines(
    alpha: Float,
    style: TextStyle,
    lines: Int,
    modifier: Modifier = Modifier,
    lastLineWidthFraction: Float = DEFAULT_LAST_LINE_WIDTH_FRACTION,
) {
    Box(modifier = modifier) {
        InvisibleSizer { Text(text = "", style = style, minLines = lines, maxLines = lines) }
        // 한 줄 자리를 양끝에 붙여 나누면 첫 줄 위와 끝 줄 아래의 행간을 자르는 글에서도 줄마다 실제 줄 위치에 온다.
        Column(modifier = Modifier.matchParentSize(), verticalArrangement = Arrangement.SpaceBetween) {
            repeat(lines) { index ->
                val isShortLine = lines > 1 && index == lines - 1
                SkeletonTextLine(
                    alpha = alpha,
                    style = style,
                    modifier = Modifier.fillMaxWidth(if (isShortLine) lastLineWidthFraction else 1f),
                )
            }
        }
    }
}

@Composable
private fun InvisibleSizer(content: @Composable () -> Unit) {
    Box(modifier = Modifier.alpha(0f).clearAndSetSemantics {}) { content() }
}

/** 정지한 회색 덩어리는 비어 있는 화면과 구분되지 않아, 옅게 맥동시켜 조회 중임을 드러낸다. */
@Composable
fun rememberSkeletonPulseAlpha(): Float {
    val alpha by rememberSkeletonPulse()
    return alpha
}

/**
 * [rememberSkeletonPulseAlpha] 의 상태. 실제 목록 옆에 골격을 잇는 곳은 값을 그리기 단계에서만 읽어야 맥동이
 * 목록 전체를 프레임마다 다시 구성하지 않는다.
 */
@Composable
fun rememberSkeletonPulse(): State<Float> {
    val transition = rememberInfiniteTransition(label = "skeleton-pulse")
    return transition.animateFloat(
        initialValue = 1f,
        targetValue = PULSE_MIN_ALPHA,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = PULSE_DURATION_MILLIS),
                repeatMode = RepeatMode.Reverse,
            ),
        label = "skeleton-pulse-alpha",
    )
}

private const val DEFAULT_LAST_LINE_WIDTH_FRACTION = 0.66f
private const val PULSE_MIN_ALPHA = 0.5f
private const val PULSE_DURATION_MILLIS = 700
