package app.manyak.chat.list.presentation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.manyak.chat.entity.ChatSummary
import app.manyak.common.presentation.time.label
import app.manyak.common.presentation.time.relativeTimeOf
import app.manyak.designsystem.component.ManyakMoreButton
import app.manyak.designsystem.component.MetaChip
import app.manyak.designsystem.component.STORY_THUMBNAIL_ASPECT_RATIO
import app.manyak.designsystem.component.StoryCover
import app.manyak.designsystem.component.moreButtonTitleAlignment
import app.manyak.designsystem.theme.ManyakTheme
import java.text.NumberFormat
import app.manyak.chat.R as ChatR
import app.manyak.designsystem.R as DesignsystemR

/**
 * 채팅 목록 카드. 스토리 목록의 2열 그리드와 달리 세로 1열의 가로 행인데, 채팅을 가려내는 단서가
 * 표지가 아니라 "어디까지 읽었는지"이기 때문이다 — 같은 스토리로 채팅을 여럿 만들 수 있어 표지만으로는
 * 구분되지 않는다.
 *
 * 카드 전체가 채팅방 진입이고, 제목 줄 오른쪽 더보기 버튼과 길게 누르기가 같은 옵션 시트를
 * 연다 — 내 스토리 카드와 같은 문법이다.
 *
 * 제목·미리보기가 **1줄 고정**이라 텍스트 길이와 무관하게 카드 높이가 같다. 표지가 3:4 라 폭을
 * 정하면 높이가 따라오고, 세로 여백까지 더해 터치 타깃 48dp 는 자연히 넘는다.
 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun ChatCard(
    chat: ChatSummary,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    ChatCardContent(
        chat = chat,
        onOptionsClick = onLongClick,
        modifier =
            modifier
                .fillMaxWidth()
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = stringResource(ChatR.string.chat_list_card_action),
                    onLongClickLabel = stringResource(ChatR.string.chat_list_card_options),
                    onClick = onClick,
                    // 길게 누르기는 화면에 드러나지 않는 제스처라 시트가 열리는 순간 손으로도 알린다.
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongClick()
                    },
                ).padding(
                    horizontal = ManyakTheme.spacing.gutter,
                    vertical = ManyakTheme.spacing.compact,
                ),
    )
}

@Composable
private fun ChatCardContent(
    chat: ChatSummary,
    onOptionsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StoryCover(
            thumbnailUrl = chat.thumbnailUrl,
            // 표지는 카드의 텍스트 줄이 이미 말하는 것을 되풀이하므로 낭독 대상이 아니다.
            modifier = Modifier.width(CoverWidth).clearAndSetSemantics { },
            // 작은 표지라 목록 카드 표지보다 곡률을 한 단계 줄인다.
            shape = ManyakTheme.shapes.thumbnail,
            showBorder = true,
        )
        // 제목과 미리보기는 위에 붙고 메타 줄만 아래 끝으로 내려가 표지 아랫변에 맞는다. 내 스토리 카드와 같은 배치다.
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = CoverHeight)
                    .padding(vertical = ManyakTheme.spacing.hairline),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.inline)) {
                val titleStyle = ManyakTheme.typography.bodyLargeStrong
                Row(horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact)) {
                    StoryTitle(
                        title = chat.storyTitle,
                        style = titleStyle,
                        modifier = Modifier.weight(1f).alignBy(FirstBaseline),
                    )
                    ManyakMoreButton(
                        contentDescription = stringResource(ChatR.string.chat_list_card_options),
                        onClick = onOptionsClick,
                        modifier = moreButtonTitleAlignment(titleStyle),
                    )
                }
                LastStoryPreview(preview = chat.lastStoryPreview)
            }
            ChatMeta(
                turnCount = chat.turnCount,
                updatedAtEpochMillis = chat.updatedAtEpochMillis,
                // 남는 자리가 없을 때도 제목과 미리보기 사이보다 넓게 띄워 메타 줄이 따로 읽히게 한다.
                modifier = Modifier.padding(top = ManyakTheme.spacing.compact),
            )
        }
    }
}

/**
 * 스토리 제목. 참조 스토리가 삭제되면 빈 문자열이 정상 값이라 그 자리에 상태를 적는다 —
 * 스토리는 사라져도 채팅은 계속 열 수 있고, 줄을 비워 두면 무엇의 채팅인지 알 수 없다.
 */
@Composable
private fun StoryTitle(
    title: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val isDeleted = title.isBlank()
    Text(
        modifier = modifier,
        text = if (isDeleted) stringResource(ChatR.string.chat_list_deleted_story) else title,
        style = style,
        color = if (isDeleted) ManyakTheme.colors.textSubtlest else ManyakTheme.colors.text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * 마지막 장면 미리보기. 서버는 마지막 AI 출력을 자르지 않고 보내므로 절단은 여기서 한다.
 * 완료 턴이 없는 채팅(생성 직후)은 빈 문자열이 정상 값이라 안내 문구가 그 자리를 맡는다.
 */
@Composable
private fun LastStoryPreview(
    preview: String,
    modifier: Modifier = Modifier,
) {
    val isEmpty = preview.isBlank()
    Text(
        modifier = modifier,
        text = if (isEmpty) stringResource(ChatR.string.chat_list_preview_empty) else preview,
        style = ManyakTheme.typography.bodyMedium,
        color = if (isEmpty) ManyakTheme.colors.textSubtlest else ManyakTheme.colors.textSubtle,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 턴 수와 마지막 활동 시각. 시각을 읽을 수 없으면 그 칩만 빠지고 턴 수는 남는다. */
@Composable
private fun ChatMeta(
    turnCount: Long,
    updatedAtEpochMillis: Long?,
    modifier: Modifier = Modifier,
) {
    val formattedTurnCount = remember(turnCount) { NumberFormat.getIntegerInstance().format(turnCount) }
    // 화면에 떠 있는 동안 다시 세지 않는다 — 1분마다 도는 타이머를 두면 목록 전체가 주기적으로 다시 그려진다.
    val relativeTime =
        remember(updatedAtEpochMillis) {
            updatedAtEpochMillis?.let { millis -> relativeTimeOf(millis, System.currentTimeMillis()) }
        }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetaChip(
            iconRes = DesignsystemR.drawable.ic_comment_dots,
            text = formattedTurnCount,
            description = stringResource(ChatR.string.chat_list_turn_count_description, formattedTurnCount),
        )
        relativeTime?.let { time ->
            val label = time.label()
            MetaChip(
                iconRes = DesignsystemR.drawable.ic_calendar,
                text = label,
                description = stringResource(ChatR.string.chat_list_updated_at_description, label),
            )
        }
    }
}

/** 카드에서 표지가 차지하는 폭. 표지가 글 영역보다 높아야 메타 줄을 아래 끝으로 내릴 자리가 생긴다. */
internal val CoverWidth: Dp = 56.dp

/** 표지 높이. 3:4 라 폭에서 따라오고(약 75dp), 글 영역이 이 높이를 최소치로 삼는다. */
internal val CoverHeight: Dp = CoverWidth / STORY_THUMBNAIL_ASPECT_RATIO
