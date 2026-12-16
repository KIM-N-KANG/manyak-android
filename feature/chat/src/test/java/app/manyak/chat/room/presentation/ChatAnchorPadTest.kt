package app.manyak.chat.room.presentation

import app.manyak.designsystem.text.PassageSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatAnchorPadTest {
    @Test
    fun `앵커부터 목록 끝까지가 한 화면에 모자란 만큼이 패드가 된다`() {
        // 보낸 직후: 사용자 밴드만 있어 거의 한 화면이 통째로 모자라다.
        assertEquals(800, requiredAnchorPad(viewportHeight = 1000, anchorOffset = 0, contentEndOffset = 200))

        // 조각이 붙어 콘텐츠가 자랄수록 줄어든다.
        assertEquals(300, requiredAnchorPad(viewportHeight = 1000, anchorOffset = 0, contentEndOffset = 700))

        // 한 화면을 넘어서면 자리를 만들 필요가 없다.
        assertEquals(0, requiredAnchorPad(viewportHeight = 1000, anchorOffset = 0, contentEndOffset = 1400))
    }

    @Test
    fun `패드 크기는 스크롤 위치와 무관하다`() {
        // 사용자가 스트리밍 중 스크롤을 옮겨도 앵커와 콘텐츠 끝이 함께 밀리므로 필요한 자리는 그대로다.
        val atTop = requiredAnchorPad(viewportHeight = 1000, anchorOffset = 0, contentEndOffset = 400)
        val scrolledDown = requiredAnchorPad(viewportHeight = 1000, anchorOffset = -250, contentEndOffset = 150)

        assertEquals(atTop, scrolledDown)
    }

    @Test
    fun `패드는 화면 안에 보이는 만큼만 남기고 회수한다`() {
        // 패드 위쪽 300px 이 화면에 걸쳐 있다 — 여기까지 줄이면 화면은 움직이지 않는다.
        assertEquals(300, anchorPadFloor(viewportEndOffset = 1000, padOffset = 700))

        // 화면 아래로 완전히 넘어갔으면 전부 회수해도 보이는 것이 없다.
        assertEquals(0, anchorPadFloor(viewportEndOffset = 1000, padOffset = 1200))

        // 경계에서 음수로 내려가지 않는다.
        assertEquals(0, anchorPadFloor(viewportEndOffset = 1000, padOffset = 1000))
    }

    @Test
    fun `같은 생성을 받는 동안에는 진행 블록 자리가 그대로라 앵커를 다시 걸지 않는다`() {
        val receiving = receiving(GenerationKind.Continue)
        // 조각이 쌓여도, 돌아와서 같은 생성을 다시 받아 블록을 새로 열어도 자리는 같다.
        val tokens = listOf(PassageSegment.Text("문이"))
        val withTokens = receiving.copy(streaming = receiving.streaming?.copy(segments = tokens))
        val reopened = receiving.copy(streaming = StreamingTurn(userInput = "문을 연다", realtimeImage = false))

        assertEquals(streamingSlotOf(receiving), streamingSlotOf(withTokens))
        assertEquals(streamingSlotOf(receiving), streamingSlotOf(reopened))
    }

    @Test
    fun `다른 종류의 생성을 이어받으면 진행 블록 자리가 바뀐다`() {
        val sent = streamingSlotOf(receiving(GenerationKind.Continue))

        assertNotEquals(sent, streamingSlotOf(receiving(GenerationKind.Regenerate(turnId = 2))))
        assertNotEquals(sent, streamingSlotOf(receiving(GenerationKind.Edit(turnId = 1))))
        assertNotEquals(
            streamingSlotOf(receiving(GenerationKind.Regenerate(turnId = 2))),
            streamingSlotOf(receiving(GenerationKind.Edit(turnId = 2))),
        )
    }

    @Test
    fun `같은 종류라도 블록이 놓일 자리가 달라졌을 때만 바뀐다`() {
        val sent = receiving(GenerationKind.Continue)
        // 보낸 턴이 저장된 뒤 다른 곳의 이어쓰기를 이어받았다. 블록은 새 턴 아래로 내려간다.
        val afterSaved = sent.copy(turns = sent.turns + turn(id = 3))

        assertNotEquals(streamingSlotOf(sent), streamingSlotOf(afterSaved))
        assertNotEquals(
            streamingSlotOf(receiving(GenerationKind.Regenerate(turnId = 1))),
            streamingSlotOf(receiving(GenerationKind.Regenerate(turnId = 2))),
        )
    }

    @Test
    fun `생성 중이 아니면 자리가 없다`() {
        assertNull(streamingSlotOf(ChatRoomUiState(turns = listOf(turn(id = 1)))))
    }

    private fun receiving(kind: GenerationKind) =
        ChatRoomUiState(
            turns = listOf(turn(id = 1), turn(id = 2)),
            streaming = StreamingTurn(userInput = "문을 연다", realtimeImage = false),
            generation = kind,
        )

    private fun turn(id: Long) = ChatRoomTurn(id = id, userInput = "문을 연다", aiOutput = "문이 열린다")
}
