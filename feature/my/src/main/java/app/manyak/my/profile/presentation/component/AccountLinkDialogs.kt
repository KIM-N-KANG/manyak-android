package app.manyak.my.profile.presentation.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.manyak.common.entity.auth.AuthProvider
import app.manyak.designsystem.component.ManyakPrimaryButton
import app.manyak.designsystem.component.ManyakTextButton
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.my.presentation.component.labelRes
import app.manyak.my.R as MyR

/**
 * 연동 시작 확인.
 *
 * 버튼을 누르자마자 제공자 창으로 보내지 않는 이유는 두 가지다 — **대상이 아니라 현재 로그인한
 * 제공자의 인증 창이 먼저** 뜨고(재인증 선행), 한 번 연동하면 해제할 수 없다. 둘 다 예고가 없으면
 * 사용자가 흐름을 오해한다.
 *
 * 명시적 이탈 버튼이 있어 닫기(X)는 두지 않고, [inProgress] 동안에는 바깥 탭·뒤로가기로도 닫히지
 * 않는다 — 진행 중 이탈로 어느 단계까지 갔는지 알 수 없게 되는 것을 막는다.
 */
@Composable
internal fun AccountLinkConfirmDialog(
    current: AuthProvider,
    target: AuthProvider,
    inProgress: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentLabel = stringResource(current.labelRes)
    val targetLabel = stringResource(target.labelRes)
    AlertDialog(
        modifier = modifier,
        onDismissRequest = { if (!inProgress) onDismiss() },
        containerColor = ManyakTheme.colors.surfaceRaised,
        shape = ManyakTheme.shapes.overlay,
        title = {
            Text(
                text = stringResource(MyR.string.my_link_confirm_title, targetLabel),
                style = ManyakTheme.typography.titleMedium,
                color = ManyakTheme.colors.text,
            )
        },
        text = { ConfirmDescription(currentLabel = currentLabel, targetLabel = targetLabel) },
        confirmButton = {
            ManyakPrimaryButton(
                label = stringResource(MyR.string.my_link_confirm_action),
                onClick = onConfirm,
                loading = inProgress,
            )
        },
        dismissButton = {
            ManyakTextButton(onClick = onDismiss, enabled = !inProgress) {
                Text(
                    text = stringResource(MyR.string.my_link_confirm_cancel),
                    style = ManyakTheme.typography.labelLarge,
                    color = ManyakTheme.colors.textSubtle,
                )
            }
        },
    )
}

@Composable
private fun ConfirmDescription(
    currentLabel: String,
    targetLabel: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact)) {
        DialogBodyText(
            stringResource(
                MyR.string.my_link_confirm_benefit,
                stringResource(AuthProvider.KAKAO.labelRes),
                stringResource(AuthProvider.GOOGLE.labelRes),
            ),
        )
        DialogBodyText(stringResource(MyR.string.my_link_confirm_reauth, currentLabel, targetLabel))
        DialogBodyText(stringResource(MyR.string.my_link_confirm_irreversible))
    }
}

/**
 * 이미 다른 마냑 계정에 붙어 있는 소셜 계정이었다.
 *
 * 사라지는 토스트로는 "그럼 어떻게 하나"에 답할 수 없어 다이얼로그로 안내한다. "기존 계정으로
 * 로그인하기" 버튼은 두지 않는다 — 현재 세션 로그아웃이라는 큰 부수효과를 한 번의 탭에 묶지 않는다.
 */
@Composable
internal fun LinkedToOtherUserDialog(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AlertDialog(
        modifier = modifier,
        onDismissRequest = onDismiss,
        containerColor = ManyakTheme.colors.surfaceRaised,
        shape = ManyakTheme.shapes.overlay,
        title = {
            Text(
                text = stringResource(MyR.string.my_link_other_user_title),
                style = ManyakTheme.typography.titleMedium,
                color = ManyakTheme.colors.text,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact)) {
                DialogBodyText(stringResource(MyR.string.my_link_other_user_reason))
                DialogBodyText(stringResource(MyR.string.my_link_other_user_action_guide))
            }
        },
        confirmButton = {
            ManyakPrimaryButton(label = stringResource(MyR.string.common_confirm), onClick = onDismiss)
        },
    )
}

@Composable
private fun DialogBodyText(text: String) {
    Text(
        text = text,
        style = ManyakTheme.typography.bodyMedium,
        color = ManyakTheme.colors.textSubtle,
    )
}
