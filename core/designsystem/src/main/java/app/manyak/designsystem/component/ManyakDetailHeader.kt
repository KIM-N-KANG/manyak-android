package app.manyak.designsystem.component

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.designsystem.R as DesignsystemR

/**
 * 하위 목적지의 상단 헤더. 셸을 두르지 않는 전체 화면이라 제목과 뒤로가기를 화면이 직접 갖는다.
 *
 * @param titleTrailing 제목 오른쪽에 붙는 것(안내 툴팁 버튼 등).
 * @param trailing 헤더 오른쪽 끝에 두는 표시. 끝을 화면 gutter 선에 맞춘다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManyakDetailHeader(
    @StringRes titleRes: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    titleTrailing: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    TopAppBar(
        modifier = modifier,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.inline),
            ) {
                Text(
                    text = stringResource(titleRes),
                    style = ManyakTheme.typography.bodyLargeStrong,
                    color = ManyakTheme.colors.text,
                )
                titleTrailing?.invoke()
            }
        },
        navigationIcon = {
            ManyakIconButton(
                iconRes = DesignsystemR.drawable.ic_arrow_back,
                contentDescription = stringResource(DesignsystemR.string.detail_header_back),
                onClick = onBack,
            )
        },
        actions = {
            // 앱 바가 액션 줄 끝에 4dp를 이미 두어, 더하면 끝이 gutter 선에 온다.
            if (trailing != null) Box(modifier = Modifier.padding(end = ManyakTheme.spacing.component)) { trailing() }
        },
        // 화면 루트에서 적용한 safeDrawing 인셋이 중복되지 않게 한다.
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = ManyakTheme.colors.surface,
                titleContentColor = ManyakTheme.colors.text,
            ),
    )
}
