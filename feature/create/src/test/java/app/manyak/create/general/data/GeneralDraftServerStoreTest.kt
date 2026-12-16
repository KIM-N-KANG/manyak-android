package app.manyak.create.general.data

import android.content.ContextWrapper
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.create.data.api.PutStoryDraftDto
import app.manyak.create.data.api.StoryDraftApi
import app.manyak.create.data.api.StoryDraftCardDto
import app.manyak.create.data.api.StoryDraftDetailDto
import app.manyak.create.data.api.StoryDraftSavedDto
import app.manyak.create.data.draft.StoryDraftRemote
import app.manyak.create.entity.StoryTag
import app.manyak.create.entity.StoryTagCategory
import app.manyak.create.general.data.database.GeneralDraftDao
import app.manyak.create.general.data.database.GeneralDraftEntity
import app.manyak.create.general.entity.GeneralDraftOpen
import app.manyak.create.testing.FakeStoryCreationRepository
import app.manyak.create.testing.FakeUserProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Response

class GeneralDraftServerStoreTest {
    @Test
    fun `서버에 없는 초안은 없음으로 열고 다른 오류는 실패로 둔다`() =
        runTest {
            assertEquals(DomainResult.Success(GeneralDraftOpen.NotFound), store(detailStatus = 404).open("draft"))

            val failed = store(detailStatus = 500).open("draft") as DomainResult.Failure
            assertEquals(500, (failed.error as DomainError.Server).status)
        }

    private fun store(detailStatus: Int) =
        GeneralDraftServerStore(
            StoryDraftRemote(DetailApi(detailStatus), Json),
            EmptyDraftDao(),
            FakeUserProfileRepository(),
            FakeStoryCreationRepository(DomainResult.Success(listOf(StoryTag(1, "판타지", StoryTagCategory.GENRE)))),
            Json,
            Dispatchers.Unconfined,
            // 여는 동안에는 기기 파일을 건드리지 않는다.
            GeneralImageFiles(ContextWrapper(null), Dispatchers.Unconfined),
        )
}

private class DetailApi(
    private val status: Int,
) : StoryDraftApi {
    override suspend fun list(): Response<List<StoryDraftCardDto>> = error("unused")

    override suspend fun detail(draftId: String): Response<StoryDraftDetailDto> =
        Response.error(status, "".toResponseBody())

    override suspend fun put(
        draftId: String,
        request: PutStoryDraftDto,
    ): Response<StoryDraftSavedDto> = error("unused")

    override suspend fun delete(draftId: String): Response<Unit> = error("unused")
}

/** 기기에 남은 저장본이 없는 계정. */
private class EmptyDraftDao : GeneralDraftDao {
    override fun observe(ownerId: String): Flow<List<GeneralDraftEntity>> = flowOf(emptyList())

    override suspend fun find(
        ownerId: String,
        draftId: String,
    ): GeneralDraftEntity? = null

    override suspend fun upsert(entity: GeneralDraftEntity) = error("unused")

    override suspend fun deleteEditable(
        ownerId: String,
        draftId: String,
    ): Int = error("unused")
}
