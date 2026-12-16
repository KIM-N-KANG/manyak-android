package app.manyak.create.testing

import app.manyak.common.domain.error.DomainResult
import app.manyak.create.domain.PendingStoryCreationStore
import app.manyak.create.domain.StoryCreationRepository
import app.manyak.create.entity.ArtStyle
import app.manyak.create.entity.CompletedStory
import app.manyak.create.entity.CreationRequestSnapshot
import app.manyak.create.entity.GenreCatalog
import app.manyak.create.entity.PendingStoryCreation
import app.manyak.create.entity.StoredCreationDraft
import app.manyak.create.entity.StoryCharacterInput
import app.manyak.create.entity.StoryCompletionCommand
import app.manyak.create.entity.StoryTag
import app.manyak.create.entity.StoryTagCategory
import app.manyak.create.entity.Storyline
import app.manyak.create.entity.StorylineGeneration
import app.manyak.create.entity.StorylineGenerationCommand
import app.manyak.create.entity.StorylineRating
import app.manyak.create.entity.StorylineRecommendedInfo
import app.manyak.create.presentation.state.StorylineGenerationInput
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.yield

internal fun sampleStorylineGeneration(simpleCreationId: Long = 10): StorylineGeneration =
    StorylineGeneration(
        simpleCreationId = simpleCreationId,
        storylines =
            listOf(
                Storyline(
                    id = 1,
                    storyline = "첫 번째 스토리라인",
                    recommendedInfos = listOf(StorylineRecommendedInfo(id = 1, text = "폐허를 자세히 그려줘")),
                ),
                Storyline(id = 2, storyline = "두 번째 스토리라인", recommendedInfos = emptyList()),
                Storyline(id = 3, storyline = "세 번째 스토리라인", recommendedInfos = emptyList()),
            ),
    )

internal fun sampleArtStyles(): List<ArtStyle> =
    listOf(
        ArtStyle(code = "NONE", name = "없음", previewImageUrl = null),
        ArtStyle(code = "ANIME", name = "애니메이션", previewImageUrl = "https://cdn.manyak.app/art-styles/ANIME.webp"),
    )

internal fun sampleGenerationInput(): StorylineGenerationInput =
    StorylineGenerationInput(
        genreTagIds = listOf(1),
        customGenreTags = emptyList(),
        protagonist =
            StoryCharacterInput(name = null, gender = null, featureTagIds = listOf(2), customTags = emptyList()),
        supportingCharacters = emptyList(),
    )

/** 태그 결과는 고정값, 생성 결과는 큐에서 꺼내고 비면 성공 샘플을 돌려준다. */
internal open class FakeStoryCreationRepository(
    var tagsResult: DomainResult<List<StoryTag>> = DomainResult.Success(emptyList()),
) : StoryCreationRepository {
    override suspend fun genres(query: String): DomainResult<GenreCatalog> {
        val tags =
            (tagsResult as? DomainResult.Success)
                ?.value
                .orEmpty()
                .filter { it.category == StoryTagCategory.GENRE }
        return DomainResult.Success(
            app.manyak.create.entity
                .GenreCatalog(tags, tags),
        )
    }

    val generationCommands = mutableListOf<StorylineGenerationCommand>()
    val queuedGenerationResults = ArrayDeque<DomainResult<StorylineGeneration>>()

    /** true 면 생성 요청이 응답 없이 매달린다 — 대기 중 이탈·취소 시나리오용. */
    var holdGeneration = false

    /** 설정하면 생성 응답이 이 신호까지 매달린다. 대기 중 회원이 바뀐 뒤 도착하는 응답 시나리오용. */
    var generationGate: CompletableDeferred<Unit>? = null

    /** 평가 요청 기록. rating 이 null 이면 취소(DELETE) 호출이다. */
    val ratingCalls = mutableListOf<Pair<Long, StorylineRating?>>()
    val queuedRatingResults = ArrayDeque<DomainResult<Unit>>()

    override suspend fun tags(): DomainResult<List<StoryTag>> = tagsResult

    /** 꺼낼 결과가 남아 있으면 순서대로 쓰고, 비면 샘플 목록을 돌려준다. */
    val queuedArtStylesResults = ArrayDeque<DomainResult<List<ArtStyle>>>()
    var artStylesCalls = 0

    /** 있으면 화풍 목록 응답을 그때까지 붙잡는다. */
    var artStylesGate: CompletableDeferred<Unit>? = null

    override suspend fun artStyles(): DomainResult<List<ArtStyle>> {
        artStylesCalls++
        artStylesGate?.await()
        return queuedArtStylesResults.removeFirstOrNull() ?: DomainResult.Success(sampleArtStyles())
    }

    override suspend fun generateStorylines(command: StorylineGenerationCommand): DomainResult<StorylineGeneration> {
        // 실제 네트워크 호출처럼 반드시 한 번 양보한다 — 관찰자가 Generating 전이를 볼 수 있어야 한다.
        yield()
        generationCommands += command
        if (holdGeneration) awaitCancellation()
        generationGate?.await()
        return queuedGenerationResults.removeFirstOrNull() ?: DomainResult.Success(sampleStorylineGeneration())
    }

    val completionCommands = mutableListOf<StoryCompletionCommand>()
    val queuedCompletionResults = ArrayDeque<DomainResult<CompletedStory>>()

    /** 설정하면 완성 응답이 이 신호까지 매달린다 — 로그아웃 장벽과 늦은 응답 시나리오용. */
    var completionGate: CompletableDeferred<Unit>? = null

    override suspend fun completeStory(command: StoryCompletionCommand): DomainResult<CompletedStory> {
        yield()
        completionCommands += command
        completionGate?.await()
        return queuedCompletionResults.removeFirstOrNull()
            ?: DomainResult.Success(CompletedStory(id = "story-1", title = "완성 스토리"))
    }

    override suspend fun rateStoryline(
        storylineId: Long,
        rating: StorylineRating,
    ): DomainResult<Unit> {
        yield()
        ratingCalls += storylineId to rating
        return queuedRatingResults.removeFirstOrNull() ?: DomainResult.Success(Unit)
    }

    override suspend fun clearStorylineRating(storylineId: Long): DomainResult<Unit> {
        yield()
        ratingCalls += storylineId to null
        return queuedRatingResults.removeFirstOrNull() ?: DomainResult.Success(Unit)
    }

    val creationRequestIds = mutableListOf<String>()
    val queuedCreationRequestResults = ArrayDeque<DomainResult<CreationRequestSnapshot>>()

    override suspend fun creationRequest(requestId: String): DomainResult<CreationRequestSnapshot> {
        yield()
        creationRequestIds += requestId
        return queuedCreationRequestResults.removeFirstOrNull()
            ?: DomainResult.Success(CreationRequestSnapshot.Pending)
    }
}

/** 퍼널 테스트가 맡기는 초안 ID. 단일 초안 시나리오의 [FakePendingStoryCreationStore.current] 가 이 행이다. */
internal const val TEST_DRAFT_ID = "draft-test"

/** [FakePendingStoryCreationStore] 의 로그인한 회원. 회원은 바뀌지 않는다. */
internal const val FAKE_OWNER_ID = "user-test"

/** 편집 초안의 인메모리 구현. 기록 이력으로 영속 시점을 검증한다. [initial] 은 [TEST_DRAFT_ID] 초안이다. */
internal class FakePendingStoryCreationStore(
    initial: PendingStoryCreation? = null,
    var writeSucceeds: Boolean = true,
    var clearSucceeds: Boolean = true,
) : PendingStoryCreationStore {
    private val state =
        MutableStateFlow(
            initial?.let { listOf(StoredCreationDraft(TEST_DRAFT_ID, createdAt = null, record = it)) }.orEmpty(),
        )

    override val drafts: Flow<List<StoredCreationDraft>> = state

    val current: PendingStoryCreation? get() = record(TEST_DRAFT_ID)
    val all: List<StoredCreationDraft> get() = state.value
    val writes = mutableListOf<PendingStoryCreation>()

    /** 있으면 기록 쓰기를 그때까지 붙잡는다. */
    var writeGate: CompletableDeferred<Unit>? = null

    fun record(draftId: String): PendingStoryCreation? = state.value.firstOrNull { it.draftId == draftId }?.record

    override suspend fun claimUnowned() = Unit

    override suspend fun read(draftId: String): PendingStoryCreation? = record(draftId)

    override fun currentOwnerId(): String = FAKE_OWNER_ID

    override suspend fun write(
        draftId: String,
        record: PendingStoryCreation,
        ownerId: String?,
        createdAt: Long?,
    ): Boolean {
        writeGate?.await()
        if (!writeSucceeds || ownerId != FAKE_OWNER_ID) return false
        writes += record
        val existing = state.value.firstOrNull { it.draftId == draftId }
        val firstSavedAt = if (existing == null) createdAt ?: writes.size.toLong() else existing.createdAt
        state.value =
            state.value.filterNot { it.draftId == draftId } + StoredCreationDraft(draftId, firstSavedAt, record)
        return true
    }

    override suspend fun detach(draftId: String): Boolean {
        val existing = state.value.firstOrNull { it.draftId == draftId } ?: return true
        val detached =
            when (val record = existing.record) {
                is PendingStoryCreation.GeneratingStorylines -> record.copy(serverDraft = null)
                is PendingStoryCreation.Draft -> record.copy(serverDraft = null)
                is PendingStoryCreation.KeywordDraft -> record
            }
        state.value =
            state.value.filterNot { it.draftId == draftId } +
            existing.copy(draftId = "detached-$draftId", record = detached)
        return true
    }

    override suspend fun clear(draftId: String): Boolean {
        if (!clearSucceeds) return false
        state.value = state.value.filterNot { it.draftId == draftId }
        return true
    }
}
