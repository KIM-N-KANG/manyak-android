package app.manyak.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.tooling.preview.Preview
import app.manyak.designsystem.theme.ManyakTheme

/**
 * brand 채움 주 동작 버튼. [loading] 동안은 탭을 막되 brand 채움을 유지하고 라벨 자리에 스피너를 겹친다.
 * [enabled] 가 거짓이면서 진행 중이 아닐 때만 비활성 색이다.
 *
 * 높이와 폭은 놓이는 자리(시트 하단, 다이얼로그)마다 달라 [modifier] 로 받는다.
 */
@Composable
fun ManyakPrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val colors = ManyakTheme.colors
    Button(
        modifier = modifier,
        onClick = onClick,
        enabled = enabled && !loading,
        shape = ManyakTheme.shapes.control,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = colors.brand,
                contentColor = colors.textInverse,
                disabledContainerColor = if (loading) colors.brand else colors.backgroundDisabled,
                disabledContentColor = if (loading) colors.textInverse else colors.textDisabled,
            ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            // 진행 중에도 라벨 자리를 유지해 버튼 폭이 스피너 폭으로 줄지 않게 한다.
            Text(
                modifier = Modifier.alpha(if (loading) 0f else 1f),
                text = label,
                style = ManyakTheme.typography.labelLarge,
            )
            if (loading) {
                ManyakProgressIndicator(
                    modifier = Modifier.size(ManyakTheme.sizes.icon),
                    color = colors.textInverse,
                )
            }
        }
    }
}

@Preview(showBackground = true, name = "주 버튼, 진행 중")
@Composable
private fun ManyakPrimaryButtonLoadingPreview() {
    ManyakTheme(darkTheme = false) {
        ManyakPrimaryButton(
            modifier = Modifier.fillMaxWidth().heightIn(min = ManyakTheme.sizes.control),
            label = "확인",
            onClick = {},
            loading = true,
        )
    }
}
