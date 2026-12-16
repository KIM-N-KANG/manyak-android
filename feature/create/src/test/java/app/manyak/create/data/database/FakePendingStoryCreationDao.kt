package app.manyak.create.data.database

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** 기본 키가 draftId 하나인 실제 테이블처럼 같은 ID 의 행을 덮는다. */
internal class FakePendingStoryCreationDao : PendingStoryCreationDao {
    val rows = mutableListOf<PendingStoryCreationEntity>()
    private val version = MutableStateFlow(0)
    var failUpsert: Boolean = false

    override fun observeAll(ownerId: String): Flow<List<PendingStoryCreationEntity>> =
        version.map { rows.filter { it.ownerId == ownerId } }

    override suspend fun find(
        draftId: String,
        ownerId: String,
    ): PendingStoryCreationEntity? = rows.firstOrNull { it.draftId == draftId && it.ownerId == ownerId }

    override suspend fun findById(draftId: String): PendingStoryCreationEntity? =
        rows.firstOrNull { it.draftId == draftId }

    override suspend fun upsert(entity: PendingStoryCreationEntity) {
        check(!failUpsert)
        rows.removeAll { it.draftId == entity.draftId }
        rows += entity
        version.value++
    }

    override suspend fun clear(
        draftId: String,
        ownerId: String,
    ) {
        rows.removeAll { it.draftId == draftId && it.ownerId == ownerId }
        version.value++
    }

    override suspend fun claimUnowned(ownerId: String) {
        val claimed = rows.map { if (it.ownerId.isEmpty()) it.copy(ownerId = ownerId) else it }
        rows.clear()
        rows += claimed
        version.value++
    }
}
