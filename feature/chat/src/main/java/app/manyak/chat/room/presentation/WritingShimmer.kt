package app.manyak.chat.room.presentation

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import app.manyak.designsystem.component.rememberTextShimmerBrush
import app.manyak.designsystem.theme.ManyakTheme

/** 기존 채팅 대기 문구의 색과 속도를 유지한다. */
@Composable
internal fun rememberWritingShimmerBrush(): Brush =
    rememberTextShimmerBrush(
        base = ManyakTheme.colors.textSubtlest,
        highlight = ManyakTheme.colors.textSubtlestShimmer,
        durationMillis = 2_000,
    )
