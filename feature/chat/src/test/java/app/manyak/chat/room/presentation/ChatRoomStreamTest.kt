package app.manyak.chat.room.presentation

import app.manyak.analytics.domain.NoOpAnalytics
import app.manyak.chat.entity.ChatDetail
import app.manyak.chat.entity.ChatInputMode
import app.manyak.chat.entity.ChatModel
import app.manyak.chat.entity.ChatStreamEvent
import app.manyak.chat.entity.ChatTurn
import app.manyak.chat.room.presentation.composer.InputBlockType
import app.manyak.chat.testing.FakeChatPreferencesRepository
import app.manyak.chat.testing.FakeChatRepository
import app.manyak.chat.testing.FakeCreditTransactionReader
import app.manyak.chat.testing.FakeReportRepository
import app.manyak.chat.testing.FakeUserProfileRepository
import app.manyak.chat.testing.sampleChatDetail
import app.manyak.common.domain.error.DomainError
import app.manyak.common.domain.error.DomainResult
import app.manyak.common.entity.credit.CreditPolicy
import app.manyak.common.presentation.credit.AttendanceOutcome
import app.manyak.designsystem.text.PassageSegment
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
class ChatRoomStreamTest {
    private val dispatcher = StandardTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    @Test
    fun `보내면 컴포저를 비우고 낙관적 밴드를 붙인다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = viewModel(repository)
            advanceUntilIdle()

            viewModel.type("문을 연다")
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(listOf("문을 연다"), repository.streamedInputs)
            assertTrue(state.isStreaming)
            assertEquals("문을 연다", state.streaming?.userInput)
            // 첫 표시 사건이 오기 전에는 조각이 없어 화면이 "작성 중"을 그린다.
            assertEquals(emptyList<PassageSegment>(), state.streaming?.segments)
            assertFalse(state.composer.hasInput)
        }

    @Test
    fun `토큰은 배치 간격마다 한 번씩 이어 붙는다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = startStreaming(repository)

            repository.streamEvents.send(ChatStreamEvent.Token("문이 "))
            repository.streamEvents.send(ChatStreamEvent.Token("열린다"))
            advanceUntilIdle()

            assertEquals(
                listOf(PassageSegment.Text("문이 열린다")),
                viewModel.uiState.value.streaming
                    ?.segments,
            )
        }

    @Test
    fun `완료되면 확정 목록과 진행 블록이 한 번에 바뀐다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = startStreaming(repository)

            repository.streamEvents.send(ChatStreamEvent.Token("문이 열린다"))
            repository.queuedChatDetailResults += DomainResult.Success(detailWithTwoTurns())
            repository.streamEvents.send(ChatStreamEvent.Completed)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            // 두 사건으로 나뉘면 한 프레임 동안 화면이 수축한다.
            assertNull(state.streaming)
            assertFalse(state.isStreaming)
            assertEquals(2, state.turns.size)
        }

    @Test
    fun `완료되면 체험 잔여를 다시 읽는다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val trials = FakeTrialsRepository()
            val viewModel = viewModel(repository, trials = trials)
            advanceUntilIdle()
            viewModel.type("문을 연다")
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()
            val before = trials.refreshCount

            repository.queuedChatDetailResults += DomainResult.Success(detailWithTwoTurns())
            repository.streamEvents.send(ChatStreamEvent.Completed)
            advanceUntilIdle()

            assertEquals(before + 1, trials.refreshCount)
        }

    @Test
    fun `방에 들어오면 나가 있는 동안 쓴 체험이 보이게 체험 잔여를 다시 읽는다`() =
        runTest(dispatcher) {
            // 생성 중에 나가도 서버는 생성을 마치고 체험을 쓴다. 상세에는 생성 중인 턴이 남지 않는다.
            val trials = FakeTrialsRepository()
            viewModel(FakeChatRepository(), trials = trials)
            advanceUntilIdle()

            assertEquals(1, trials.refreshCount)
        }

    @Test
    fun `실패를 확정하는 동안 잠금을 두고 풀린 뒤에는 보내기를 받는다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = startStreaming(repository)
            val gate = CompletableDeferred<Unit>()
            repository.chatDetailGate = gate
            repository.streamEvents.send(ChatStreamEvent.Started("gen-1"))
            repository.streamEvents.send(ChatStreamEvent.Failed(DomainError.Unknown, "생성에 실패했어요"))
            advanceUntilIdle()

            // 재조회를 기다리는 동안 풀리면 그 사이 누른 보내기가 가드에 막혀 조용히 버려진다.
            assertTrue(viewModel.uiState.value.isLocked)

            gate.complete(Unit)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isLocked)
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()

            assertEquals(listOf("문을 연다", "문을 연다"), repository.streamedInputs)
        }

    @Test
    fun `완료했는데 목록을 못 읽으면 블록을 남기고 잠금만 푼다`() =
        runTest(dispatcher) {
            // 턴은 이미 저장됐으므로 블록을 지우면 방금 받은 이야기가 사라진다.
            val repository = FakeChatRepository()
            val viewModel = startStreaming(repository)

            repository.streamEvents.send(ChatStreamEvent.Token("문이 열린다"))
            repository.queuedChatDetailResults +=
                DomainResult.Failure(app.manyak.common.domain.error.DomainError.Network)
            repository.streamEvents.send(ChatStreamEvent.Completed)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertNotNull(state.streaming)
            assertFalse(state.isStreaming)
        }

    @Test
    fun `오류 사건은 낙관적 밴드를 걷고 서버 문구를 올린다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = startStreaming(repository)

            repository.streamEvents.send(ChatStreamEvent.Started("gen-1"))
            repository.streamEvents.send(
                ChatStreamEvent.Failed(app.manyak.common.domain.error.DomainError.Unknown, "생성에 실패했어요"),
            )
            advanceUntilIdle()

            assertNull(viewModel.uiState.value.streaming)
            assertFalse(viewModel.uiState.value.isStreaming)
            assertEquals(
                ChatRoomEffect.ShowStreamFailure("생성에 실패했어요"),
                withTimeoutOrNull(1_000) { viewModel.uiEffect() },
            )
        }

    @Test
    fun `실패하면 전송하며 비운 입력을 되돌린다`() =
        runTest(dispatcher) {
            // 턴이 열리지 못한 실패라 사용자가 쓴 문장을 없앨 이유가 없다.
            val repository = FakeChatRepository()
            val viewModel = startStreaming(repository)

            repository.streamEvents.send(
                ChatStreamEvent.Failed(app.manyak.common.domain.error.DomainError.Network, null),
            )
            advanceUntilIdle()

            assertEquals(
                "문을 연다",
                viewModel.uiState.value.composer
                    .toUserInput(),
            )
        }

    @Test
    fun `종단 사건 없이 끊기면 블록을 걷고 확정 상태를 다시 읽는다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = startStreaming(repository)

            repository.queuedChatDetailResults += DomainResult.Success(detailWithTwoTurns())
            repository.streamEvents.send(ChatStreamEvent.Interrupted)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertNull(state.streaming)
            assertFalse(state.isStreaming)
            // 서버 저장 여부가 불명이라 임의 복원 대신 다시 읽은 결과를 쓴다. 보낸 문장도
            // 이미 붙었을 수 있어 컴포저로 되돌리지 않는다.
            assertEquals(2, state.turns.size)
            assertFalse(state.composer.hasInput)
        }

    @Test
    fun `아는 잔액이 비용에 못 미치면 턴을 열지 않고 이프 부족 시트를 연다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val profiles = FakeUserProfileRepository(refreshedBalance = 10)
            val viewModel =
                viewModel(
                    repository,
                    policy = FakeCreditPolicyRepository(CreditPolicy(chatTurnCost = 20, chatImageCost = 0)),
                    profiles = profiles,
                )
            advanceUntilIdle()
            // 프로필은 메뉴를 열 때 읽힌다.
            viewModel.onIntent(ChatRoomIntent.MenuOpened)
            advanceUntilIdle()

            viewModel.type("문을 연다")
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertEquals(emptyList<String>(), repository.streamedInputs)
            assertFalse(state.isStreaming)
            assertTrue(state.composer.hasInput)
            // 프로필은 시트를 열 때 다시 읽고, 출석 여부를 알아 출석 버튼을 둔다.
            assertEquals(2, profiles.refreshCount)
            assertEquals(true, state.creditShortage?.canClaimAttendance)
        }

    @Test
    fun `프로모션 적용가로 충분하면 정가보다 잔액이 적어도 턴을 연다`() =
        runTest(dispatcher) {
            val repository =
                FakeChatRepository().apply {
                    models = listOf(ChatModel("LITE", "라이트", turnCost = 20, promotionTurnCost = 10))
                }
            val profiles = FakeUserProfileRepository(refreshedBalance = 10)
            val viewModel =
                viewModel(
                    repository,
                    policy = FakeCreditPolicyRepository(CreditPolicy(chatTurnCost = 20, chatImageCost = 0)),
                    profiles = profiles,
                )
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.MenuOpened)
            advanceUntilIdle()

            viewModel.type("문을 연다")
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()

            assertEquals(listOf("문을 연다"), repository.streamedInputs)
            assertNull(viewModel.uiState.value.creditShortage)
        }

    @Test
    fun `시트의 충전은 입력을 둔 채 이프 충전으로 보내고 시트를 닫는다`() =
        runTest(dispatcher) {
            val viewModel = creditShortViewModel()

            viewModel.onIntent(ChatRoomIntent.CreditShortageCharge)
            advanceUntilIdle()

            assertEquals(ChatRoomEffect.OpenCreditCharge, viewModel.uiEffect())
            assertNull(viewModel.uiState.value.creditShortage)
            assertTrue(viewModel.uiState.value.composer.hasInput)
        }

    @Test
    fun `시트의 출석이 성공하면 보상을 알리고 시트를 닫는다`() =
        runTest(dispatcher) {
            val attendance = FakeAttendanceClaimer()
            val viewModel = creditShortViewModel(attendance)

            viewModel.onIntent(ChatRoomIntent.CreditShortageAttendance)
            viewModel.onIntent(ChatRoomIntent.CreditShortageAttendance)
            advanceUntilIdle()

            assertEquals(1, attendance.calls)
            assertEquals(ChatRoomEffect.ShowAttendanceOutcome(AttendanceOutcome.Rewarded(250)), viewModel.uiEffect())
            assertNull(viewModel.uiState.value.creditShortage)
            assertTrue(viewModel.uiState.value.composer.hasInput)
        }

    @Test
    fun `시트의 출석이 실패하면 알리고 시트에 머문다`() =
        runTest(dispatcher) {
            val attendance = FakeAttendanceClaimer(DomainResult.Failure(DomainError.Network))
            val viewModel = creditShortViewModel(attendance)

            viewModel.onIntent(ChatRoomIntent.CreditShortageAttendance)
            advanceUntilIdle()

            assertEquals(ChatRoomEffect.ShowAttendanceOutcome(AttendanceOutcome.Failed), viewModel.uiEffect())
            assertEquals(
                false,
                viewModel.uiState.value.creditShortage
                    ?.isClaimingAttendance,
            )
        }

    /** 잔액이 모자라 전송이 막혀 이프 부족 시트가 열린 방. */
    private fun kotlinx.coroutines.test.TestScope.creditShortViewModel(
        attendance: FakeAttendanceClaimer = FakeAttendanceClaimer(),
    ): ChatRoomViewModel {
        val profiles = FakeUserProfileRepository(refreshedBalance = 10)
        val viewModel =
            viewModel(
                FakeChatRepository(),
                policy = FakeCreditPolicyRepository(CreditPolicy(chatTurnCost = 20, chatImageCost = 0)),
                profiles = profiles,
                attendance = attendance,
            )
        advanceUntilIdle()
        viewModel.onIntent(ChatRoomIntent.MenuOpened)
        viewModel.type("문을 연다")
        advanceUntilIdle()
        viewModel.onIntent(ChatRoomIntent.Sent)
        advanceUntilIdle()
        assertNotNull(viewModel.uiState.value.creditShortage)
        return viewModel
    }

    @Test
    fun `보내는 중에 다시 보내도 요청이 하나다`() =
        runTest(dispatcher) {
            // 버튼 잠금에만 기대면 연타와 접근성 서비스의 반복 클릭을 막지 못한다.
            val repository = FakeChatRepository()
            val viewModel = startStreaming(repository)

            viewModel.type("한 번 더")
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()

            assertEquals(listOf("문을 연다"), repository.streamedInputs)
        }

    @Test
    fun `잠금이 풀린 직후 보내기를 연타해도 요청이 하나다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = startStreaming(repository)
            repository.queuedChatDetailResults += DomainResult.Success(detailWithTwoTurns())
            repository.streamEvents.send(ChatStreamEvent.Completed)
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.isLocked)

            viewModel.onIntent(ChatRoomIntent.InputModeChanged(ChatInputMode.PLAIN))
            viewModel.onIntent(ChatRoomIntent.PlainTextChanged("한 번 더"))
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.Sent)
            // 보내면 입력이 비므로 다시 채워 둬야 잠금만으로 막는지 본다.
            viewModel.onIntent(ChatRoomIntent.PlainTextChanged("또 한 번"))
            viewModel.onIntent(ChatRoomIntent.Sent)
            advanceUntilIdle()

            assertEquals(listOf("문을 연다", "한 번 더"), repository.streamedInputs)
        }

    @Test
    fun `입력 모드를 바꾸면 저장하고 쓰던 내용을 옮긴다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val preferences = FakeChatPreferencesRepository()
            val viewModel = viewModel(repository, preferences)
            advanceUntilIdle()

            viewModel.type("*문이 열린다* 누구세요?")
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.InputModeChanged(ChatInputMode.PLAIN))
            advanceUntilIdle()

            assertEquals(listOf(ChatInputMode.PLAIN), preferences.savedModes)
            assertEquals("*문이 열린다* 누구세요?", viewModel.uiState.value.composer.plainText)
        }

    @Test
    fun `응답 생성 중에 잠긴 입력창을 누르면 안내 효과를 낸다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = startStreaming(repository)

            viewModel.onIntent(ChatRoomIntent.LockedComposerTapped)
            advanceUntilIdle()

            assertEquals(ChatRoomEffect.ShowComposerLocked, viewModel.uiEffect())
        }

    @Test
    fun `생성 중이 아니면 입력창 탭은 아무 효과도 내지 않는다`() =
        runTest(dispatcher) {
            val viewModel = viewModel(FakeChatRepository())
            advanceUntilIdle()

            viewModel.onIntent(ChatRoomIntent.LockedComposerTapped)
            advanceUntilIdle()

            assertNull(withTimeoutOrNull(100) { viewModel.uiEffect() })
        }

    @Test
    fun `인물 뷰어를 열고 닫아도 진행 중 응답은 계속 쌓인다`() =
        runTest(dispatcher) {
            val repository = FakeChatRepository()
            val viewModel = startStreaming(repository)
            val url = "https://cdn.manyak.app/characters/originals/clockmaker.png"
            repository.streamEvents.send(ChatStreamEvent.CharacterImage("시계공", url))
            advanceUntilIdle()
            viewModel.onIntent(ChatRoomIntent.OpenCharacterImage(url))
            advanceUntilIdle()
            repository.streamEvents.send(ChatStreamEvent.Token("문이 열린다"))
            advanceUntilIdle()
            assertEquals(url, viewModel.uiState.value.imageViewerUrl)
            assertTrue(viewModel.uiState.value.isStreaming)
            val streaming = viewModel.uiState.value.streaming
            assertEquals(
                listOf(PassageSegment.CharacterImage("시계공", url), PassageSegment.Text("문이 열린다")),
                streaming?.segments,
            )
            viewModel.onIntent(ChatRoomIntent.CloseImageViewer)
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.imageViewerUrl)
            assertEquals(streaming, viewModel.uiState.value.streaming)
            assertTrue(viewModel.uiState.value.isStreaming)
            repository.streamEvents.close()
            advanceUntilIdle()
        }

    private fun viewModel(
        repository: FakeChatRepository,
        preferences: FakeChatPreferencesRepository = FakeChatPreferencesRepository(),
        trials: FakeTrialsRepository = FakeTrialsRepository(),
        policy: FakeCreditPolicyRepository = FakeCreditPolicyRepository(),
        profiles: FakeUserProfileRepository = FakeUserProfileRepository(),
        attendance: FakeAttendanceClaimer = FakeAttendanceClaimer(),
    ) = ChatRoomViewModel(
        chatId = "chat-1",
        chatRepository = repository,
        reportRepository = FakeReportRepository(),
        preferences = preferences,
        trialsRepository = trials,
        creditPolicyRepository = policy,
        profileRepository = profiles,
        attendance = attendance,
        creditTransactions = FakeCreditTransactionReader(),
        analytics = NoOpAnalytics,
    )

    /** 블럭 하나에 문장을 넣는다. 기본 모드가 블럭이라 첫 칸이 상황이다. */
    private fun ChatRoomViewModel.type(text: String) {
        onIntent(ChatRoomIntent.BlockAdded(InputBlockType.DIALOGUE))
        onIntent(ChatRoomIntent.BlockValueChanged(id = 3, value = text))
    }

    private suspend fun ChatRoomViewModel.uiEffect(): ChatRoomEffect = uiEffect.first()

    private fun kotlinx.coroutines.test.TestScope.startStreaming(repository: FakeChatRepository): ChatRoomViewModel {
        val viewModel = viewModel(repository)
        advanceUntilIdle()
        viewModel.type("문을 연다")
        advanceUntilIdle()
        viewModel.onIntent(ChatRoomIntent.Sent)
        advanceUntilIdle()
        return viewModel
    }

    private fun detailWithTwoTurns(): ChatDetail =
        sampleChatDetail().copy(
            turns =
                listOf(
                    ChatTurn(id = 1, userInput = "문을 연다.", aiOutput = "문이 열리자 태엽 소리가 쏟아진다."),
                    ChatTurn(id = 2, userInput = "문을 연다", aiOutput = "문이 열린다"),
                ),
        )
}
