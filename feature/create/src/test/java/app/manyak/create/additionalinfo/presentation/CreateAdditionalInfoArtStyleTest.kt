package app.manyak.create.additionalinfo.presentation

import app.manyak.common.domain.error.DomainResult
import app.manyak.create.entity.ArtStyle
import app.manyak.create.entity.CreationProgress
import app.manyak.create.entity.PendingStoryCreation
import app.manyak.create.presentation.state.StorylineGenerationStore
import app.manyak.create.testing.FakePendingStoryCreationStore
import app.manyak.create.testing.FakeSimpleDraftStore
import app.manyak.create.testing.FakeStoryCompletionSubmitter
import app.manyak.create.testing.FakeStoryCreationRepository
import app.manyak.create.testing.TEST_DRAFT_ID
import app.manyak.create.testing.sampleStorylineGeneration
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 저장본의 화풍을 화풍 목록과 맞춰 보는 재개 진입. */
@OptIn(ExperimentalCoroutinesApi::class)
class CreateAdditionalInfoArtStyleTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    @Test
    fun `목록에 없는 화풍으로 재개하면 고르지 않은 것으로 보고 완성 전에 안내한다`() =
        runTest(dispatcher) {
            val fixture = resumedWithArtStyle("RETIRED")
            advanceUntilIdle()

            assertNull(fixture.viewModel.uiState.value.selectedArtStyle)
            assertNull(fixture.store.progress.artStyle)
            fixture.viewModel.onIntent(CreateAdditionalInfoIntent.CompleteStory(storylineIndex = 0))
            advanceUntilIdle()
            assertTrue(fixture.viewModel.uiState.value.showArtStyleRequired)
            assertTrue(fixture.submitter.submitted.isEmpty())
        }

    @Test
    fun `화풍 목록이 복원보다 늦게 와도 목록에 없는 화풍은 고르지 않은 것으로 본다`() =
        runTest(dispatcher) {
            val fixture = resumedWithArtStyle("RETIRED", artStylesFirst = false)
            advanceUntilIdle()

            assertNull(fixture.viewModel.uiState.value.selectedArtStyle)
            assertNull(fixture.store.progress.artStyle)
        }

    @Test
    fun `목록에 있는 화풍으로 재개하면 그대로 고른 상태다`() =
        runTest(dispatcher) {
            val fixture = resumedWithArtStyle("ANIME", artStylesFirst = false)
            advanceUntilIdle()

            assertEquals("ANIME", fixture.viewModel.uiState.value.selectedArtStyle)
        }

    @Test
    fun `화풍 목록이 비어 오면 저장된 화풍을 그대로 둔다`() =
        runTest(dispatcher) {
            val fixture = resumedWithArtStyle("ANIME", artStyleList = emptyList())
            advanceUntilIdle()

            assertEquals("ANIME", fixture.viewModel.uiState.value.selectedArtStyle)
            assertEquals("ANIME", fixture.store.progress.artStyle)
        }

    private class ResumedFixture(
        val viewModel: CreateAdditionalInfoViewModel,
        val store: StorylineGenerationStore,
        val submitter: FakeStoryCompletionSubmitter,
    )

    /**
     * [artStyle]을 고른 저장본으로 재개한다. [artStylesFirst]가 거짓이면 화풍 목록이 복원 뒤에 도착한다.
     * [artStyleList]가 있으면 화풍 조회가 그 목록으로 성공한다.
     */
    private fun TestScope.resumedWithArtStyle(
        artStyle: String,
        artStylesFirst: Boolean = true,
        artStyleList: List<ArtStyle>? = null,
    ): ResumedFixture {
        val repository = FakeStoryCreationRepository()
        artStyleList?.let { repository.queuedArtStylesResults += DomainResult.Success(it) }
        val artStyles = CompletableDeferred<Unit>()
        if (!artStylesFirst) repository.artStylesGate = artStyles
        val submitter = FakeStoryCompletionSubmitter()
        val store =
            StorylineGenerationStore(
                repository,
                FakePendingStoryCreationStore(
                    initial =
                        PendingStoryCreation.Draft(
                            generationCommand = null,
                            generation = sampleStorylineGeneration(),
                            progress = CreationProgress(selectedStorylineIndex = 0, artStyle = artStyle),
                        ),
                ),
                submitter,
                this,
                FakeSimpleDraftStore(),
            ).bind(TEST_DRAFT_ID)
        val viewModel = additionalInfoViewModel(store, repository)
        if (!artStylesFirst) {
            advanceUntilIdle()
            assertEquals(artStyle, viewModel.uiState.value.selectedArtStyle)
            artStyles.complete(Unit)
        }
        return ResumedFixture(viewModel, store, submitter)
    }
}
