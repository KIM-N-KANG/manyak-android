package app.manyak.create.general.presentation

import app.manyak.common.domain.error.DomainResult
import app.manyak.create.general.entity.GeneralStoryEditor
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun pollGeneralReview(
    startedAt: Long,
    now: () -> Long,
    fetch: suspend () -> DomainResult<GeneralStoryEditor>,
    onResult: suspend (GeneralStoryEditor) -> Unit,
    onTimeout: suspend () -> Unit,
) {
    val remaining = (REVIEW_TIMEOUT_MS - (now() - startedAt)).coerceAtLeast(0)
    var fetched = false
    // 화면을 떠난 사이 상한이 지났어도 그동안 끝난 결과를 시간 초과로 안내하지 않도록 한 번은 조회한다.
    val terminal =
        withTimeoutOrNull(remaining) {
            var editor: GeneralStoryEditor? = null
            while (editor == null) {
                delay(REVIEW_INTERVAL_MS)
                fetched = true
                editor = fetch().terminalEditor()
            }
            editor
        } ?: if (fetched) null else fetch().terminalEditor()
    if (terminal == null) onTimeout() else onResult(terminal)
}

private fun DomainResult<GeneralStoryEditor>.terminalEditor(): GeneralStoryEditor? =
    (this as? DomainResult.Success)?.value?.takeIf { it.submission?.status in terminalStatuses }

private val terminalStatuses = setOf("APPROVED", "REJECTED", "FAILED")

internal const val REVIEW_TIMEOUT_MS = 60_000L
private const val REVIEW_INTERVAL_MS = 1_000L
