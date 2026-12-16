package app.manyak.create.additionalinfo.presentation

import androidx.compose.runtime.Composable
import app.manyak.common.presentation.credit.CreditShortageUiState
import app.manyak.designsystem.credit.CreditShortageSheet

/** 완성 전 잔액 선검사가 연 이프 부족 시트. */
@Composable
internal fun AdditionalInfoCreditShortageSheet(
    sheet: CreditShortageUiState,
    onIntent: (CreateAdditionalInfoIntent) -> Unit,
) {
    CreditShortageSheet(
        attendanceVisible = sheet.canClaimAttendance,
        isClaimingAttendance = sheet.isClaimingAttendance,
        isCharging = sheet.isCharging,
        onCharge = { onIntent(CreateAdditionalInfoIntent.CreditShortageCharge) },
        onClaimAttendance = { onIntent(CreateAdditionalInfoIntent.CreditShortageAttendance) },
        onDismiss = { onIntent(CreateAdditionalInfoIntent.CreditShortageDismissed) },
    )
}
