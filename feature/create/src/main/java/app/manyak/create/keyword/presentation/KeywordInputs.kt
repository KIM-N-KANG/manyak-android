package app.manyak.create.keyword.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import app.manyak.designsystem.component.ManyakAddButton
import app.manyak.designsystem.component.ManyakInputCounter
import app.manyak.designsystem.component.ManyakTextButton
import app.manyak.designsystem.component.ManyakTextField
import app.manyak.designsystem.component.SkeletonSizedBy
import app.manyak.designsystem.component.clearFocusOnTap
import app.manyak.designsystem.component.rememberDelayedProgressVisibility
import app.manyak.designsystem.component.rememberSkeletonPulseAlpha
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.create.R as CreateR

@Composable
internal fun KeywordChip(
    name: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background = if (selected) ManyakTheme.colors.backgroundBrandSubtle else ManyakTheme.colors.surfaceRaised
    val borderColor = if (selected) ManyakTheme.colors.borderBrand else ManyakTheme.colors.border
    val textColor =
        when {
            selected -> ManyakTheme.colors.textBrand
            enabled -> ManyakTheme.colors.text
            else -> ManyakTheme.colors.textDisabled
        }
    Box(
        modifier =
            modifier
                .heightIn(min = ManyakTheme.sizes.input)
                .clip(ManyakTheme.shapes.control)
                .background(background)
                .border(ManyakTheme.sizes.borderWidth, borderColor, ManyakTheme.shapes.control)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = enabled,
                    onClick = onClick,
                ).padding(
                    horizontal = ManyakTheme.spacing.controlHorizontal,
                    vertical = ManyakTheme.spacing.controlVertical,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = name, style = ManyakTheme.typography.bodyMedium, color = textColor, maxLines = 1)
    }
}

/**
 * 칩 목록을 받는 중의 자리. 칩마다 빈 [KeywordChip] 으로 높이를 재고, 폭은 서버 목록 순서대로 이름 글자 수를
 * 본떠 목록이 와도 줄 수가 거의 같다. 지연 전에는 같은 자리를 투명하게 둬, 빨리 끝나는 조회에서도 아래 항목이
 * 올라왔다가 다시 밀려나지 않는다.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeywordChipSkeleton(
    kind: KeywordChipSkeletonKind,
    modifier: Modifier = Modifier,
) {
    val visible = rememberDelayedProgressVisibility(inProgress = true)
    val pulseAlpha = rememberSkeletonPulseAlpha()
    val alpha = if (visible) pulseAlpha else 0f
    val density = LocalDensity.current
    // 글 폭은 sp 로 셈해 글자 크기를 키우면 실제 칩처럼 함께 넓어진다.
    val glyphWidth = ManyakTheme.typography.bodyMedium.fontSize * HANGUL_GLYPH_WIDTH_EM
    val chipPadding = ManyakTheme.spacing.controlHorizontal * 2
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
    ) {
        kind.glyphCounts.forEach { glyphs ->
            SkeletonSizedBy(
                alpha = alpha,
                modifier = Modifier.width(chipPadding + with(density) { (glyphWidth * glyphs).toDp() }),
                shape = ManyakTheme.shapes.control,
            ) {
                KeywordChip(name = "", selected = false, enabled = false, onClick = {})
            }
        }
        if (kind.withAddButton) {
            SkeletonSizedBy(alpha = alpha, shape = ManyakTheme.shapes.control) {
                ManyakAddButton(
                    label = stringResource(CreateR.string.create_add_keyword),
                    enabled = false,
                    onClick = {},
                )
            }
        }
    }
}

/**
 * 칩 골격의 모양. 글자 수는 서버가 주는 목록(대표 장르와 인물 특징)의 순서를 본뜬 값이라, 목록이 바뀌면 줄 수만
 * 조금 어긋난다. 특징 칩 목록은 끝에 "키워드 추가" 버튼이 붙는다.
 */
@Suppress("MagicNumber") // 칩 이름의 글자 수를 늘어놓은 자료라 하나씩 이름 붙일 상수가 아니다.
internal enum class KeywordChipSkeletonKind(
    val glyphCounts: List<Int>,
    val withAddButton: Boolean,
) {
    Genre(glyphCounts = listOf(4, 2, 6, 3, 2, 2, 4, 5, 5, 3, 2, 3, 2, 2, 2), withAddButton = false),
    ProtagonistFeature(glyphCounts = listOf(2, 2, 2, 3, 2, 3, 3, 3, 3, 4, 4, 3, 4, 3, 3), withAddButton = true),
    SupportingFeature(glyphCounts = listOf(4, 3, 3, 4, 3, 2, 3, 5, 2, 2), withAddButton = true),
}

/** Pretendard 한글 한 글자의 폭. 글자 크기에 대한 배율이다. */
private const val HANGUL_GLYPH_WIDTH_EM = 0.864f

@Composable
internal fun AddKeywordDialog(
    categoryLabel: String,
    placeholder: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var showEmptyError by rememberSaveable { mutableStateOf(false) }
    val submit = { if (input.isBlank()) showEmptyError = true else onSubmit(input.trim()) }

    AlertDialog(
        modifier = Modifier.clearFocusOnTap(),
        onDismissRequest = onDismiss,
        containerColor = ManyakTheme.colors.surfaceRaised,
        shape = ManyakTheme.shapes.overlay,
        title = {
            Text(
                text = stringResource(CreateR.string.create_add_keyword_dialog_title, categoryLabel),
                style = ManyakTheme.typography.titleMedium,
                color = ManyakTheme.colors.text,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact)) {
                Text(
                    text = stringResource(CreateR.string.create_add_keyword_dialog_description),
                    style = ManyakTheme.typography.bodyMedium,
                    color = ManyakTheme.colors.textSubtle,
                )
                AddKeywordDialogBody(
                    input = input,
                    placeholder = placeholder,
                    showEmptyError = showEmptyError,
                    onInputChange = { newValue ->
                        input = newValue.take(CreateKeywordUiState.CUSTOM_TAG_MAX_LENGTH)
                        if (newValue.isNotBlank()) showEmptyError = false
                    },
                    onDone = submit,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = submit,
                shape = ManyakTheme.shapes.control,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = ManyakTheme.colors.brand,
                        contentColor = ManyakTheme.colors.textInverse,
                    ),
            ) {
                Text(text = stringResource(CreateR.string.create_dialog_add), style = ManyakTheme.typography.labelLarge)
            }
        },
        dismissButton = {
            ManyakTextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(CreateR.string.create_dialog_close),
                    style = ManyakTheme.typography.labelLarge,
                    color = ManyakTheme.colors.textSubtle,
                )
            }
        },
    )
}

@Composable
private fun AddKeywordDialogBody(
    input: String,
    placeholder: String,
    showEmptyError: Boolean,
    onInputChange: (String) -> Unit,
    onDone: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact)) {
        Text(
            modifier = Modifier.padding(top = ManyakTheme.spacing.compact),
            text = stringResource(CreateR.string.create_add_keyword_label),
            style = ManyakTheme.typography.labelLarge,
            color = ManyakTheme.colors.text,
        )
        ManyakTextField(
            value = input,
            onValueChange = onInputChange,
            placeholder = placeholder,
            isError = showEmptyError,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            trailing = {
                ManyakInputCounter(
                    length = input.length,
                    maxLength = CreateKeywordUiState.CUSTOM_TAG_MAX_LENGTH,
                )
            },
        )
        if (showEmptyError) {
            Text(
                text = stringResource(CreateR.string.create_add_keyword_error_empty),
                style = ManyakTheme.typography.bodySmall,
                color = ManyakTheme.colors.textDanger,
            )
        }
    }
}
