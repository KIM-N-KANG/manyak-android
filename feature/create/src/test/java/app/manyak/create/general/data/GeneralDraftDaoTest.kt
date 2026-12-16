package app.manyak.create.general.data

import app.manyak.create.general.data.database.GeneralDraftEntity
import app.manyak.create.general.data.database.GeneralDraftSnapshot
import app.manyak.create.general.data.database.toForm
import app.manyak.create.general.entity.GeneralStoryForm
import app.manyak.create.general.entity.GeneralStoryImage
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeneralDraftDaoTest {
    @Test
    fun `초안은 폼 식별자와 영속 이미지 경로를 손실 없이 복원한다`() {
        val json = Json { ignoreUnknownKeys = true }
        val form = GeneralStoryForm(title = "제목", cover = GeneralStoryImage("key", "file:///image.png", "/image.png"))
        val entity = GeneralDraftEntity("a", "draft", json.encodeToString(GeneralDraftSnapshot(form = form)), 12)
        assertEquals(form, entity.toForm(json))
        assertNull(entity.copy(snapshot = "invalid").toForm(json))
        assertNull(entity.copy(acceptedSubmissionId = "accepted").toForm(json))
    }
}
