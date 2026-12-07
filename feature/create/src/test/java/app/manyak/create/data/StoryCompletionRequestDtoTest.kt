package app.manyak.create.data

import app.manyak.common.entity.story.StoryVisibility
import app.manyak.create.data.api.dto.toRequestDto
import app.manyak.create.entity.StoryCompletionCommand
import app.manyak.network.data.di.HttpModule
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class StoryCompletionRequestDtoTest {
    private val json = HttpModule.provideJson()

    @Test
    fun `비공개를 고른 완성 요청은 본문에 PRIVATE를 싣는다`() {
        assertEquals("PRIVATE", wireVisibility(StoryVisibility.PRIVATE))
    }

    @Test
    fun `공개를 고른 완성 요청은 본문에 PUBLIC을 싣는다`() {
        assertEquals("PUBLIC", wireVisibility(StoryVisibility.PUBLIC))
    }

    private fun wireVisibility(visibility: StoryVisibility): String? {
        val command =
            StoryCompletionCommand(
                requestId = "request-1",
                simpleCreationId = 1,
                storylineId = 2,
                additionalInfos = emptyList(),
                visibility = visibility,
            )
        val body = json.parseToJsonElement(json.encodeToString(command.toRequestDto())).jsonObject
        return body["visibility"]?.jsonPrimitive?.content
    }
}
