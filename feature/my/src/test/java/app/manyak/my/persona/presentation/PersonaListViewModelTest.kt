package app.manyak.my.persona.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.persona.CreatedPersona
import app.manyak.common.entity.persona.PERSONA_MAX_COUNT
import app.manyak.common.entity.persona.Persona
import app.manyak.my.persona.domain.PersonaRepository
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PersonaListViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `상한에 닿으면 만들기 대신 상한을 알리고 그 아래면 만들기로 간다`() =
        runTest {
            val full = PersonaListViewModel(FakePersonaRepository(personas(PERSONA_MAX_COUNT)), NoOpAnalytics)
            val belowLimit =
                PersonaListViewModel(FakePersonaRepository(personas(PERSONA_MAX_COUNT - 1)), NoOpAnalytics)
            advanceUntilIdle()

            full.onIntent(PersonaListIntent.Create)
            belowLimit.onIntent(PersonaListIntent.Create)
            advanceUntilIdle()

            assertEquals(PersonaListEffect.ShowLimitReached, full.nextEffect())
            assertEquals(PersonaListEffect.NavigateToCreate, belowLimit.nextEffect())
        }

    /** 지우는 중에 확인 창이 닫히면 무엇을 지우는지 보이지 않은 채 결과 안내만 뜬다. */
    @Test
    fun `삭제 중에는 확인 창을 닫지 않고 끝나면 닫으며 결과를 알린다`() =
        runTest {
            val repository = FakePersonaRepository(personas(2))
            val deleteGate = CompletableDeferred<Unit>()
            repository.deleteGate = deleteGate
            val viewModel = PersonaListViewModel(repository, NoOpAnalytics)
            val target = requestDelete(viewModel, index = 1)

            viewModel.onIntent(PersonaListIntent.ConfirmDelete)
            advanceUntilIdle()
            viewModel.onIntent(PersonaListIntent.DismissDeleteDialog)
            advanceUntilIdle()

            assertEquals(target, viewModel.uiState.value.deleteTarget)
            assertTrue(viewModel.uiState.value.isDeleting)

            deleteGate.complete(Unit)
            advanceUntilIdle()

            assertNull(viewModel.uiState.value.deleteTarget)
            assertFalse(viewModel.uiState.value.isDeleting)
            assertEquals(listOf(target.id), repository.deleted)
            assertEquals(PersonaListEffect.ShowDeleted, viewModel.nextEffect())
        }

    @Test
    fun `삭제 중이 아니면 확인 창을 닫을 수 있고 실패한 삭제도 창을 닫고 알린다`() =
        runTest {
            val repository = FakePersonaRepository(personas(2))
            repository.deleteResult = DomainResult.Failure(DomainError.Network)
            val viewModel = PersonaListViewModel(repository, NoOpAnalytics)
            requestDelete(viewModel, index = 0)

            viewModel.onIntent(PersonaListIntent.DismissDeleteDialog)
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.deleteTarget)
            assertEquals(emptyList<String>(), repository.deleted)

            requestDelete(viewModel, index = 0)
            viewModel.onIntent(PersonaListIntent.ConfirmDelete)
            advanceUntilIdle()

            assertNull(viewModel.uiState.value.deleteTarget)
            assertEquals(PersonaListEffect.ShowDeleteFailed, viewModel.nextEffect())
        }

    /** 옵션 시트에서 삭제를 고르면 시트가 닫히고 확인 창이 그 대상을 든다. */
    private fun TestScope.requestDelete(
        viewModel: PersonaListViewModel,
        index: Int,
    ): Persona {
        advanceUntilIdle()
        val target = checkNotNull(viewModel.uiState.value.personas)[index]
        viewModel.onIntent(PersonaListIntent.OpenOptions(target))
        advanceUntilIdle()
        viewModel.onIntent(PersonaListIntent.RequestDelete)
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.optionsTarget)
        assertEquals(target, viewModel.uiState.value.deleteTarget)
        return target
    }

    private suspend fun PersonaListViewModel.nextEffect(): PersonaListEffect? =
        withTimeoutOrNull(TIMEOUT_MILLIS) { uiEffect.first() }

    private fun personas(count: Int) = List(count) { Persona("p$it", "이름$it", "소개") }

    private class FakePersonaRepository(
        initial: List<Persona>,
    ) : PersonaRepository {
        override val personas = MutableStateFlow<List<Persona>?>(null)
        override val createdPersona = MutableStateFlow<CreatedPersona?>(null)
        private val server = initial
        var deleteGate: CompletableDeferred<Unit>? = null
        var deleteResult: DomainResult<Unit> = DomainResult.Success(Unit)
        val deleted = mutableListOf<String>()

        override suspend fun refresh(): DomainResult<Unit> {
            personas.value = server
            return DomainResult.Success(Unit)
        }

        override suspend fun create(
            name: String,
            description: String,
            originStoryId: String?,
        ): DomainResult<Persona> = error("목록 화면은 직접 만들지 않는다")

        override suspend fun update(
            personaId: String,
            name: String,
            description: String,
        ): DomainResult<Persona> = error("목록 화면은 직접 고치지 않는다")

        override suspend fun delete(personaId: String): DomainResult<Unit> {
            deleted += personaId
            deleteGate?.await()
            return deleteResult
        }

        override fun clearCreatedPersona() {
            createdPersona.value = null
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 1_000L
    }
}
