package app.manyak.my.invite.presentation.onboarding

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.manyak.common.presentation.credit.LocalCreditPolicy
import app.manyak.common.presentation.credit.creditAmountText
import app.manyak.designsystem.component.ManyakBottomSheet
import app.manyak.designsystem.component.ManyakProgressIndicator
import app.manyak.designsystem.component.ManyakTextButton
import app.manyak.designsystem.component.keepKeyboardOnTap
import app.manyak.designsystem.credit.creditAmountSentence
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.my.R as MyR

/**
 * 신규 가입 다음 실행의 홈 탭에 뜨는 초대 코드 안내.
 *
 * 회원 그래프 위에 얹고, 홈 탭이 보일 때만 그리는 것은 호출부가 정한다.
 * 건너뛰어도 자격은 서버가 들고 있으므로 나중에 친구 초대에서 다시 입력할 수 있다.
 */
@Composable
fun InviteOnboardingSheet(
    modifier: Modifier = Modifier,
    viewModel: InviteOnboardingViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    // 토스트는 그 순간 문자열이 필요해 자리표시·쉬머를 둘 수 없다. 늦게 도착한 수치도 읽도록
    // 갱신되는 상태로 들고 있는다 — 화면을 띄운 뒤 코드를 내는 흐름이라 보통은 이미 도착해 있다.
    val redeemedMessage by
        rememberUpdatedState(
            stringResource(
                MyR.string.invite_code_redeemed,
                creditAmountText(LocalCreditPolicy.current?.inviteReward),
            ),
        )

    val closeFailedMessage by rememberUpdatedState(
        LocalCreditPolicy.current?.inviteReward?.let { reward ->
            stringResource(MyR.string.invite_onboarding_redeemed_close_failed, creditAmountText(reward))
        } ?: stringResource(MyR.string.invite_onboarding_redeemed_close_failed_without_amount),
    )

    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.uiEffect.collect { effect ->
                when (effect) {
                    is InviteOnboardingEffect.Redeemed ->
                        Toast
                            .makeText(
                                context,
                                if (effect.closeFailed) closeFailedMessage else redeemedMessage,
                                Toast.LENGTH_SHORT,
                            ).show()
                    InviteOnboardingEffect.DismissFailed ->
                        Toast.makeText(context, MyR.string.invite_onboarding_close_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    if (state.isVisible) {
        InviteOnboardingContent(state = state, onIntent = viewModel::onIntent, modifier = modifier)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InviteOnboardingContent(
    state: InviteOnboardingUiState,
    onIntent: (InviteOnboardingIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val submitting by rememberUpdatedState(state.isSubmitting)
    // 등록 중에는 끌어내려 닫는 것도 막는다 — 결과가 나오기 전에 화면이 사라지면 어떤 요청이
    // 무엇이 됐는지 알 수 없다.
    val skip = { onIntent(InviteOnboardingIntent.Skip) }

    ManyakBottomSheet(
        modifier = modifier,
        // 스크림 탭·끌어내리기·뒤로가기는 "나중에 하기"와 같은 처리다.
        onDismissRequest = { if (!state.isSubmitting) skip() },
        // 등록 중에는 끌어내려 닫는 것도 막는다 — 결과가 나오기 전에 화면이 사라지면 어떤 요청이
        // 무엇이 됐는지 알 수 없다.
        dismissEnabled = !state.isSubmitting,
        // 안내 · 입력 · 동작 세 덩어리를 32로 떼어 놓고, 한 덩어리 안은 8로 붙인다.
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.block),
    ) {
        InviteOnboardingHeadline()
        Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact)) {
            Text(
                text = stringResource(MyR.string.invite_code_label),
                style = ManyakTheme.typography.labelLarge,
                color = ManyakTheme.colors.text,
            )
            InviteCodeField(
                code = state.code,
                enabled = !state.isSubmitting,
                isError = state.errorRes != null,
                onCodeChange = { onIntent(InviteOnboardingIntent.CodeChanged(it)) },
                onSubmit = { onIntent(InviteOnboardingIntent.Submit) },
            )
            state.errorRes?.let { errorRes ->
                Text(
                    text = stringResource(errorRes),
                    style = ManyakTheme.typography.bodySmall,
                    color = ManyakTheme.colors.textDanger,
                )
            }
        }
        InviteOnboardingActions(
            isSubmitting = state.isSubmitting,
            onSkip = skip,
            onSubmit = { onIntent(InviteOnboardingIntent.Submit) },
        )
    }
}

@Composable
private fun InviteOnboardingHeadline(modifier: Modifier = Modifier) {
    val inviteReward = LocalCreditPolicy.current?.inviteReward
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
    ) {
        Text(
            text =
                creditAmountSentence(
                    templateRes = MyR.string.invite_onboarding_title,
                    amount = creditAmountText(inviteReward),
                    pending = inviteReward == null,
                    color = ManyakTheme.colors.text,
                ),
            style = ManyakTheme.typography.titleLarge,
            color = ManyakTheme.colors.text,
        )
        Text(
            text = stringResource(MyR.string.invite_onboarding_description),
            style = ManyakTheme.typography.bodyLarge,
            color = ManyakTheme.colors.textSubtle,
        )
    }
}

/** 주 동작 아래에 보조색 텍스트 닫기를 둔다. */
@Composable
private fun InviteOnboardingActions(
    isSubmitting: Boolean,
    onSkip: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
    ) {
        Button(
            modifier = Modifier.fillMaxWidth().heightIn(min = ManyakTheme.sizes.control),
            onClick = onSubmit,
            enabled = !isSubmitting,
            shape = ManyakTheme.shapes.control,
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = ManyakTheme.colors.brand,
                    contentColor = ManyakTheme.colors.textInverse,
                    disabledContainerColor = ManyakTheme.colors.brand,
                    disabledContentColor = ManyakTheme.colors.textInverse,
                ),
        ) {
            Box(contentAlignment = Alignment.Center) {
                // 진행 중에도 라벨 자리를 유지해 버튼 폭이 스피너 폭으로 줄지 않게 한다.
                Text(
                    modifier = Modifier.alpha(if (isSubmitting) 0f else 1f),
                    text = stringResource(MyR.string.invite_onboarding_submit),
                    style = ManyakTheme.typography.labelLarge,
                )
                if (isSubmitting) {
                    ManyakProgressIndicator(
                        modifier = Modifier.size(ManyakTheme.sizes.icon),
                        color = ManyakTheme.colors.textInverse,
                    )
                }
            }
        }
        ManyakTextButton(
            modifier = Modifier.fillMaxWidth().heightIn(min = ManyakTheme.sizes.control),
            onClick = onSkip,
            enabled = !isSubmitting,
        ) {
            Text(
                text = stringResource(MyR.string.invite_onboarding_skip),
                style = ManyakTheme.typography.labelLarge,
                color = if (isSubmitting) ManyakTheme.colors.textDisabled else ManyakTheme.colors.textSubtle,
            )
        }
    }
}

/**
 * 초대 코드 입력창.
 *
 * **자동으로 초점을 주지 않는다** — 앱 진입과 동시에 뜨는 시트라 키보드가 함께 올라오면
 * 안내와 버튼을 가린다.
 */
@Composable
private fun InviteCodeField(
    code: String,
    enabled: Boolean,
    isError: Boolean,
    onCodeChange: (String) -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val borderColor =
        when {
            isError -> ManyakTheme.colors.borderDanger
            focused -> ManyakTheme.colors.borderInput
            else -> ManyakTheme.colors.border
        }
    BasicTextField(
        modifier = modifier.fillMaxWidth().keepKeyboardOnTap(enabled),
        value = code,
        onValueChange = onCodeChange,
        enabled = enabled,
        textStyle = ManyakTheme.typography.bodyMedium.copy(color = ManyakTheme.colors.text),
        cursorBrush = SolidColor(ManyakTheme.colors.text),
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                // 코드가 영문·숫자라 한글 자판이 먼저 뜨지 않게 한다.
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        interactionSource = interactionSource,
        decorationBox = { innerTextField ->
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = ManyakTheme.sizes.input)
                        .clip(ManyakTheme.shapes.control)
                        .background(ManyakTheme.colors.surfaceRaised)
                        .border(ManyakTheme.sizes.inputBorderWidth, borderColor, ManyakTheme.shapes.control)
                        .padding(
                            horizontal = ManyakTheme.spacing.controlHorizontal,
                            vertical = ManyakTheme.spacing.controlVertical,
                        ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (code.isEmpty()) {
                        Text(
                            text = stringResource(MyR.string.invite_code_placeholder),
                            style = ManyakTheme.typography.bodyMedium,
                            color = ManyakTheme.colors.textDisabled,
                            maxLines = 1,
                        )
                    }
                    innerTextField()
                }
            }
        },
    )
}

@Preview(name = "초대 코드 안내 · 라이트")
@Composable
private fun InviteOnboardingSheetPreview() {
    ManyakTheme(darkTheme = false) {
        InviteOnboardingContent(
            state = InviteOnboardingUiState(pending = true, code = "ABCD1234"),
            onIntent = {},
        )
    }
}
