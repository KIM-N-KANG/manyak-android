package app.manyak.chat.data.api

import app.manyak.chat.data.api.dto.ChatModelDto
import app.manyak.chat.data.api.dto.toDomain
import app.manyak.chat.entity.ChatModel
import app.manyak.network.data.di.HttpModule
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatModelDtoTest {
    private val json = HttpModule.provideJson()

    @Test
    fun `진행 중인 프로모션 가격을 모델에 담는다`() {
        val body =
            """
            {"code":"AURORA","name":"오로라","turnCost":50,"isDefault":false,
             "promotion":{"turnCost":30,"endsAt":"2026-12-31T15:00:00Z"}}
            """.trimIndent()

        val model = json.decodeFromString<ChatModelDto>(body).toDomain()

        assertEquals(ChatModel(code = "AURORA", name = "오로라", turnCost = 50, promotionTurnCost = 30), model)
    }

    @Test
    fun `프로모션이 없으면 정가만 담는다`() {
        val body = """{"code":"LITE","name":"라이트","turnCost":20,"isDefault":true,"promotion":null}"""

        val model = json.decodeFromString<ChatModelDto>(body).toDomain()

        assertEquals(ChatModel(code = "LITE", name = "라이트", turnCost = 20), model)
    }
}
