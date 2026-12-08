package app.manyak.chat.list.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.manyak.designsystem.component.STORY_THUMBNAIL_ASPECT_RATIO
import app.manyak.designsystem.component.SkeletonPlaceholder
import app.manyak.designsystem.component.SkeletonTextLine
import app.manyak.designsystem.component.moreButtonTitleAlignment
import app.manyak.designsystem.component.rememberSkeletonPulseAlpha
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.chat.R as ChatR

/**
 * 조회 중 자리를 잡아 두는 골격. 카드와 **같은 행 구조**(3:4 표지와 제목 줄, 미리보기 줄, 메타 줄)라
 * 목록이 도착할 때 요소가 튀지 않는다.
 *
 * 표시 여부는 호출부가 지연 판정으로 정한다. 금방 끝나는 조회에서는 아예 그리지 않는다.
 */
@Composable
internal fun ChatListSkeleton(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(ChatR.string.chat_list_loading)
    val alpha = rememberSkeletonPulseAlpha()

    LazyColumn(
        modifier = modifier.fillMaxSize().semantics { contentDescription = description },
        contentPadding = contentPadding,
        // 아직 아무것도 없는 자리이므로 스크롤로 더 볼 것이 없다.
        userScrollEnabled = false,
    ) {
        items(PLACEHOLDER_ROW_COUNT) {
            RowPlaceholder(alpha = alpha)
        }
    }
}

@Composable
private fun RowPlaceholder(
    alpha: Float,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(
                    horizontal = ManyakTheme.spacing.gutter,
                    vertical = ManyakTheme.spacing.compact,
                ),
        horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkeletonPlaceholder(
            modifier = Modifier.width(CoverWidth).aspectRatio(STORY_THUMBNAIL_ASPECT_RATIO),
            alpha = alpha,
            shape = ManyakTheme.shapes.thumbnail,
        )
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = CoverHeight)
                    .padding(vertical = ManyakTheme.spacing.hairline),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.inline)) {
                TitleRowPlaceholder(alpha = alpha)
                SkeletonTextLine(
                    alpha = alpha,
                    style = ManyakTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = ManyakTheme.spacing.compact),
                horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact, Alignment.End),
            ) {
                val metaStyle = ManyakTheme.typography.bodyMedium
                SkeletonTextLine(alpha = alpha, style = metaStyle, modifier = Modifier.width(MetaNarrowWidth))
                SkeletonTextLine(alpha = alpha, style = metaStyle, modifier = Modifier.width(MetaWideWidth))
            }
        }
    }
}

/**
 * 제목 줄. 카드는 제목 첫 줄 글자 가운데에 더보기 버튼을 맞춰, 버튼이 글줄보다 위아래로 삐져나온 만큼 줄이 높다.
 * 같은 정렬로 버튼 자리를 비워 두어야 아래 미리보기 막대가 실제 줄 위치에 온다.
 */
@Composable
private fun TitleRowPlaceholder(alpha: Float) {
    val titleStyle = ManyakTheme.typography.bodyLargeStrong
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
    ) {
        Box(modifier = Modifier.weight(1f).alignBy(FirstBaseline)) {
            SkeletonTextLine(
                alpha = alpha,
                style = titleStyle,
                modifier = Modifier.fillMaxWidth(TITLE_WIDTH_FRACTION),
            )
        }
        Spacer(modifier = moreButtonTitleAlignment(titleStyle).size(MoreButtonSize))
    }
}

/** 첫 화면을 채우고도 남는 만큼. 카드가 그리드가 아니라 행이라 제작 탭보다 여러 줄이 들어간다. */
private const val PLACEHOLDER_ROW_COUNT = 8

private const val TITLE_WIDTH_FRACTION = 0.5f

/** 카드 제목 줄 끝 더보기 버튼(ManyakMoreButton)의 상자 크기. */
private val MoreButtonSize = 24.dp

private val MetaNarrowWidth = 32.dp
private val MetaWideWidth = 56.dp
