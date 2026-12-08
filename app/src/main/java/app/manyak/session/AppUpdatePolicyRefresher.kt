package app.manyak.session

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import app.manyak.common.data.di.ApplicationScope
import app.manyak.update.domain.AppUpdateRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 앱 버전 정책을 앱이 앞에 올 때마다 다시 읽는다. 백그라운드에 있는 동안 서버가 최소 버전을 올리면 돌아온 순간
 * 막아야 한다.
 *
 * `Application.onCreate`에서 관찰을 바로 붙이므로 앱 시작도 첫 ON_START 한 번으로 받는다. 시작 조회를 따로 두면
 * 콜드 스타트마다 같은 조회가 두 번 나가고, 푸시처럼 화면 없이 뜬 프로세스는 볼 사람이 없는데도 조회한다.
 */
@Singleton
class AppUpdatePolicyRefresher
    @Inject
    constructor(
        private val repository: AppUpdateRepository,
        @param:ApplicationScope private val applicationScope: CoroutineScope,
    ) {
        fun start() {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_START) applicationScope.launch { repository.refresh() }
                },
            )
        }
    }
