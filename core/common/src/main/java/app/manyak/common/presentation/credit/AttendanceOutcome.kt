package app.manyak.common.presentation.credit

import android.content.Context
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.credit.AttendanceResult
import app.manyak.common.R as CommonR

/** 출석 결과. 화면이 토스트로 알린다. */
sealed interface AttendanceOutcome {
    data class Rewarded(
        val amount: Long,
    ) : AttendanceOutcome

    data object AlreadyDone : AttendanceOutcome

    data object Failed : AttendanceOutcome
}

fun DomainResult<AttendanceResult>.toAttendanceOutcome(): AttendanceOutcome =
    when (this) {
        is DomainResult.Success ->
            if (value.rewarded) AttendanceOutcome.Rewarded(value.amount ?: 0) else AttendanceOutcome.AlreadyDone
        is DomainResult.Failure -> AttendanceOutcome.Failed
    }

fun Context.attendanceMessage(outcome: AttendanceOutcome): String =
    when (outcome) {
        is AttendanceOutcome.Rewarded -> getString(CommonR.string.attendance_outcome_rewarded, outcome.amount)
        AttendanceOutcome.AlreadyDone -> getString(CommonR.string.attendance_outcome_already)
        AttendanceOutcome.Failed -> getString(CommonR.string.attendance_outcome_failed)
    }
