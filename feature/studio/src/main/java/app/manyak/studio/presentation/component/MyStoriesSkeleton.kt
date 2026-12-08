package app.manyak.studio.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import app.manyak.designsystem.component.SkeletonPlaceholder
import app.manyak.designsystem.component.SkeletonSizedBy
import app.manyak.designsystem.component.SkeletonTextLine
import app.manyak.designsystem.component.SkeletonTextLines
import app.manyak.designsystem.component.StoryBadgeScale
import app.manyak.designsystem.component.StoryGenreBadge
import app.manyak.designsystem.component.moreButtonTitleAlignment
import app.manyak.designsystem.component.rememberSkeletonPulseAlpha
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.studio.R as StudioR

/**
 * 조회 중 자리를 잡아 두는 골격. 카드와 **같은 행 구조**(3:4 표지와 제목 줄, 소개 두 줄, 뱃지 줄, 메타 줄)라
 * 목록이 도착할 때 요소가 튀지 않는다. 표지도 카드와 같은 [CoverWidth] 를 쓴다.
 *
 * 표시 여부는 호출부가 지연 판정으로 정한다. 금방 끝나는 조회에서는 아예 그리지 않는다.
 */
@Composable
internal fun MyStoriesSkeleton(modifier: Modifier = Modifier) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        // 아직 아무것도 없는 자리이므로 스크롤로 더 볼 것이 없다.
        userScrollEnabled = false,
    ) {
        item { MyStoryPlaceholders(withSectionTitle = true) }
    }
}

/**
 * 카드 골격 묶음. 초안 같은 로컬 카드가 먼저 그려진 목록에서는 그 아래 한 항목으로 서버 목록 자리를 잡는다.
 * 목록 전체를 덮을 때는 [withSectionTitle] 로 맨 위에 구역 제목 자리를 둔다.
 */
@Composable
internal fun MyStoryPlaceholders(
    modifier: Modifier = Modifier,
    withSectionTitle: Boolean = false,
) {
    val description = stringResource(StudioR.string.studio_loading)
    val alpha = rememberSkeletonPulseAlpha()

    Column(modifier = modifier.semantics { contentDescription = description }) {
        if (withSectionTitle) {
            // 구역 제목 줄은 제목 글줄이 높이를 정하고 옆 개수는 그보다 작아, 제목 한 줄 자리만 같은 여백으로 둔다.
            SkeletonTextLine(
                alpha = alpha,
                style = ManyakTheme.typography.titleMediumStrong,
                modifier =
                    Modifier
                        .padding(
                            start = ManyakTheme.spacing.gutter,
                            top = ManyakTheme.spacing.compact,
                            bottom = ManyakTheme.spacing.inline,
                        ).width(SectionTitleWidth),
            )
        }
        repeat(PLACEHOLDER_CARD_COUNT) {
            CardPlaceholder(alpha = alpha)
        }
    }
}

@Composable
private fun CardPlaceholder(
    alpha: Float,
    modifier: Modifier = Modifier,
) {
    Row(
        // 카드와 같은 자리 여백이라 목록이 도착할 때 표지 자리가 튀지 않는다.
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = ManyakTheme.spacing.gutter, vertical = ManyakTheme.spacing.compact),
        horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.gutter),
        verticalAlignment = Alignment.Top,
    ) {
        SkeletonPlaceholder(
            modifier = Modifier.width(CoverWidth).height(CoverHeight),
            alpha = alpha,
            shape = ManyakTheme.shapes.card,
        )
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = CoverHeight)
                    .padding(vertical = ManyakTheme.spacing.inline),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            TextLinesPlaceholder(alpha = alpha)
            MetaLinePlaceholder(
                alpha = alpha,
                modifier = Modifier.padding(top = ManyakTheme.spacing.inline),
            )
        }
    }
}

/** 제목 줄, 소개 두 줄, 뱃지 줄. 카드와 같은 순서와 줄마다 다른 위 여백으로 쌓인다. */
@Composable
private fun TextLinesPlaceholder(
    alpha: Float,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        TitleRowPlaceholder(alpha = alpha)
        SkeletonTextLines(
            alpha = alpha,
            style = ManyakTheme.typography.bodyMedium,
            lines = INTRO_LINES,
            modifier = Modifier.fillMaxWidth().padding(top = ManyakTheme.spacing.inline),
            lastLineWidthFraction = INTRO_LAST_LINE_WIDTH_FRACTION,
        )
        Row(
            modifier = Modifier.padding(top = ManyakTheme.spacing.compact),
            horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.inline),
        ) {
            BadgeWidths.forEach { width ->
                SkeletonSizedBy(alpha = alpha, modifier = Modifier.width(width)) {
                    StoryGenreBadge(text = "", scale = StoryBadgeScale.Large)
                }
            }
        }
    }
}

/**
 * 제목 줄. 카드는 제목 첫 줄 글자 가운데에 더보기 버튼을 맞춰 버튼이 글줄보다 위아래로 삐져나온 만큼 줄이 높다.
 * 같은 정렬로 버튼 자리를 비워 두어야 아래 소개와 뱃지 막대가 실제 줄 위치에 온다.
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

/** 제작일 자리. 카드와 같이 오른쪽 끝에 붙고, 높이는 메타 칩의 글줄이 정한다. */
@Composable
private fun MetaLinePlaceholder(
    alpha: Float,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        SkeletonTextLine(
            alpha = alpha,
            style = ManyakTheme.typography.bodyMedium,
            modifier = Modifier.width(MetaWideWidth),
        )
    }
}

/** 첫 화면을 채우고도 남는 만큼. 카드가 그리드가 아니라 행이 되며 한 화면에 들어가는 수가 줄었다. */
private const val PLACEHOLDER_CARD_COUNT = 5

private const val TITLE_WIDTH_FRACTION = 0.75f

/** 한 줄 소개는 좁은 글 영역에서 대개 두 줄을 채운다. */
private const val INTRO_LINES = 2

/** 소개 둘째 줄은 끝까지 차지하는 일이 드물어 짧게 그린다. */
private const val INTRO_LAST_LINE_WIDTH_FRACTION = 0.6f

/** 카드 제목 줄 끝 더보기 버튼(ManyakMoreButton)의 상자 크기. */
private val MoreButtonSize = 24.dp

private val BadgeWidths = listOf(72.dp, 56.dp)
private val SectionTitleWidth = 80.dp
private val MetaWideWidth = 72.dp
