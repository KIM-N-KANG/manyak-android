package app.manyak.studio.presentation

import app.manyak.common.domain.error.DomainResult
import app.manyak.studio.domain.StudioRepository
import app.manyak.studio.entity.StorySubmission
import app.manyak.studio.entity.SubmissionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 검수 제출본의 서버 목록을 조회하고 지운다. 화면 카드는 조회가 실패하면 숨기지만, 검토 중 폴링과 사라진
 * 제출본 판정은 마지막으로 받은 목록을 기준으로 이어 가야 해서 그 목록을 여기서 따로 가진다.
 */
internal class SubmissionSync(
    private val scope: CoroutineScope,
    private val repository: StudioRepository,
    private val emit: suspend (StudioEvent.SubmissionChange) -> Unit,
    /** 승인되어 목록에서 빠진 제출본은 내 스토리로 옮겨 가므로 스토리 목록을 다시 읽는다. */
    private val reloadStories: () -> Unit,
) {
    // 조회와 삭제를 한 줄로 세워 삭제 전에 출발한 조회 응답이 지운 카드를 되살리지 않게 한다.
    private val mutex = Mutex()
    private val known = MutableStateFlow<List<StorySubmission>>(emptyList())
    private var refreshJob: Job? = null

    val hasPending: Flow<Boolean> = known.map { list -> list.any { it.status == SubmissionStatus.PENDING } }

    /** 진행 중인 조회를 버리고 새로 조회한다. */
    fun requestRefresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch { refresh() }
    }

    suspend fun refresh() {
        mutex.withLock {
            when (val result = repository.submissions()) {
                is DomainResult.Success -> {
                    val ids = result.value.mapTo(mutableSetOf()) { it.id }
                    if (known.value.any { it.id !in ids }) reloadStories()
                    emit(StudioEvent.SubmissionsLoaded(result.value))
                    // 검토 중 판정이 꺼지면 이 조회를 부른 폴링 주기가 취소되므로 화면 반영 뒤에 바꾼다.
                    known.value = result.value
                }

                is DomainResult.Failure -> emit(StudioEvent.SubmissionsLoadFailed)
            }
        }
    }

    /** 지웠으면 true. */
    suspend fun delete(submissionId: String): Boolean =
        mutex.withLock {
            val deleted = repository.deleteSubmission(submissionId) is DomainResult.Success
            if (deleted) {
                known.value = known.value.filterNot { it.id == submissionId }
                emit(StudioEvent.SubmissionDeleted(submissionId))
            }
            deleted
        }
}
