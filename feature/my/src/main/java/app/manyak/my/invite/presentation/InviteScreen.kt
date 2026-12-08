package app.manyak.my.invite.presentation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.presentation.LocalAnalytics
import app.manyak.common.presentation.credit.LocalCreditPolicy
import app.manyak.common.presentation.credit.creditAmountText
import app.manyak.common.presentation.share.shareText
import app.manyak.designsystem.component.FocusScrollMargin
import app.manyak.designsystem.component.ManyakDetailHeader
import app.manyak.designsystem.component.ManyakTextField
import app.manyak.designsystem.component.ScrollEdgeFade
import app.manyak.designsystem.component.SkeletonTextLine
import app.manyak.designsystem.component.rememberDelayedProgressVisibility
import app.manyak.designsystem.component.rememberSkeletonPulseAlpha
import app.manyak.designsystem.credit.creditAmountSentence
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.my.invite.entity.Invite
import app.manyak.my.presentation.component.MyFieldLabel
import app.manyak.my.presentation.component.MyFieldMessage
import app.manyak.my.presentation.component.MyOutlineButton
import app.manyak.my.presentation.component.MyPrimaryButton
import app.manyak.designsystem.R as DesignsystemR
import app.manyak.my.R as MyR

/**
 * 친구 초대. 내 코드를 나눠 주는 일과 받은 코드를 등록하는 일이 한 화면에 있다.
 */
@Composable
fun InviteScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: InviteViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    LaunchedEffect(viewModel) { viewModel.onIntent(InviteIntent.Load) }

    // 토스트는 그 순간 문자열이 필요해 자리표시·쉬머를 둘 수 없다. 늦게 도착한 수치도 읽도록
    // 갱신되는 상태로 들고 있는다 — 화면을 띄운 뒤 코드를 내는 흐름이라 보통은 이미 도착해 있다.
    val redeemedMessage by
        rememberUpdatedState(
            stringResource(
                MyR.string.invite_code_redeemed,
                creditAmountText(LocalCreditPolicy.current?.inviteReward),
            ),
        )

    LaunchedEffect(viewModel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.uiEffect.collect { effect ->
                when (effect) {
                    InviteEffect.Redeemed ->
                        Toast.makeText(context, redeemedMessage, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    FocusScrollMargin {
        Column(
            modifier =
                modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            ManyakDetailHeader(titleRes = MyR.string.my_invite, onBack = onBack)
            InviteContent(
                state = state,
                onIntent = viewModel::onIntent,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun InviteContent(
    state: InviteUiState,
    onIntent: (InviteIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = ManyakTheme.spacing.gutter)
                    .padding(top = ManyakTheme.spacing.gutter, bottom = ManyakTheme.spacing.screenBottom),
            verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.block),
        ) {
            InviteHeadline()
            Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact)) {
                InviteCodeCard(state = state, onRetry = { onIntent(InviteIntent.Retry) })
                InviteShareActions(state = state)
            }
            InviteRedeemSection(state = state, onIntent = onIntent)
            InviteGuide()
        }
        ScrollEdgeFade(state = scrollState, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun InviteHeadline(modifier: Modifier = Modifier) {
    val inviteReward = LocalCreditPolicy.current?.inviteReward
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
    ) {
        Text(
            text = stringResource(MyR.string.invite_title),
            style = ManyakTheme.typography.titleLarge,
            color = ManyakTheme.colors.text,
        )
        Text(
            text =
                creditAmountSentence(
                    templateRes = MyR.string.invite_description,
                    amount = creditAmountText(inviteReward),
                    pending = inviteReward == null,
                    color = ManyakTheme.colors.textSubtle,
                ),
            style = ManyakTheme.typography.bodyLarge,
            color = ManyakTheme.colors.textSubtle,
        )
    }
}

/** 내 초대 코드 상자. 조회 중·실패·성공 셋 다 같은 자리에서 말한다. */
@Composable
private fun InviteCodeCard(
    state: InviteUiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val codeStyle = ManyakTheme.typography.titleLarge.copy(letterSpacing = CodeLetterSpacing)
    val monthlyRewardStyle = ManyakTheme.typography.bodySmall
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(ManyakTheme.colors.backgroundNeutral, ManyakTheme.shapes.card)
                .padding(ManyakTheme.spacing.gutter),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
    ) {
        Text(
            text = stringResource(MyR.string.invite_my_code),
            style = ManyakTheme.typography.bodyMediumStrong,
            color = ManyakTheme.colors.textSubtle,
        )
        when {
            state.isLoading -> {
                // 코드와 함께 오는 이번 달 보상 줄까지 자리를 잡아야 상자가 커지며 아래 버튼을 밀지 않는다.
                // 지연 구간에도 같은 크기의 빈 자리로 둔다.
                val showSkeleton = rememberDelayedProgressVisibility(inProgress = true)
                val alpha = if (showSkeleton) rememberSkeletonPulseAlpha() else 0f
                SkeletonTextLine(alpha = alpha, style = codeStyle, modifier = Modifier.width(CodeSkeletonWidth))
                SkeletonTextLine(
                    alpha = alpha,
                    style = monthlyRewardStyle,
                    modifier = Modifier.width(MonthlyRewardSkeletonWidth),
                )
            }

            state.isCodeUnavailable -> InviteCodeUnavailable(onRetry = onRetry)

            else ->
                Text(
                    text = state.inviteCode.orEmpty(),
                    style = codeStyle,
                    color = ManyakTheme.colors.text,
                )
        }
        val count = state.invite?.monthlyRewardCount
        val limit = state.invite?.monthlyRewardLimit
        if (state.inviteCode != null && count != null && limit != null) {
            Text(
                text = stringResource(MyR.string.invite_monthly_reward, count, limit),
                style = monthlyRewardStyle,
                color = ManyakTheme.colors.textSubtle,
            )
        }
    }
}

@Composable
private fun InviteCodeUnavailable(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
    ) {
        Text(
            text = stringResource(MyR.string.invite_code_load_failed),
            style = ManyakTheme.typography.bodyMedium,
            color = ManyakTheme.colors.textSubtle,
            textAlign = TextAlign.Center,
        )
        MyOutlineButton(label = stringResource(MyR.string.invite_retry), onClick = onRetry)
    }
}

/**
 * 복사와 공유. 둘 다 코드가 있어야 뜻이 있으므로 조회 전·실패에는 잠근다.
 *
 * 복사·공유는 도메인에 남는 일이 아니라 플랫폼 동작이라 화면이 직접 한다.
 */
@Composable
private fun InviteShareActions(
    state: InviteUiState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val analytics = LocalAnalytics.current
    val code = state.inviteCode
    val copied = stringResource(MyR.string.invite_code_copied)
    val copyFailed = stringResource(MyR.string.invite_code_copy_failed)
    val shareFailed = stringResource(MyR.string.invite_share_failed)
    // 공유 카드도 그 순간 문자열이 필요해 자리표시·쉬머를 둘 수 없다. 화면을 띄운 뒤 누르는 흐름이라
    // 그때는 수치가 도착해 있다.
    val rewardText = creditAmountText(LocalCreditPolicy.current?.inviteReward)
    val shareSubject = stringResource(MyR.string.invite_share_subject, rewardText)
    val shareMessage =
        stringResource(MyR.string.invite_share_message, rewardText, code.orEmpty(), state.shareUrl)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
    ) {
        MyOutlineButton(
            modifier = Modifier.weight(1f),
            label = stringResource(MyR.string.invite_copy_code),
            iconRes = DesignsystemR.drawable.ic_copy,
            enabled = code != null,
            onClick = {
                analytics.track(AnalyticsEvent.InviteCopyButtonClicked)
                val message = if (context.copyToClipboard(code.orEmpty())) copied else copyFailed
                // 안드로이드 13 부터는 시스템이 복사 확인을 직접 띄운다. 같은 말을 두 번 하지 않는다.
                if (message != copied || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            },
        )
        MyPrimaryButton(
            modifier = Modifier.weight(1f),
            label = stringResource(MyR.string.invite_share),
            iconRes = DesignsystemR.drawable.ic_share,
            enabled = code != null,
            onClick = {
                analytics.track(AnalyticsEvent.InviteShareButtonClicked)
                if (!context.shareText(subject = shareSubject, message = shareMessage)) {
                    Toast.makeText(context, shareFailed, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
}

@Composable
private fun InviteRedeemSection(
    state: InviteUiState,
    onIntent: (InviteIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.gutter),
    ) {
        Text(
            text = stringResource(MyR.string.invite_redeem_title),
            style = ManyakTheme.typography.titleMediumStrong,
            color = ManyakTheme.colors.text,
        )
        Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact)) {
            MyFieldLabel(text = stringResource(MyR.string.invite_code_label))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ManyakTextField(
                    modifier = Modifier.weight(1f),
                    value = state.code,
                    onValueChange = { onIntent(InviteIntent.CodeChanged(it)) },
                    placeholder = stringResource(MyR.string.invite_code_placeholder),
                    enabled = !state.isSubmitting,
                    isError = state.errorRes != null,
                    keyboardOptions =
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            autoCorrectEnabled = false,
                            // 코드가 영문·숫자라 한글 자판이 먼저 뜨지 않게 한다.
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Done,
                        ),
                    keyboardActions = KeyboardActions(onDone = { onIntent(InviteIntent.Redeem) }),
                )
                MyPrimaryButton(
                    label = stringResource(MyR.string.invite_redeem_submit),
                    isLoading = state.isSubmitting,
                    isCompact = true,
                    onClick = { onIntent(InviteIntent.Redeem) },
                )
            }
            state.errorRes?.let { errorRes ->
                MyFieldMessage(text = stringResource(errorRes), isError = true)
            }
        }
    }
}

@Composable
private fun InviteGuide(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.gutter),
    ) {
        Text(
            text = stringResource(MyR.string.invite_guide_title),
            style = ManyakTheme.typography.titleMediumStrong,
            color = ManyakTheme.colors.text,
        )
        // 항목 사이는 벌리지 않는다. 글머리 목록의 리듬은 행간이 만든다.
        Column {
            stringArrayResource(MyR.array.invite_guide_lines).forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact)) {
                    Text(
                        text = GUIDE_BULLET,
                        style = ManyakTheme.typography.bodyLarge,
                        color = ManyakTheme.colors.textSubtle,
                    )
                    Text(
                        text = line,
                        style = ManyakTheme.typography.bodyLarge,
                        color = ManyakTheme.colors.textSubtle,
                    )
                }
            }
        }
    }
}

/** @return 클립보드에 담았으면 true. 기기가 클립보드를 내주지 않으면 false 다. */
private fun Context.copyToClipboard(code: String): Boolean {
    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText(getString(MyR.string.invite_my_code), code))
    return true
}

/** 이용 안내의 글머리 기호. 목록 마크업이 없는 Compose 에서는 문자로 그린다. */
private const val GUIDE_BULLET = "·"

private val CodeSkeletonWidth = 128.dp
private val MonthlyRewardSkeletonWidth = 120.dp

/** 코드는 한 글자씩 읽어 옮겨 적는 값이라 자간을 벌린다. */
private val CodeLetterSpacing = 2.sp

@Preview(showBackground = true, name = "친구 초대 · 라이트")
@Composable
private fun InviteScreenPreview() {
    ManyakTheme(darkTheme = false) {
        InviteContent(
            state =
                InviteUiState(
                    isLoading = false,
                    invite = Invite(code = "ABCD1234", monthlyRewardCount = 2, monthlyRewardLimit = 10),
                    shareUrl = "https://manyak.app",
                ),
            onIntent = {},
        )
    }
}
