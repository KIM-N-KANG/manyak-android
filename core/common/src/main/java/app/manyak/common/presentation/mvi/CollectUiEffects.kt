package app.manyak.common.presentation.mvi

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.Flow

/**
 * [MviViewModel.uiEffect] 를 화면이 보이는 동안(STARTED)만 받는다. 멈춘 사이 도착한 효과는 채널에 남았다가
 * 다시 보일 때 순서대로 온다.
 *
 * [onEffect] 는 재구성마다 최신 값으로 바뀌어 예전 콜백이나 문구를 붙잡지 않는다. 일반 함수로 받는 것은 수집을
 * 멈추게 하는 처리(스낵바, 시트 닫힘 대기)를 여기 두지 않기 위해서다. 그런 처리는 뒤 효과를 늦춘다.
 */
@Composable
fun <F> CollectUiEffects(
    effects: Flow<F>,
    onEffect: (F) -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnEffect by rememberUpdatedState(onEffect)
    LaunchedEffect(effects, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            effects.collect { effect -> currentOnEffect(effect) }
        }
    }
}
