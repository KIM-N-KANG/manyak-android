package app.manyak.chat.data.repository

import app.manyak.chat.data.api.ChatApi
import app.manyak.chat.data.api.ChatUserApi
import app.manyak.chat.data.sse.ChatSseSource
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.network.data.di.DataLayerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.sse.EventSource
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Response
import java.lang.reflect.Proxy

class ChatRepositoryDeleteTest {
    @Test
    fun `이미 지워진 채팅은 삭제 성공으로 본다`() =
        runTest {
            assertEquals(DomainResult.Success(Unit), repository(Response.success<Unit>(204, null)).deleteChat("c"))
            assertEquals(
                DomainResult.Success(Unit),
                repository(Response.error(404, "".toResponseBody())).deleteChat("c"),
            )
        }

    @Test
    fun `그 밖의 서버 오류는 그대로 실패다`() =
        runTest {
            for (code in listOf(400, 409, 500)) {
                val result = repository(Response.error(code, "".toResponseBody())).deleteChat("c")
                assertEquals(code, ((result as DomainResult.Failure).error as DomainError.Server).status)
            }
        }

    private fun repository(response: Response<Unit>): ChatRepositoryImpl {
        val api =
            object : ChatApi by unused() {
                override suspend fun deleteChat(chatId: String): Response<Unit> = response
            }
        val config = DataLayerConfig("https://example.com/api/v1/", true, "1.0", "https://example.com")
        val sse =
            ChatSseSource(
                eventSourceFactory = EventSource.Factory { _, _ -> error("unused") },
                config = config,
                json = Json,
                ioDispatcher = Dispatchers.Unconfined,
            )
        return ChatRepositoryImpl(api, unused<ChatUserApi>(), sse, config)
    }

    private inline fun <reified T : Any> unused(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            error("${method.name} 은 이 테스트에서 부르지 않는다")
        } as T
}
