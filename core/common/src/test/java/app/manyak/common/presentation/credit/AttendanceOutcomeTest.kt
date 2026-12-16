package app.manyak.common.presentation.credit

import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.credit.AttendanceResult
import org.junit.Assert.assertEquals
import org.junit.Test

class AttendanceOutcomeTest {
    @Test
    fun `지급 여부와 실패를 출석 결과로 바꾼다`() {
        assertEquals(
            AttendanceOutcome.Rewarded(700),
            DomainResult.Success(AttendanceResult(rewarded = true, amount = 700)).toAttendanceOutcome(),
        )
        assertEquals(
            AttendanceOutcome.Rewarded(0),
            DomainResult.Success(AttendanceResult(rewarded = true, amount = null)).toAttendanceOutcome(),
        )
        assertEquals(
            AttendanceOutcome.AlreadyDone,
            DomainResult.Success(AttendanceResult(rewarded = false, amount = null)).toAttendanceOutcome(),
        )
        assertEquals(AttendanceOutcome.Failed, DomainResult.Failure(DomainError.Network).toAttendanceOutcome())
    }
}
