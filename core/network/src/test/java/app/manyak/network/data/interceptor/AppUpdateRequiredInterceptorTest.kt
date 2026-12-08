package app.manyak.network.data.interceptor

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class AppUpdateRequiredInterceptorTest {
    @Test
    fun `426 signals a required update and still returns the response`() {
        var signals = 0
        val interceptor = AppUpdateRequiredInterceptor { { signals++ } }

        execute(interceptor, code = 426).use { assertEquals(426, it.code) }

        assertEquals(1, signals)
    }

    @Test
    fun `other failures do not signal`() {
        var signals = 0
        val interceptor = AppUpdateRequiredInterceptor { { signals++ } }

        listOf(200, 400, 401, 403, 500).forEach { code -> execute(interceptor, code).close() }

        assertEquals(0, signals)
    }

    private fun execute(
        interceptor: AppUpdateRequiredInterceptor,
        code: Int,
    ): Response =
        OkHttpClient
            .Builder()
            .addInterceptor(interceptor)
            .addInterceptor { chain ->
                Response
                    .Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("fixture")
                    .body("{}".toResponseBody())
                    .build()
            }.build()
            .newCall(Request.Builder().url("https://fixture.invalid/stories").build())
            .execute()
}
