package app.manyak.chat.room.presentation.composer

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.manyak.designsystem.component.ManyakIconButton
import app.manyak.designsystem.component.ManyakProgressIndicator
import app.manyak.designsystem.component.keepKeyboardOnTap
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.chat.R as ChatR
import app.manyak.designsystem.R as DesignsystemR

/** 툴바의 아이콘 버튼. */
@Composable
internal fun ComposerIconButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = ManyakTheme.colors.textSubtle,
    enabled: Boolean = true,
) {
    ManyakIconButton(
        modifier = modifier.keepKeyboardOnTap(),
        iconRes = iconRes,
        contentDescription = contentDescription,
        onClick = onClick,
        size = ManyakTheme.sizes.controlSmall,
        iconSize = ManyakTheme.sizes.iconSmall,
        shape = ManyakTheme.shapes.menuItem,
        tint = tint,
        enabled = enabled,
    )
}

/** "상황 추가"·"대사 추가" 처럼 툴바에 놓이는 작은 채움 버튼. */
@Composable
internal fun ComposerChipButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Box(
        modifier =
            modifier
                .keepKeyboardOnTap()
                .heightIn(min = ManyakTheme.sizes.controlSmall)
                .clip(ManyakTheme.shapes.menuItem)
                .background(
                    if (enabled) ManyakTheme.colors.backgroundNeutral else ManyakTheme.colors.backgroundDisabled,
                ).border(ManyakTheme.sizes.borderWidth, ManyakTheme.colors.border, ManyakTheme.shapes.menuItem)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = ManyakTheme.spacing.component),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = ManyakTheme.typography.labelSmall,
            color = if (enabled) ManyakTheme.colors.text else ManyakTheme.colors.textDisabled,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 전송 버튼. 세 상태가 한 버튼을 나눠 쓰므로 **아이콘과 접근성 이름이 함께 바뀐다** — 아이콘만
 * 바뀌면 보조기술 사용자에게는 세 상태가 같은 버튼으로 읽힌다.
 */
@Composable
internal fun ComposerSendButton(
    state: SendButtonState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label =
        stringResource(
            when (state.icon) {
                SendButtonIcon.SPINNER -> ChatR.string.chat_composer_streaming
                SendButtonIcon.RANDOM -> ChatR.string.chat_composer_send_random
                SendButtonIcon.SEND -> ChatR.string.chat_composer_send
            },
        )
    Box(
        modifier =
            modifier
                .keepKeyboardOnTap()
                .size(ManyakTheme.sizes.controlSmall)
                .clip(ManyakTheme.shapes.menuItem)
                .background(if (state.enabled) ManyakTheme.colors.brand else ManyakTheme.colors.backgroundDisabled)
                .clickable(
                    enabled = state.enabled,
                    role = Role.Button,
                    onClickLabel = label,
                    onClick = onClick,
                ),
        contentAlignment = Alignment.Center,
    ) {
        val contentColor = if (state.enabled) ManyakTheme.colors.textInverse else ManyakTheme.colors.textDisabled
        if (state.icon == SendButtonIcon.SPINNER) {
            ManyakProgressIndicator(
                modifier = Modifier.size(ManyakTheme.sizes.iconSmall),
                color = contentColor,
            )
        } else {
            Icon(
                modifier = Modifier.size(ManyakTheme.sizes.iconSmall),
                painter =
                    painterResource(
                        if (state.icon ==
                            SendButtonIcon.RANDOM
                        ) {
                            DesignsystemR.drawable.ic_play_filled
                        } else {
                            DesignsystemR.drawable.ic_arrow_up
                        },
                    ),
                contentDescription = label,
                tint = contentColor,
            )
        }
    }
}

/**
 * 컴포저의 입력창. 여러 줄을 허용하되 [maxLines] 를 넘으면 그 안에서 스크롤한다.
 *
 * 편집 상태를 [TextFieldState] 로 받는다 — 강조 마커 삽입이 **커서 위치를 되돌려 놓아야** 하고,
 * 밖에서 값을 비울 때 IME 의 조합 중인 글자까지 함께 지워져야 한다.
 *
 * 테두리·배경은 **decorator 안**에 둔다. 포커스가 들어올 때 스크롤 컨테이너가 끌어올리는 범위가
 * decorator 전체라, 밖에 두면 커서 줄만 올라오고 나머지는 키보드에 가린다. [containerShape] 가
 * null 이면 그리지 않는다 — 일반 모드는 툴바까지 한 상자라 상자를 쓰는 쪽이 갖는다.
 */
@Composable
internal fun ComposerTextField(
    state: TextFieldState,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    textColor: Color = ManyakTheme.colors.text,
    contentPadding: PaddingValues =
        PaddingValues(
            horizontal = ManyakTheme.spacing.controlHorizontal,
            vertical = ManyakTheme.spacing.controlVertical,
        ),
    containerShape: CornerBasedShape? = ManyakTheme.shapes.control,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    leading: (@Composable () -> Unit)? = null,
    onDisabledTap: (() -> Unit)? = null,
    contentDescription: String? = null,
) {
    val focused by interactionSource.collectIsFocusedAsState()
    Box(modifier = modifier) {
        ComposerTextFieldBody(
            state = state,
            placeholder = placeholder,
            contentDescription = contentDescription,
            enabled = enabled,
            maxLines = maxLines,
            textColor = textColor,
            contentPadding = contentPadding,
            containerShape = containerShape,
            interactionSource = interactionSource,
            focused = focused,
            leading = leading,
        )
        // 잠긴 입력창은 터치를 받지 않아 아무 반응이 없다 — 위에 투명한 자리를 깔아 눌렀다는 것만 받는다.
        if (!enabled && onDisabledTap != null) {
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .clickable(interactionSource = null, indication = null, onClick = onDisabledTap),
            )
        }
    }
}

@Composable
@Suppress("LongParameterList")
private fun ComposerTextFieldBody(
    state: TextFieldState,
    placeholder: String,
    contentDescription: String?,
    enabled: Boolean,
    maxLines: Int,
    textColor: Color,
    contentPadding: PaddingValues,
    containerShape: CornerBasedShape?,
    interactionSource: MutableInteractionSource,
    focused: Boolean,
    leading: (@Composable () -> Unit)?,
) {
    BasicTextField(
        modifier =
            Modifier
                .fillMaxWidth()
                .keepKeyboardOnTap(enabled)
                .then(
                    if (contentDescription == null) {
                        Modifier
                    } else {
                        Modifier.semantics { this.contentDescription = contentDescription }
                    },
                ),
        state = state,
        enabled = enabled,
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = maxLines),
        textStyle =
            ManyakTheme.typography.bodyMedium.copy(
                color = if (enabled) textColor else ManyakTheme.colors.textDisabled,
            ),
        cursorBrush = SolidColor(textColor),
        interactionSource = interactionSource,
        decorator = { innerTextField ->
            Row(
                modifier = Modifier.composerFieldBox(containerShape, focused).padding(contentPadding),
                // 라벨은 여러 줄이 되어도 글자 덩이의 가운데에 선다.
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leading != null) {
                    leading()
                }
                // 비어 있을 때 placeholder 가 커서 높이보다 낮아 위로 붙는 것을 막는다.
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (state.text.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = ManyakTheme.typography.bodyMedium,
                            color = ManyakTheme.colors.textDisabled,
                        )
                    }
                    innerTextField()
                }
            }
        },
    )
}

/** 입력창의 테두리·배경. [shape] 가 null 이면 상자를 그리는 쪽이 따로 있다는 뜻이라 그대로 둔다. */
@Composable
private fun Modifier.composerFieldBox(
    shape: CornerBasedShape?,
    focused: Boolean,
): Modifier {
    if (shape == null) return this
    // 포커스가 들어오면 테두리를 진하게 올린다 — 스토리 제작 입력과 같은 규칙이다.
    val borderColor = if (focused) ManyakTheme.colors.borderInput else ManyakTheme.colors.border
    return this
        .heightIn(min = ManyakTheme.sizes.input)
        .clip(shape)
        .background(ManyakTheme.colors.surfaceRaised)
        .border(ManyakTheme.sizes.inputBorderWidth, borderColor, shape)
}
