package app.manyak.session

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject
import javax.inject.Singleton

/** 앱이 백그라운드에서 다시 앞으로 올 때마다 신호를 낸다. */
interface ForegroundReturns {
    fun returns(): Flow<Unit>
}

@Singleton
class ProcessForegroundReturns
    @Inject
    constructor() : ForegroundReturns {
        /**
         * 관찰을 붙이면 지금 상태까지의 이벤트가 바로 한 번 온다. 이미 앞에 있었다면 그 첫 시작은 복귀가 아니라
         * 버리고, 백그라운드에서 시작한 프로세스라면 다음 시작이 첫 복귀이므로 그대로 낸다.
         */
        override fun returns(): Flow<Unit> =
            callbackFlow {
                val lifecycle = ProcessLifecycleOwner.get().lifecycle
                var skipCatchUp = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                val observer =
                    LifecycleEventObserver { _, event ->
                        if (event != Lifecycle.Event.ON_START) return@LifecycleEventObserver
                        if (skipCatchUp) {
                            skipCatchUp = false
                        } else {
                            trySend(Unit)
                        }
                    }
                lifecycle.addObserver(observer)
                awaitClose { lifecycle.removeObserver(observer) }
            }.flowOn(Dispatchers.Main.immediate)
    }
