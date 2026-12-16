package app.manyak.network.data.api

import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.network.data.interceptor.SessionUnavailableException
import app.manyak.network.entity.TokenAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import retrofit2.Response
import java.io.IOException

class ApiCallTest {
    @Test
    fun `본문이 있는 성공은 값을 돌려준다`() {
        assertEquals(DomainResult.Success("value"), runBlocking { apiCall { Response.success("value") } })
    }

    @Test
    fun `본문이 없는 성공은 역직렬화 실패다`() {
        val result = runBlocking { apiCall { Response.success<String>(204, null as String?) } }

        assertEquals(DomainResult.Failure(DomainError.Serialization), result)
    }

    @Test
    fun `401은 인증 거절, 403은 계정 정지로 바꾼다`() {
        assertEquals(DomainError.Unauthorized, errorResponse<Unit>(401).toDomainError())
        assertEquals(DomainError.AccountSuspended, errorResponse<Unit>(403).toDomainError())
    }

    @Test
    fun `그 밖의 실패는 서버 코드와 요청 ID를 담는다`() {
        val response =
            errorResponse<String>(
                409,
                body = """{"status":409,"code":"DRAFT_CONFLICT","extra":1}""",
                requestId = "req-1",
            )

        val result = runBlocking { apiCall<String> { response } }

        assertEquals(
            DomainResult.Failure(DomainError.Server(status = 409, code = "DRAFT_CONFLICT", requestId = "req-1")),
            result,
        )
    }

    @Test
    fun `해석할 수 없거나 빈 오류 본문은 코드 없이 남긴다`() {
        assertEquals(null, errorResponse<Unit>(500, body = "<html>bad gateway</html>").parseErrorCode())
        assertEquals(null, errorResponse<Unit>(500, body = "").parseErrorCode())
        assertEquals(
            DomainError.Server(status = 502, code = null, requestId = null),
            errorResponse<Unit>(502, body = "{").toDomainError(),
        )
    }

    @Test
    fun `호출자가 넘긴 오류 매핑을 쓴다`() {
        val result = runBlocking { apiCall<String>(mapError = { DomainError.Unknown }) { errorResponse<String>(401) } }

        assertEquals(DomainResult.Failure(DomainError.Unknown), result)
    }

    @Test
    fun `입출력 예외와 토큰 없음은 네트워크 실패, 직렬화 예외는 역직렬화 실패다`() {
        val failures =
            listOf(
                IOException("timeout"),
                SessionUnavailableException(TokenAccess.NoSession),
                SerializationException("broken"),
            ).map { failure -> runBlocking { apiCall<String> { throw failure } } }

        assertEquals(
            listOf(
                DomainError.Network,
                DomainError.Network,
                DomainError.Serialization,
            ).map { DomainResult.Failure(it) },
            failures,
        )
    }

    @Test
    fun `취소는 실패로 바꾸지 않고 전파한다`() {
        assertThrows(CancellationException::class.java) {
            runBlocking { apiCall<String> { throw CancellationException("left") } }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking { emptyBodyApiCall { throw CancellationException("left") } }
        }
    }

    @Test
    fun `본문 없는 호출은 204를 성공으로, 실패 응답과 예외는 같은 규칙으로 바꾼다`() {
        assertEquals(
            DomainResult.Success(Unit),
            runBlocking {
                emptyBodyApiCall { Response.success<Unit>(204, null as Unit?) }
            },
        )
        assertEquals(
            DomainResult.Failure(DomainError.Server(status = 404, code = "NOT_FOUND", requestId = "req-2")),
            runBlocking {
                emptyBodyApiCall {
                    errorResponse(
                        404,
                        body = """{"code":"NOT_FOUND"}""",
                        requestId = "req-2",
                    )
                }
            },
        )
        assertEquals(
            DomainResult.Failure(DomainError.Network),
            runBlocking { emptyBodyApiCall { throw SessionUnavailableException(TokenAccess.SessionEnded) } },
        )
        assertEquals(
            DomainResult.Failure(DomainError.Serialization),
            runBlocking { emptyBodyApiCall { throw SerializationException("broken") } },
        )
    }

    private fun <T> errorResponse(
        code: Int,
        body: String = "",
        requestId: String? = null,
    ): Response<T> =
        Response.error(
            body.toResponseBody(),
            okhttp3.Response
                .Builder()
                .request(Request.Builder().url("https://fixture.invalid/").build())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("fixture")
                .apply { requestId?.let { header(HEADER_REQUEST_ID, it) } }
                .build(),
        )
}
