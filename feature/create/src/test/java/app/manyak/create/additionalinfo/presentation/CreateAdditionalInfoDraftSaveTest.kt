package app.manyak.create.additionalinfo.presentation

import app.manyak.analytics.domain.Analytics
import app.manyak.analytics.entity.AnalyticsEvent
import app.manyak.analytics.entity.CreateStep
import app.manyak.create.entity.PendingStoryCreation
import app.manyak.create.testing.TEST_DRAFT_ID
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CreateAdditionalInfoDraftSaveTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    @Test
    fun `임시 저장 이벤트는 실제로 쓴 저장에만 보낸다`() =
        runTest(dispatcher) {
            val tracked = mutableListOf<AnalyticsEvent>()
            val analytics =
                object : Analytics {
                    override fun track(event: AnalyticsEvent) {
                        tracked += event
                    }
                }
            val fixture = loadedViewModel(selectedStorylineIndex = 0, analytics = analytics)
            advanceUntilIdle()

            fixture.pendingStore.writeSucceeds = false
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.SaveDraft)
            advanceUntilIdle()
            assertTrue(tracked.none { it is AnalyticsEvent.DraftSaved })

            fixture.pendingStore.writeSucceeds = true
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.SaveDraft)
            advanceUntilIdle()
            repeat(2) {
                fixture.viewModel.onIntent(CreateAdditionalInfoIntent.SaveDraftInBackground)
                advanceUntilIdle()
            }

            assertEquals(
                listOf(AnalyticsEvent.DraftSaved(CreateStep.ADDITIONAL_INFO)),
                tracked.filterIsInstance<AnalyticsEvent.DraftSaved>(),
            )
        }

    @Test
    fun `임시 저장 중에 이탈을 확정해도 저장은 끝까지 쓴다`() =
        runTest(dispatcher) {
            val fixture = loadedViewModel(selectedStorylineIndex = 0)
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.ChangeInput(inputId = 0, value = "배경은 서울"))
            advanceUntilIdle()

            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.SaveDraft)
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.ConfirmLeaveFunnel)
            advanceUntilIdle()

            val record = fixture.pendingStore.read(TEST_DRAFT_ID) as PendingStoryCreation.Draft
            assertEquals(listOf("배경은 서울"), record.progress.additionalInfoInputs)
        }

    @Test
    fun `저장을 기다리는 이탈 중에 다시 뒤로 가도 이탈은 한 번만 일어난다`() =
        runTest(dispatcher) {
            val tracked = mutableListOf<AnalyticsEvent>()
            val analytics =
                object : Analytics {
                    override fun track(event: AnalyticsEvent) {
                        tracked += event
                    }
                }
            val fixture = loadedViewModel(selectedStorylineIndex = 0, analytics = analytics)
            val effects = mutableListOf<CreateAdditionalInfoEffect>()
            backgroundScope.launch { fixture.viewModel.uiEffect.collect(effects::add) }
            advanceUntilIdle()
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.ChangeInput(inputId = 0, value = "배경은 서울"))
            advanceUntilIdle()

            val gate = CompletableDeferred<Unit>()
            fixture.pendingStore.writeGate = gate
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.SaveDraft)
            runCurrent()
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.ConfirmLeaveFunnel)
            runCurrent()
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.LeaveFunnel)
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.ConfirmLeaveFunnel)
            runCurrent()
            gate.complete(Unit)
            advanceUntilIdle()
            // 배경 수집은 advanceUntilIdle 이 돌리지 않는다.
            runCurrent()

            assertEquals(
                listOf(AnalyticsEvent.CreateExitButtonClicked(CreateStep.ADDITIONAL_INFO)),
                tracked.filterIsInstance<AnalyticsEvent.CreateExitButtonClicked>(),
            )
            assertEquals(listOf(CreateAdditionalInfoEffect.ExitFunnel), effects)
        }
}
