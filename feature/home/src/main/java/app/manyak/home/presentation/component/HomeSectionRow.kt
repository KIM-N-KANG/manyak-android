package app.manyak.home.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.manyak.designsystem.component.STORY_THUMBNAIL_ASPECT_RATIO
import app.manyak.designsystem.component.SkeletonPlaceholder
import app.manyak.designsystem.component.SkeletonSizedBy
import app.manyak.designsystem.component.SkeletonTextLine
import app.manyak.designsystem.component.SkeletonTextLines
import app.manyak.designsystem.component.StoryBadgeScale
import app.manyak.designsystem.component.StoryGenreBadge
import app.manyak.designsystem.component.rememberSkeletonPulse
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.home.R as HomeR

/**
 * 홈 섹션 하나. 이름 아래 가로로 넘기는 카드 줄을 둔다. 카드 두 장과 셋째 카드의 앞부분이 보여 넘길 카드가
 * 있음을 알린다. 넘기는 버튼과 더 보기는 두지 않고 손으로 끌어 넘긴다.
 */
@Composable
internal fun HomeSectionRow(
    name: String,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    cards: LazyListScope.(cardWidth: Dp) -> Unit,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.component)) {
        Text(
            modifier = Modifier.padding(horizontal = ManyakTheme.spacing.gutter).semantics { heading() },
            text = name,
            style = ManyakTheme.typography.titleLarge,
            color = ManyakTheme.colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        SectionCards(listState = listState, cards = cards)
    }
}

@Composable
private fun SectionCards(
    listState: LazyListState = rememberLazyListState(),
    userScrollEnabled: Boolean = true,
    cards: LazyListScope.(cardWidth: Dp) -> Unit,
) {
    val gutter = ManyakTheme.spacing.gutter
    val cardGap = ManyakTheme.spacing.compact
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // 셋째 카드가 오른쪽 끝에 왼쪽 여백에서 간격을 뺀 폭만큼 보이게 두 장의 폭을 정한다. 카드 시작점이 왼쪽
        // 여백에 맞은 자리에서는 앞 카드도 같은 폭만 남아 양옆이 같다. 스냅이 없어 끌다 멈춘 자리에서는 다를 수 있다.
        val peekWidth = gutter - cardGap
        val cardWidth = (maxWidth - gutter - cardGap * 2 - peekWidth) / 2
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = gutter),
            horizontalArrangement = Arrangement.spacedBy(cardGap),
            userScrollEnabled = userScrollEnabled,
        ) {
            cards(cardWidth)
        }
    }
}

/**
 * 조회 중 자리를 잡아 두는 골격. 섹션 두 개와 섹션마다 카드 세 장으로 실제 섹션과 **같은 구조**라
 * 목록이 도착할 때 요소가 튀지 않는다. 표시 여부는 호출부가 지연 판정으로 정한다.
 */
@Composable
internal fun HomeSectionsSkeleton(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(HomeR.string.home_loading)
    val pulse = rememberSkeletonPulse()
    val alpha = { pulse.value }

    LazyColumn(
        modifier = modifier.fillMaxSize().semantics { contentDescription = description },
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.block),
        // 아직 아무것도 없는 자리이므로 스크롤로 더 볼 것이 없다.
        userScrollEnabled = false,
    ) {
        items(PLACEHOLDER_SECTION_COUNT) {
            Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.component)) {
                SkeletonTextLine(
                    alpha = alpha,
                    style = ManyakTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = ManyakTheme.spacing.gutter).width(SectionNameWidth),
                )
                SectionCards(userScrollEnabled = false) { cardWidth ->
                    items(PLACEHOLDER_CARD_COUNT) {
                        CardPlaceholder(alpha = alpha, modifier = Modifier.width(cardWidth))
                    }
                }
            }
        }
    }
}

@Composable
private fun CardPlaceholder(
    alpha: () -> Float,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
    ) {
        SkeletonPlaceholder(
            modifier = Modifier.fillMaxWidth().aspectRatio(STORY_THUMBNAIL_ASPECT_RATIO),
            alpha = alpha,
            shape = ManyakTheme.shapes.card,
        )
        Column(modifier = Modifier.padding(horizontal = ManyakTheme.spacing.inline)) {
            SkeletonTextLine(
                alpha = alpha,
                style = ManyakTheme.typography.bodyLargeStrong,
                modifier = Modifier.fillMaxWidth(TITLE_WIDTH_FRACTION),
            )
            SkeletonTextLines(
                alpha = alpha,
                style = ManyakTheme.typography.bodyMedium,
                lines = INTRO_LINES,
                modifier = Modifier.fillMaxWidth().padding(top = ManyakTheme.spacing.hairline),
            )
            Row(
                modifier = Modifier.padding(top = ManyakTheme.spacing.compact),
                horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.inline),
            ) {
                listOf(GenreWideWidth, GenreNarrowWidth).forEach { width ->
                    SkeletonSizedBy(alpha = alpha, modifier = Modifier.width(width)) {
                        StoryGenreBadge(text = "", scale = StoryBadgeScale.Compact)
                    }
                }
            }
        }
    }
}

private const val PLACEHOLDER_SECTION_COUNT = 2
private const val PLACEHOLDER_CARD_COUNT = 3

private const val TITLE_WIDTH_FRACTION = 0.75f

private const val INTRO_LINES = 2

private val SectionNameWidth = 128.dp
private val GenreWideWidth = 48.dp
private val GenreNarrowWidth = 40.dp
