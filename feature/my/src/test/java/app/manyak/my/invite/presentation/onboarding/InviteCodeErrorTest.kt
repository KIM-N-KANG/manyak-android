package app.manyak.my.invite.presentation.onboarding

import app.manyak.common.domain.error.DomainError
import org.junit.Assert.assertEquals
import org.junit.Test
import app.manyak.my.R as MyR

class InviteCodeErrorTest {
    @Test
    fun `등록 실패를 상태와 코드로 나눠 문구와 분석 값을 고른다`() {
        val cases =
            listOf(
                server(400) to (MyR.string.invite_code_error_not_found to "not_found"),
                server(404) to (MyR.string.invite_code_error_not_found to "not_found"),
                server(409, "INVITE_SELF_CODE") to (MyR.string.invite_code_error_self to "self_code"),
                server(409, "INVITE_ALREADY_REDEEMED") to
                    (MyR.string.invite_code_error_already_redeemed to "already_redeemed"),
                server(409, "OTHER") to (MyR.string.invite_code_error_failed to "server"),
                server(409) to (MyR.string.invite_code_error_failed to "server"),
                server(400, "INVITE_SELF_CODE") to (MyR.string.invite_code_error_not_found to "not_found"),
                server(500) to (MyR.string.invite_code_error_failed to "server"),
                DomainError.Network to (MyR.string.invite_code_error_failed to "network"),
                DomainError.Unknown to (MyR.string.invite_code_error_failed to "server"),
            )
        for ((error, expected) in cases) {
            assertEquals(error.toString(), expected, error.inviteCodeMessageRes() to error.inviteCodeErrorType())
        }
    }

    private fun server(
        status: Int,
        code: String? = null,
    ) = DomainError.Server(status = status, code = code, requestId = null)
}
