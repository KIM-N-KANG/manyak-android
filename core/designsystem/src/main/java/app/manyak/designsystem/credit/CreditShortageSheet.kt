package app.manyak.designsystem.credit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import app.manyak.designsystem.component.ManyakBottomSheet
import app.manyak.designsystem.component.ManyakNeutralButton
import app.manyak.designsystem.component.ManyakPrimaryButton
import app.manyak.designsystem.component.ManyakTextButton
import app.manyak.designsystem.theme.ManyakTheme
import app.manyak.designsystem.R as DesignsystemR

/**
 * 회원 이프 부족 안내. 채팅방과 간편 제작이 화면에 머문 채 이프가 모자란 것을 알았을 때 띄운다.
 *
 * @param attendanceVisible 오늘 출석하지 않았을 때만 참이다. 출석 여부를 모르면 출석 버튼을 두지 않는다.
 * @param isCharging 충전으로 떠나기 전에 입력을 보관하는 중. 충전 버튼에 진행 표시를 둔다.
 */
@Composable
fun CreditShortageSheet(
    attendanceVisible: Boolean,
    isClaimingAttendance: Boolean,
    isCharging: Boolean,
    onCharge: () -> Unit,
    onClaimAttendance: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val busy = isClaimingAttendance || isCharging
    ManyakBottomSheet(
        modifier = modifier,
        onDismissRequest = onDismiss,
        // 요청 중에는 닫히지 않는다. 결과를 못 본 채 시트만 사라진다.
        dismissEnabled = !busy,
        verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.block),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact)) {
            Text(
                text = stringResource(DesignsystemR.string.credit_shortage_title),
                style = ManyakTheme.typography.titleLarge,
                color = ManyakTheme.colors.text,
            )
            Text(
                text = stringResource(DesignsystemR.string.credit_shortage_description),
                style = ManyakTheme.typography.bodyLarge,
                color = ManyakTheme.colors.textSubtle,
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ManyakTheme.spacing.compact),
        ) {
            ManyakPrimaryButton(
                modifier = Modifier.fillMaxWidth().heightIn(min = ManyakTheme.sizes.control),
                label = stringResource(DesignsystemR.string.credit_shortage_charge),
                onClick = onCharge,
                enabled = !busy,
                loading = isCharging,
            )
            if (attendanceVisible) {
                ManyakNeutralButton(
                    modifier = Modifier.fillMaxWidth(),
                    label =
                        stringResource(
                            if (isClaimingAttendance) {
                                DesignsystemR.string.credit_shortage_attendance_in_progress
                            } else {
                                DesignsystemR.string.credit_shortage_attendance
                            },
                        ),
                    onClick = onClaimAttendance,
                    enabled = !busy,
                )
            }
            // 다른 시트와 같이 주 동작 아래에 보조색 텍스트 닫기를 둔다.
            ManyakTextButton(
                modifier = Modifier.fillMaxWidth().heightIn(min = ManyakTheme.sizes.control),
                onClick = onDismiss,
                enabled = !busy,
            ) {
                Text(
                    text = stringResource(DesignsystemR.string.credit_shortage_close),
                    style = ManyakTheme.typography.labelLarge,
                    color = if (busy) ManyakTheme.colors.textDisabled else ManyakTheme.colors.textSubtle,
                )
            }
        }
    }
}

@Preview(name = "이프 부족 · 미출석")
@Composable
private fun CreditShortageSheetPreview() {
    ManyakTheme(darkTheme = false) {
        CreditShortageSheet(
            attendanceVisible = true,
            isClaimingAttendance = false,
            isCharging = false,
            onCharge = {},
            onClaimAttendance = {},
            onDismiss = {},
        )
    }
}
