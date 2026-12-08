package app.manyak.update.presentation

import app.manyak.testing.MainDispatcherRule
import app.manyak.update.domain.AppUpdateRepository
import app.manyak.update.entity.AppUpdateRequirement
import app.manyak.update.entity.AppUpdateState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdateViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `저장소의 현재 판정으로 시작해 아래 화면이 한 프레임도 그려지지 않는다`() {
        val repository = FakeRepository(AppUpdateState(AppUpdateRequirement.REQUIRED, STORE_URL))

        val viewModel = AppUpdateViewModel(repository)

        assertEquals(AppUpdateRequirement.REQUIRED, viewModel.uiState.value.requirement)
    }

    @Test
    fun `판정이 바뀌면 따라간다`() =
        runTest {
            val repository = FakeRepository()
            val viewModel = AppUpdateViewModel(repository)

            repository.mutableState.value = AppUpdateState(AppUpdateRequirement.RECOMMENDED, STORE_URL)
            advanceUntilIdle()

            assertEquals(AppUpdateRequirement.RECOMMENDED, viewModel.uiState.value.requirement)
        }

    @Test
    fun `필수 화면의 업데이트는 정책의 스토어 링크를 연다`() =
        runTest {
            val viewModel = AppUpdateViewModel(FakeRepository(AppUpdateState(AppUpdateRequirement.REQUIRED, STORE_URL)))

            viewModel.onIntent(AppUpdateIntent.Update)
            advanceUntilIdle()

            assertEquals(AppUpdateEffect.OpenStore(STORE_URL), viewModel.uiEffect.first())
        }

    @Test
    fun `권장 안내의 업데이트는 스토어를 열고 닫은 것으로 기록한다`() =
        runTest {
            val repository = FakeRepository(AppUpdateState(AppUpdateRequirement.RECOMMENDED, STORE_URL))
            val viewModel = AppUpdateViewModel(repository)

            viewModel.onIntent(AppUpdateIntent.Update)
            advanceUntilIdle()

            assertEquals(AppUpdateEffect.OpenStore(STORE_URL), viewModel.uiEffect.first())
            assertEquals(1, repository.dismissals)
            assertEquals(AppUpdateRequirement.NONE, viewModel.uiState.value.requirement)
        }

    @Test
    fun `나중에는 안내를 닫는다`() =
        runTest {
            val repository = FakeRepository(AppUpdateState(AppUpdateRequirement.RECOMMENDED, STORE_URL))
            val viewModel = AppUpdateViewModel(repository)

            viewModel.onIntent(AppUpdateIntent.Dismiss)
            advanceUntilIdle()

            assertEquals(1, repository.dismissals)
            assertEquals(AppUpdateRequirement.NONE, viewModel.uiState.value.requirement)
        }

    @Test
    fun `링크 없이 막혔으면 다시 읽는 동안 진행을 보이고 연타는 한 번만 읽은 뒤 받은 링크를 연다`() =
        runTest {
            val repository = FakeRepository(AppUpdateState(AppUpdateRequirement.REQUIRED, null))
            val viewModel = AppUpdateViewModel(repository)

            viewModel.onIntent(AppUpdateIntent.Update)
            viewModel.onIntent(AppUpdateIntent.Update)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.findingStoreLink)

            repository.storeLink.complete(STORE_URL)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.findingStoreLink)
            assertEquals(1, repository.storeLinkReads)
            assertEquals(AppUpdateEffect.OpenStore(STORE_URL), viewModel.uiEffect.first())
        }

    @Test
    fun `다시 읽어도 링크가 없으면 스토어를 열 수 없다고 알린다`() =
        runTest {
            val repository = FakeRepository(AppUpdateState(AppUpdateRequirement.REQUIRED, null))
            repository.storeLink.complete(null)
            val viewModel = AppUpdateViewModel(repository)

            viewModel.onIntent(AppUpdateIntent.Update)
            advanceUntilIdle()

            assertEquals(AppUpdateEffect.StoreLinkUnavailable, viewModel.uiEffect.first())
        }

    @Test
    fun `권장 안내의 업데이트를 연타해도 스토어는 한 번만 연다`() =
        runTest {
            val repository = FakeRepository(AppUpdateState(AppUpdateRequirement.RECOMMENDED, STORE_URL))
            val viewModel = AppUpdateViewModel(repository)
            val effects = collectEffects(viewModel)

            viewModel.onIntent(AppUpdateIntent.Update)
            viewModel.onIntent(AppUpdateIntent.Update)
            advanceUntilIdle()

            assertEquals(listOf(AppUpdateEffect.OpenStore(STORE_URL)), effects)
            assertEquals(1, repository.dismissals)
        }

    @Test
    fun `다시 읽은 정책이 더는 막지 않으면 스토어를 열지도 알리지도 않는다`() =
        runTest {
            val repository = FakeRepository(AppUpdateState(AppUpdateRequirement.REQUIRED, null))
            val viewModel = AppUpdateViewModel(repository)
            val effects = collectEffects(viewModel)

            viewModel.onIntent(AppUpdateIntent.Update)
            advanceUntilIdle()
            repository.mutableState.value = AppUpdateState(AppUpdateRequirement.NONE, STORE_URL)
            repository.storeLink.complete(STORE_URL)
            advanceUntilIdle()

            assertEquals(emptyList<AppUpdateEffect>(), effects)
            assertFalse(viewModel.uiState.value.findingStoreLink)
        }

    private fun TestScope.collectEffects(viewModel: AppUpdateViewModel): List<AppUpdateEffect> {
        val effects = mutableListOf<AppUpdateEffect>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiEffect.toList(effects) }
        return effects
    }

    private class FakeRepository(
        initial: AppUpdateState = AppUpdateState(),
    ) : AppUpdateRepository {
        val mutableState = MutableStateFlow(initial)
        val storeLink = CompletableDeferred<String?>()
        var dismissals = 0
        var storeLinkReads = 0

        override val state: StateFlow<AppUpdateState> = mutableState

        override suspend fun refresh() = Unit

        override suspend fun storeUrlForUpdate(): String? {
            storeLinkReads++
            return storeLink.await()
        }

        override suspend fun dismissRecommendation() {
            dismissals++
            mutableState.value = mutableState.value.copy(requirement = AppUpdateRequirement.NONE)
        }
    }

    private companion object {
        const val STORE_URL = "https://play.google.com/store/apps/details?id=app.manyak"
    }
}
