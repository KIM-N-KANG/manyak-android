package app.manyak.update.presentation

import androidx.lifecycle.viewModelScope
import app.manyak.common.presentation.mvi.MviViewModel
import app.manyak.update.domain.AppUpdateRepository
import app.manyak.update.entity.AppUpdateRequirement
import app.manyak.update.entity.AppUpdateState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AppUpdateUiState(
    val update: AppUpdateState = AppUpdateState(),
    /** 링크 없이 필수 화면의 업데이트를 눌러 정책을 다시 읽는 중. */
    val findingStoreLink: Boolean = false,
) {
    val requirement: AppUpdateRequirement get() = update.requirement
}

sealed interface AppUpdateIntent {
    data object Update : AppUpdateIntent

    /** 권장 안내의 나중에, 바깥 탭, 뒤로가기. */
    data object Dismiss : AppUpdateIntent
}

sealed interface AppUpdateEvent {
    data class Changed(
        val state: AppUpdateState,
    ) : AppUpdateEvent

    data class FindingStoreLink(
        val finding: Boolean,
    ) : AppUpdateEvent
}

sealed interface AppUpdateEffect {
    data class OpenStore(
        val storeUrl: String,
    ) : AppUpdateEffect

    /** 정책을 다시 읽어도 열 링크가 없다. */
    data object StoreLinkUnavailable : AppUpdateEffect
}

/**
 * 앱 전체를 덮는 업데이트 화면과 안내.
 *
 * 첫 상태를 저장소의 현재 값으로 시작한다. 업데이트 화면에서 뒤로가기로 나갔다가 다시 열면 Activity 만 새로 뜨는데,
 * 기본값으로 시작하면 아래 화면이 한 프레임 그려지며 요청을 보낸다.
 */
@HiltViewModel
class AppUpdateViewModel
    @Inject
    constructor(
        private val repository: AppUpdateRepository,
    ) : MviViewModel<AppUpdateIntent, AppUpdateUiState, AppUpdateEvent, AppUpdateEffect>(
            AppUpdateUiState(repository.state.value),
        ) {
        private var storeLinkJob: Job? = null

        init {
            viewModelScope.launch {
                repository.state.collect { dispatchEvent(AppUpdateEvent.Changed(it)) }
            }
        }

        override suspend fun handleIntent(intent: AppUpdateIntent) {
            when (intent) {
                // 화면 상태는 판정 변경이 reduce 를 거친 뒤에야 바뀐다.
                // 연타한 두 번째 탭이 이미 닫은 안내로 스토어를 한 번 더 열지 않게 저장소 값을 읽는다.
                AppUpdateIntent.Update -> update(repository.state.value)
                AppUpdateIntent.Dismiss -> repository.dismissRecommendation()
            }
        }

        override fun reduce(
            state: AppUpdateUiState,
            event: AppUpdateEvent,
        ): AppUpdateUiState =
            when (event) {
                is AppUpdateEvent.Changed -> state.copy(update = event.state)
                is AppUpdateEvent.FindingStoreLink -> state.copy(findingStoreLink = event.finding)
            }

        private suspend fun update(state: AppUpdateState) {
            when (state.requirement) {
                // 권장 안내는 링크가 있을 때만 뜬다. 스토어로 보낸 것도 닫은 것으로 기록한다.
                AppUpdateRequirement.RECOMMENDED -> {
                    state.storeUrl?.let { dispatchEffect(AppUpdateEffect.OpenStore(it)) }
                    repository.dismissRecommendation()
                }

                AppUpdateRequirement.REQUIRED ->
                    state.storeUrl?.let { dispatchEffect(AppUpdateEffect.OpenStore(it)) } ?: findStoreLink()

                AppUpdateRequirement.NONE -> Unit
            }
        }

        /** 426으로 정책보다 먼저 막혀 링크가 없다. 다시 읽는 동안 버튼에 진행을 보이고 연타는 하나로 모은다. */
        private fun findStoreLink() {
            if (storeLinkJob?.isActive == true) return
            storeLinkJob =
                viewModelScope.launch {
                    dispatchEvent(AppUpdateEvent.FindingStoreLink(true))
                    val storeUrl = repository.storeUrlForUpdate()
                    dispatchEvent(AppUpdateEvent.FindingStoreLink(false))
                    // 다시 읽은 정책이 막지 않으면 화면이 걷히므로 스토어로 보내지 않는다.
                    if (repository.state.value.requirement != AppUpdateRequirement.REQUIRED) return@launch
                    dispatchEffect(storeUrl?.let(AppUpdateEffect::OpenStore) ?: AppUpdateEffect.StoreLinkUnavailable)
                }
        }
    }
