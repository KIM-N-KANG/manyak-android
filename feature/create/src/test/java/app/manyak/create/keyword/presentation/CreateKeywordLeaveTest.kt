package app.manyak.create.keyword.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.common.domain.error.DomainResult
import app.manyak.create.entity.StoryTag
import app.manyak.create.entity.StoryTagCategory
import app.manyak.create.presentation.state.StorylineGenerationStore
import app.manyak.create.testing.FakeCreateTutorialProgress
import app.manyak.create.testing.FakePendingStoryCreationStore
import app.manyak.create.testing.FakeSimpleDraftStore
import app.manyak.create.testing.FakeStoryCompletionSubmitter
import app.manyak.create.testing.FakeStoryCreationRepository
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
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CreateKeywordLeaveTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    @Test
    fun `저장을 기다리는 이탈 중에 다시 뒤로 가도 이탈은 한 번만 일어난다`() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<Unit>()
            val repository =
                FakeStoryCreationRepository(
                    tagsResult =
                        DomainResult.Success(listOf(StoryTag(id = 1, name = "로맨스", category = StoryTagCategory.GENRE))),
                )
            val viewModel =
                CreateKeywordViewModel(
                    draftId = TEST_DRAFT_ID,
                    storyCreationRepository = repository,
                    storylineGenerationStore =
                        StorylineGenerationStore(
                            repository,
                            FakePendingStoryCreationStore(),
                            FakeStoryCompletionSubmitter(),
                            this,
                            FakeSimpleDraftStore().apply { this.gate = gate },
                        ),
                    analytics = NoOpAnalytics,
                    tutorialProgress = FakeCreateTutorialProgress(),
                )
            val effects = mutableListOf<CreateKeywordEffect>()
            backgroundScope.launch { viewModel.uiEffect.collect(effects::add) }
            advanceUntilIdle()
            viewModel.onIntent(CreateKeywordIntent.ToggleProvidedTag(KeywordTarget.Genre, tagId = 1L))
            advanceUntilIdle()

            viewModel.onIntent(CreateKeywordIntent.SaveDraft)
            runCurrent()
            viewModel.onIntent(CreateKeywordIntent.ConfirmLeaveFunnel)
            runCurrent()
            viewModel.onIntent(CreateKeywordIntent.LeaveFunnel)
            viewModel.onIntent(CreateKeywordIntent.ConfirmLeaveFunnel)
            runCurrent()
            gate.complete(Unit)
            advanceUntilIdle()
            // 배경 수집은 advanceUntilIdle 이 돌리지 않는다.
            runCurrent()

            assertNull(viewModel.uiState.value.exitWarning)
            assertEquals(listOf(CreateKeywordEffect.ExitFunnel), effects)
        }
}
