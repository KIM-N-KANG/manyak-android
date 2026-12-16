package app.manyak.network.data.interceptor

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** 인터셉터 사슬 끝에서 서버 대신 돌려줄 고정 응답. */
internal fun fixtureResponse(
    request: Request,
    code: Int = 200,
    body: String = "fixture",
): Response =
    Response
        .Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("fixture")
        .body(body.toResponseBody())
        .build()
