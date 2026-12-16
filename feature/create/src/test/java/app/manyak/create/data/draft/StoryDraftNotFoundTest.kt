package app.manyak.create.data.draft

import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.create.data.api.PutStoryDraftDto
import app.manyak.create.data.api.StoryDraftApi
import app.manyak.create.data.api.StoryDraftCardDto
import app.manyak.create.data.api.StoryDraftDetailDto
import app.manyak.create.data.api.StoryDraftSavedDto
import app.manyak.create.entity.SimpleDraftOpen
import app.manyak.create.entity.StoryDraftSave
import app.manyak.create.testing.FakeUserProfileRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class StoryDraftNotFoundTest {
    @Test
    fun `기준 버전 저장이 실패하고 초안이 없으면 새로 만든다`() =
        runTest {
            val api = DraftApi(detailStatus = 404)
            val result = StoryDraftRemote(api, Json).save("d", baseVersion = 3) { base -> request(base) }

            assertEquals(StoryDraftSave.Saved(1, null), result)
            assertEquals(listOf<Int?>(3, null), api.putBases)
        }

    @Test
    fun `초안이 없다는 응답이 아니면 다시 만들지 않는다`() =
        runTest {
            for (status in listOf(400, 409, 500)) {
                val api = DraftApi(detailStatus = status)
                val result = StoryDraftRemote(api, Json).save("d", baseVersion = 3) { base -> request(base) }

                assertEquals(StoryDraftSave.Failed, result)
                assertEquals(listOf<Int?>(3), api.putBases)
            }
        }

    @Test
    fun `간편 제작 초안이 서버에 없으면 없음으로 연다`() =
        runTest {
            val notFound = SimpleDraftServerStore(remote(404), FakeUserProfileRepository(), Json).open("d")
            assertTrue((notFound as DomainResult.Success).value is SimpleDraftOpen.NotFound)

            val failed = SimpleDraftServerStore(remote(500), FakeUserProfileRepository(), Json).open("d")
            assertEquals(500, ((failed as DomainResult.Failure).error as DomainError.Server).status)
        }

    private fun remote(detailStatus: Int) = StoryDraftRemote(DraftApi(detailStatus), Json)

    private fun request(baseVersion: Int?) =
        PutStoryDraftDto(
            mode = "SIMPLE",
            stage = "KEYWORD",
            schemaVersion = 1,
            payload = JsonObject(emptyMap()),
            baseVersion = baseVersion,
            title = null,
            oneLineIntro = null,
            thumbnailObjectKey = null,
            generationRequestId = null,
        )
}

/** 기준 버전이 있는 저장은 서버 오류로, 없는 저장은 성공으로 답한다. */
private class DraftApi(
    private val detailStatus: Int,
) : StoryDraftApi {
    val putBases = mutableListOf<Int?>()

    override suspend fun list(): Response<List<StoryDraftCardDto>> = error("unused")

    override suspend fun detail(draftId: String): Response<StoryDraftDetailDto> =
        Response.error(detailStatus, "".toResponseBody())

    override suspend fun put(
        draftId: String,
        request: PutStoryDraftDto,
    ): Response<StoryDraftSavedDto> {
        putBases += request.baseVersion
        return if (request.baseVersion == null) {
            Response.success(StoryDraftSavedDto(version = 1))
        } else {
            Response.error(500, "".toResponseBody())
        }
    }

    override suspend fun delete(draftId: String): Response<Unit> = error("unused")
}
