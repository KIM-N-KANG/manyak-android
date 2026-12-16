package app.manyak.studio.presentation

import app.manyak.common.domain.story.CreationProgressAccess
import app.manyak.common.entity.story.CompletionRequestStatus
import app.manyak.common.entity.story.CompletionRequestSummary
import app.manyak.common.entity.story.StorySummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 완료된 요청을 실제 스토리 카드로 바꾼다. 목록에 그 스토리가 실렸으면 요청 행을 지우고, 아직 없으면 목록을
 * 한 번 조용히 다시 읽는다. 그동안 요청 카드는 완료 상태로 남아 결과를 잃지 않는다.
 */
internal class CompletionRequestCleanup(
    private val scope: CoroutineScope,
    private val creationProgress: CreationProgressAccess,
    private val reloadStories: () -> Unit,
) {
    /** 완료를 확인하고 목록을 다시 읽은 요청. 목록에 늦게 실려도 한 번만 다시 읽는다. */
    private val reloadedFor = mutableSetOf<String>()

    /** 목록에 실려 지우는 중인 완료 요청. 흐름이 같은 요청을 다시 흘려도 삭제를 두 번 부르지 않는다. */
    private val dismissing = mutableSetOf<String>()

    fun reconcile(
        requests: List<CompletionRequestSummary>,
        stories: List<StorySummary>,
    ) {
        val storyIds = stories.mapTo(mutableSetOf()) { it.id }
        requests
            .filter { it.status == CompletionRequestStatus.COMPLETED && it.storyId != null }
            .forEach { request ->
                if (request.storyId in storyIds) {
                    if (dismissing.add(request.requestId)) {
                        scope.launch {
                            if (!creationProgress.deleteCompletionRequest(request.requestId)) {
                                dismissing.remove(request.requestId)
                            }
                        }
                    }
                } else if (reloadedFor.add(request.requestId)) {
                    reloadStories()
                }
            }
    }
}
