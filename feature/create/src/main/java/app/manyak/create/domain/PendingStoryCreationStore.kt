package app.manyak.create.domain

import app.manyak.create.entity.PendingStoryCreation
import app.manyak.create.entity.StoredCreationDraft
import kotlinx.coroutines.flow.Flow

/**
 * 편집 초안 저장소. 초안은 퍼널 세션의 draftId 로 구분되어 여러 개가 공존한다. 회원별로 격리되어
 * 로그인한 회원의 행만 보이고, 로그아웃해도 지우지 않는다.
 */
interface PendingStoryCreationStore {
    /** 소유자를 모르는 이전 버전 행을 지금 회원의 것으로 넘긴다. */
    suspend fun claimUnowned()

    /** 제작 탭 카드가 관찰한다. 처음 저장 시각 최신순이고, 해석할 수 없는 레코드는 빠진다. */
    val drafts: Flow<List<StoredCreationDraft>>

    suspend fun read(draftId: String): PendingStoryCreation?

    /** 지금 로그인한 회원의 ID. 모르면 null 이다. */
    fun currentOwnerId(): String?

    /**
     * [ownerId] 회원의 초안으로 쓴다. 레코드가 영속 저장소에 반영됐을 때만 true. 처음 쓰는 초안이면
     * [createdAt](서버 초안의 처음 저장 시각), 없으면 지금이 처음 저장 시각이 된다.
     *
     * 응답을 기다렸다가 쓰는 호출부는 요청을 시작할 때 [currentOwnerId]를 잡아 넘긴다. [ownerId]가 null 이거나 지금
     * 로그인한 회원이 아니면 쓰지 않는다. 기다리는 사이 회원이 바뀌었으면 결과는 지금 회원의 기록이 아니다.
     */
    suspend fun write(
        draftId: String,
        record: PendingStoryCreation,
        ownerId: String?,
        createdAt: Long? = null,
    ): Boolean

    /**
     * 같은 ID 의 기록을 새 ID 의 기기 안 초안으로 옮기고 서버 초안 연결을 버린다. 옮길 기록이 없거나 옮겼으면 true.
     * 처음 저장 시각과 내용은 그대로다.
     */
    suspend fun detach(draftId: String): Boolean

    /** 초안이 비워졌을 때만 true. 다른 초안은 건드리지 않는다. */
    suspend fun clear(draftId: String): Boolean
}
