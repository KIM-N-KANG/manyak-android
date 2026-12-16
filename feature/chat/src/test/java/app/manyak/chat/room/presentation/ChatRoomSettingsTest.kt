package app.manyak.chat.room.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.chat.entity.ChatModel
import app.manyak.chat.entity.ChatStreamEvent
import app.manyak.chat.room.presentation.composer.InputBlockType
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

/** 채팅 설정 시트의 실시간 이미지 토글, 모델과 긴 응답 저장. 요청 본문과 진행 블록의 스냅샷을 고정한다. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatRoomSettingsTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    @Test
    fun `저장된 실시간 이미지 설정을 진입 시 상태로 올린다`() =
        runTest(dispatcher) {
            val viewModel = viewModel(FakeChatRepository(), FakeChatPreferencesRepository(realtimeImage = false))
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.realtimeImageEnabled)
        }

    @Test
    fun `채팅의 긴 응답 설정을 올리고 바꾸면 서버에 저장한다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            repository.queuedChatDetailResults += DomainResult.Success(sampleChatDetail().copy(longResponse = true))
            val viewModel = viewModel(repository)
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.longResponseEnabled)

            viewModel.onIntent(ChatRoomIntent.LongResponseEnabledChanged(false))
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.longResponseEnabled)
            assertEquals(listOf(false), repository.changedLongResponses)
        }

    @Test
    fun `긴 응답 저장에 실패하면 되돌리고 알린다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            repository.queuedChangeLongResponseResults += DomainResult.Failure(DomainError.Network)
            val viewModel = viewModel(repository)
            advanceUntilIdle()

            viewModel.onIntent(ChatRoomIntent.LongResponseEnabledChanged(true))
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.longResponseEnabled)
            assertEquals(
                ChatRoomEffect.ShowLongResponseChangeFailed,
                withTimeoutOrNull(1_000) { viewModel.uiEffect.first() },
            )
        }

    @Test
    fun `채팅의 모델과 모델 목록을 올리고 고르면 서버에 저장한다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = viewModel(repository)
            advanceUntilIdle()
            assertEquals(
                "LITE",
                viewModel.uiState.value.selectedModel
                    ?.code,
            )

            viewModel.onIntent(ChatRoomIntent.ModelSelected("AURORA"))
            advanceUntilIdle()

            assertEquals(
                50L,
                viewModel.uiState.value.selectedModel
                    ?.turnCost,
            )
            assertEquals(listOf("AURORA"), repository.changedModels)
        }

    @Test
    fun `모델 저장에 실패하면 이전 모델로 되돌리고 알린다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            repository.queuedChangeModelResults += DomainResult.Failure(DomainError.Network)
            val viewModel = viewModel(repository)
            advanceUntilIdle()

            viewModel.onIntent(ChatRoomIntent.ModelSelected("AURORA"))
            advanceUntilIdle()

            assertEquals("LITE", viewModel.uiState.value.model)
            assertEquals(ChatRoomEffect.ShowModelChangeFailed, withTimeoutOrNull(1_000) { viewModel.uiEffect.first() })
        }

    @Test
    fun `지금 모델을 다시 고르면 저장하지 않는다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = viewModel(repository)
            advanceUntilIdle()

            viewModel.onIntent(ChatRoomIntent.ModelSelected("LITE"))
            advanceUntilIdle()

            assertTrue(repository.changedModels.isEmpty())
        }

    @Test
    fun `앞선 모델 저장이 늦게 실패해도 그 사이 고른 모델을 되돌리지 않는다`() =
        runTest(dispatcher) {
            val repository =
                FakeChatRepository().apply {
                    models = models + ChatModel("NOVA", "노바", 30)
                    // 나중 선택이 먼저 끝나 첫 결과를 가져가고, 앞선 선택은 풀린 뒤 실패를 받는다.
                    queuedChangeModelResults += DomainResult.Success(Unit)
                    queuedChangeModelResults += DomainResult.Failure(DomainError.Network)
                }
            val viewModel = viewModel(repository)
            advanceUntilIdle()
            val earlier = CompletableDeferred<Unit>()
            repository.changeModelGate = earlier

            viewModel.onIntent(ChatRoomIntent.ModelSelected("AURORA"))
            advanceUntilIdle()
            repository.changeModelGate = null
            viewModel.onIntent(ChatRoomIntent.ModelSelected("NOVA"))
            advanceUntilIdle()
            earlier.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf("AURORA", "NOVA"), repository.changedModels)
            assertEquals("NOVA", viewModel.uiState.value.model)
            assertNull(withTimeoutOrNull(100) { viewModel.uiEffect.first() })
        }

    @Test
    fun `앞선 긴 응답 저장이 늦게 실패해도 그 사이 바꾼 값을 되돌리거나 알리지 않는다`() =
        runTest(dispatcher) {
            val repository =
                FakeChatRepository().apply {
                    queuedChangeLongResponseResults += DomainResult.Success(Unit)
                    queuedChangeLongResponseResults += DomainResult.Failure(DomainError.Network)
                }
            val viewModel = viewModel(repository)
            advanceUntilIdle()
            val earlier = CompletableDeferred<Unit>()
            repository.changeLongResponseGate = earlier

            viewModel.onIntent(ChatRoomIntent.LongResponseEnabledChanged(true))
            advanceUntilIdle()
            repository.changeLongResponseGate = null
            viewModel.onIntent(ChatRoomIntent.LongResponseEnabledChanged(false))
            advanceUntilIdle()
            earlier.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf(true, false), repository.changedLongResponses)
            assertFalse(viewModel.uiState.value.longResponseEnabled)
            assertNull(withTimeoutOrNull(100) { viewModel.uiEffect.first() })
        }

    @Test
    fun `고른 모델의 턴 가격이 아는 잔액보다 비싸면 보내지 않고 이프 부족 시트를 연다`() =
        runTest(dispatcher) {
            // 라이트(20)는 잔액 30 으로 보낼 수 있고 오로라(50)는 모자란다.
            val repository = FakeChatRepository()
            val viewModel = viewModel(repository, profiles = FakeUserProfileRepository(refreshedBalance = 30))
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.MenuOpened)
            viewModel.onIntent(ChatRoomIntent.ModelSelected("AURORA"))
            advanceUntilIdle()

            viewModel.type("문을 연다")
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()

            assertTrue(repository.streamedInputs.isEmpty())
            assertNotNull(viewModel.uiState.value.creditShortage)
        }

    @Test
    fun `토글을 끄면 이어쓰기 요청에 false 를 싣고 기기에 저장한다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val preferences = FakeChatPreferencesRepository()
            val viewModel = viewModel(repository, preferences)
            advanceUntilIdle()

            viewModel.onIntent(ChatRoomIntent.RealtimeImageEnabledChanged(false))
            viewModel.type("문을 연다")
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.realtimeImageEnabled)
            assertEquals(listOf(false), preferences.savedRealtimeImages)
            assertEquals(listOf(false), repository.streamedRealtimeImages)
            assertEquals(
                false,
                viewModel.uiState.value.streaming
                    ?.realtimeImage,
            )
        }

    @Test
    fun `기본값은 끔이라 요청에 false 를 명시해 보낸다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = viewModel(repository)
            advanceUntilIdle()

            viewModel.type("문을 연다")
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()

            assertEquals(listOf(false), repository.streamedRealtimeImages)
            assertEquals(
                false,
                viewModel.uiState.value.streaming
                    ?.realtimeImage,
            )
        }

    @Test
    fun `응답을 받는 중에 토글을 바꿔도 진행 중 턴의 스냅샷은 그대로다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = viewModel(repository)
            advanceUntilIdle()
            viewModel.type("문을 연다")
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()

            viewModel.onIntent(ChatRoomIntent.RealtimeImageEnabledChanged(true))
            repository.streamEvents.send(ChatStreamEvent.Token("문이 열린다"))
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertTrue(state.realtimeImageEnabled)
            assertTrue(state.isStreaming)
            assertEquals(false, state.streaming?.realtimeImage)

            // 다음 턴부터 바뀐 값을 쓴다. 가짜 스트림은 닫아야 끝난다.
            repository.streamEvents.send(ChatStreamEvent.Completed)
            repository.streamEvents.close()
            advanceUntilIdle()
            viewModel.type("계단을 오른다")
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()
            assertEquals(listOf(false, true), repository.streamedRealtimeImages)
        }

    @Test
    fun `재생성 요청도 지금 설정의 값을 싣는다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = viewModel(repository, FakeChatPreferencesRepository(realtimeImage = false))
            advanceUntilIdle()

            viewModel.onIntent(ChatRoomIntent.RegenerateRequested(turnId = 1))
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.TurnConfirmAccepted)
            advanceUntilIdle()

            assertEquals(listOf(false), repository.regeneratedRealtimeImages)
            assertEquals(
                false,
                viewModel.uiState.value.streaming
                    ?.realtimeImage,
            )
        }

    private fun viewModel(
        repository: FakeChatRepository,
        preferences: FakeChatPreferencesRepository = FakeChatPreferencesRepository(),
        profiles: FakeUserProfileRepository = FakeUserProfileRepository(),
    ) = ChatRoomViewModel(
        chatId = "chat-1",
        chatRepository = repository,
        reportRepository = FakeReportRepository(),
        preferences = preferences,
        trialsRepository = FakeTrialsRepository(),
        creditPolicyRepository = FakeCreditPolicyRepository(),
        profileRepository = profiles,
        attendance = FakeAttendanceClaimer(),
        creditTransactions = FakeCreditTransactionReader(),
        analytics = NoOpAnalytics,
    )

    /** 블럭 하나에 문장을 넣는다. 기본 모드가 블럭이라 첫 칸이 상황이다. */
    private fun ChatRoomViewModel.type(text: String) {
        onIntent(ChatRoomIntent.BlockAdded(InputBlockType.DIALOGUE))
        onIntent(ChatRoomIntent.BlockValueChanged(id = 3, value = text))
    }
}
