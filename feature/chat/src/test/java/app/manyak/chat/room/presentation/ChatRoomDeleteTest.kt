package app.manyak.chat.room.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.chat.entity.ChatInputMode
import app.manyak.chat.entity.ChatStreamEvent
import app.manyak.chat.entity.ChatTurn
import app.manyak.chat.entity.GeneratingTurn
import app.manyak.chat.room.presentation.composer.InputBlockType
import app.manyak.chat.room.presentation.suggestion.ChoicesProgress
import app.manyak.chat.testing.FakeChatPreferencesRepository
import app.manyak.chat.testing.FakeChatRepository
import app.manyak.chat.testing.FakeCreditTransactionReader
import app.manyak.chat.testing.FakeReportRepository
import app.manyak.chat.testing.FakeUserProfileRepository
import app.manyak.chat.testing.sampleChatDetail
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.testing.FakeAttendanceClaimer
import app.manyak.testing.FakeCreditPolicyRepository
import app.manyak.testing.FakeTrialsRepository
import app.manyak.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatRoomDeleteTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    @Test
    fun `삭제를 확정하면 진행 중인 스트림을 끊고 지운다`() =
        runTest(dispatcher) {
            // 지운 채팅에 턴을 계속 붙이면 그 실패 안내가 삭제 안내와 겹쳐 뜬다.
            val repository = FakeChatRepository()
            val viewModel = streaming(repository)

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()

            assertEquals(listOf("chat-1"), repository.deletedChatIds)
            assertEquals(ChatRoomEffect.ChatDeleted, withTimeoutOrNull(1_000) { viewModel.uiEffect.first() })
        }

    @Test
    fun `삭제하는 동안 확인 버튼을 잠근다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = loaded(repository)

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()

            // 응답 뒤에도 화면은 이동 중이라 잠금을 그대로 둔다.
            assertTrue(viewModel.uiState.value.isDeleting)
        }

    @Test
    fun `삭제에 실패하면 잠금을 풀고 안내한다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            repository.queuedDeleteResults += DomainResult.Failure(DomainError.Network)
            val viewModel = loaded(repository)

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.isDeleting)
            assertEquals(
                ChatRoomEffect.ShowDeleteFailed,
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )
        }

    @Test
    fun `연타해도 삭제 요청이 하나다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = loaded(repository)

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()

            assertEquals(listOf("chat-1"), repository.deletedChatIds)
        }

    @Test
    fun `402 는 낙관적 밴드를 걷고 이프 부족 시트를 연다`() =
        runTest(dispatcher) {
            // 앱은 로그인 필수라 402 의 사유가 이프 부족 하나뿐이다.
            val repository = FakeChatRepository()
            val viewModel = streaming(repository)

            repository.streamEvents.send(
                ChatStreamEvent.Failed(DomainError.Server(status = 402, code = null, requestId = null), null),
            )
            advanceUntilIdle()

            assertNull(viewModel.uiState.value.streaming)
            assertFalse(viewModel.uiState.value.isStreaming)
            assertNotNull(viewModel.uiState.value.creditShortage)
        }

    @Test
    fun `응답을 받는 중 삭제에 실패하면 상세로 다시 맞춰 잠금을 풀고 다른 실패 안내는 띄우지 않는다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = streaming(repository)
            repository.queuedDeleteResults += DomainResult.Failure(DomainError.Network)
            // 삭제를 기다리는 사이 서버가 생성을 끝내 저장했다.
            repository.queuedChatDetailResults += DomainResult.Success(sampleChatDetail(turns = twoTurns()))

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertFalse(state.isLocked)
            assertNull(state.streaming)
            assertEquals(2, state.turns.size)
            assertEquals(listOf<ChatRoomEffect>(ChatRoomEffect.ShowDeleteFailed), viewModel.effects())
        }

    @Test
    fun `삭제에 실패했을 때 아직 생성 중이면 그 생성을 이어받는다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = streaming(repository)
            repository.streamEvents.send(ChatStreamEvent.Started("gen-1"))
            advanceUntilIdle()
            repository.queuedDeleteResults += DomainResult.Failure(DomainError.Network)
            repository.queuedChatDetailResults +=
                DomainResult.Success(
                    sampleChatDetail().copy(
                        generatingTurn = GeneratingTurn("gen-1", userInput = "문을 연다", targetTurnId = null),
                    ),
                )

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()

            assertEquals(listOf("gen-1"), repository.resumedGenerationIds)
            assertTrue(viewModel.uiState.value.isLocked)
        }

    @Test
    fun `백그라운드에서 삭제에 실패하면 이어받을 생성을 받지 않고 돌아와서 다시 맞춘다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = streaming(repository)
            repository.streamEvents.send(ChatStreamEvent.Started("gen-1"))
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            repository.deleteGate = gate
            repository.queuedDeleteResults += DomainResult.Failure(DomainError.Network)

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.Backgrounded)
            advanceUntilIdle()
            repository.queuedChatDetailResults += DomainResult.Success(generatingDetail("gen-1"))
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(emptyList<String>(), repository.resumedGenerationIds)
            assertTrue(viewModel.uiState.value.isLocked)

            repository.queuedChatDetailResults += DomainResult.Success(generatingDetail("gen-1"))
            viewModel.onIntent(ChatRoomIntent.Foregrounded)
            advanceUntilIdle()

            assertEquals(listOf("gen-1"), repository.resumedGenerationIds)
            assertTrue(viewModel.uiState.value.isLocked)
        }

    @Test
    fun `삭제를 기다리는 동안 백그라운드를 오가도 삭제에 실패한 뒤 생성을 한 번만 이어받는다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = streaming(repository)
            repository.streamEvents.send(ChatStreamEvent.Started("gen-1"))
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            repository.deleteGate = gate
            repository.queuedDeleteResults += DomainResult.Failure(DomainError.Network)

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.Backgrounded)
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.Foregrounded)
            advanceUntilIdle()
            // 삭제 결과가 다음을 정하므로 그 전에는 다시 맞추지 않는다.
            assertEquals(emptyList<String>(), repository.resumedGenerationIds)

            repository.queuedChatDetailResults += DomainResult.Success(generatingDetail("gen-1"))
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf("gen-1"), repository.resumedGenerationIds)
            assertTrue(viewModel.uiState.value.isLocked)
            assertEquals(listOf<ChatRoomEffect>(ChatRoomEffect.ShowDeleteFailed), viewModel.effects())
        }

    @Test
    fun `돌아온 직후 확정하는 중에 삭제에 실패하면 확정을 끊고 생성을 한 번만 이어받는다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = streaming(repository)
            repository.streamEvents.send(ChatStreamEvent.Started("gen-1"))
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.Backgrounded)
            advanceUntilIdle()
            val gate = CompletableDeferred<Unit>()
            repository.chatDetailGate = gate
            viewModel.onIntent(ChatRoomIntent.Foregrounded)
            advanceUntilIdle()

            repository.queuedDeleteResults += DomainResult.Failure(DomainError.Network)
            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()
            repository.queuedChatDetailResults += DomainResult.Success(generatingDetail("gen-1"))
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf("gen-1"), repository.resumedGenerationIds)
            assertTrue(viewModel.uiState.value.isLocked)
            assertEquals(listOf<ChatRoomEffect>(ChatRoomEffect.ShowDeleteFailed), viewModel.effects())
        }

    @Test
    fun `삭제 실패 뒤 상세도 읽지 못하면 진행 블록을 걷고 잠금을 푼다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = streaming(repository)
            repository.queuedDeleteResults += DomainResult.Failure(DomainError.Network)
            repository.queuedChatDetailResults += DomainResult.Failure(DomainError.Network)

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.isLocked)
            assertNull(viewModel.uiState.value.streaming)
        }

    @Test
    fun `선택지를 만드는 중 삭제에 실패하면 선택지를 다시 만든다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val gate = CompletableDeferred<Unit>()
            repository.choicesGate = gate
            repository.queuedDeleteResults += DomainResult.Failure(DomainError.Network)
            val viewModel = loaded(repository)
            assertEquals(ChoicesProgress(turnId = 1), viewModel.uiState.value.choicesProgress)

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf(1L, 1L), repository.generatedChoiceTurnIds)
            assertNull(viewModel.uiState.value.choicesProgress)
        }

    @Test
    fun `삭제를 기다리는 동안 보내도 새 턴을 열지 않는다`() =
        runTest(dispatcher) {
            // 끊은 생성이 서버에서는 이어지고 있을 수 있어 새 턴은 과금되는 중복 요청이다.
            val repository = FakeChatRepository()
            val viewModel = streaming(repository)
            repository.deleteGate = CompletableDeferred()

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.InputModeChanged(ChatInputMode.PLAIN))
            viewModel.onIntent(ChatRoomIntent.PlainTextChanged("한 번 더"))
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()

            assertEquals(listOf("문을 연다"), repository.streamedInputs)
        }

    @Test
    fun `결과를 확정하는 중에 삭제를 확정해도 실패 안내가 겹치지 않는다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = streaming(repository)
            // 서버가 생성을 실패로 끝낸 뒤 확정 상태를 다시 읽는 중이다.
            repository.chatDetailGate = CompletableDeferred()
            repository.streamEvents.send(ChatStreamEvent.Started("gen-1"))
            repository.streamEvents.send(ChatStreamEvent.Failed(DomainError.Unknown, "생성에 실패했어요"))
            advanceUntilIdle()

            viewModel.onIntent(ChatRoomIntent.DeleteConfirmed)
            advanceUntilIdle()

            assertEquals(listOf<ChatRoomEffect>(ChatRoomEffect.ChatDeleted), viewModel.effects())
        }

    private suspend fun ChatRoomViewModel.effects(): List<ChatRoomEffect> =
        buildList {
            while (true) add(withTimeoutOrNull(100) { uiEffect.first() } ?: break)
        }

    private fun generatingDetail(generationId: String) =
        sampleChatDetail().copy(
            generatingTurn = GeneratingTurn(generationId, userInput = "문을 연다", targetTurnId = null),
        )

    private fun twoTurns(): List<ChatTurn> =
        sampleChatDetail().turns + ChatTurn(id = 2, userInput = "문을 연다", aiOutput = "문이 열린다")

    private fun viewModel(repository: FakeChatRepository) =
        ChatRoomViewModel(
            chatId = "chat-1",
            chatRepository = repository,
            reportRepository = FakeReportRepository(),
            preferences = FakeChatPreferencesRepository(),
            trialsRepository = FakeTrialsRepository(),
            creditPolicyRepository = FakeCreditPolicyRepository(),
            profileRepository = FakeUserProfileRepository(),
            attendance = FakeAttendanceClaimer(),
            creditTransactions = FakeCreditTransactionReader(),
            analytics = NoOpAnalytics,
        )

    private fun kotlinx.coroutines.test.TestScope.loaded(repository: FakeChatRepository): ChatRoomViewModel {
        val viewModel = viewModel(repository)
        advanceUntilIdle()
        return viewModel
    }

    private fun kotlinx.coroutines.test.TestScope.streaming(repository: FakeChatRepository): ChatRoomViewModel {
        val viewModel = loaded(repository)
        viewModel.onIntent(ChatRoomIntent.BlockAdded(InputBlockType.DIALOGUE))
        viewModel.onIntent(ChatRoomIntent.BlockValueChanged(id = 3, value = "문을 연다"))
        advanceUntilIdle()
        viewModel.onIntent(ChatRoomIntent.Sent)
        advanceUntilIdle()
        return viewModel
    }
}
