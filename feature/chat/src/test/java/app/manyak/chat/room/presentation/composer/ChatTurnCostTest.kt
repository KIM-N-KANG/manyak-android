package app.manyak.chat.room.presentation.composer

import app.manyak.common.entity.credit.CreditPolicy
import app.manyak.common.entity.credit.TrialUsage
import app.manyak.common.entity.credit.Trials
import org.junit.Assert.assertEquals
import org.junit.Test

private const val LITE = CHAT_TRIAL_MODEL_CODE

class ChatTurnCostTest {
    private val policy = CreditPolicy(chatImageCost = 60)
    private val left = TrialUsage(used = 1, limit = 3)
    private val spent = TrialUsage(used = 3, limit = 3)

    @Test
    fun `턴·이미지 체험이 남고 켜면 80 에서 0`() {
        val cost = chatTurnCost(20, LITE, policy, Trials(chatTurn = left, chatImage = left), withRealtimeImage = true)
        assertEquals(ChatTurnCost(full = 80, discounted = 0), cost)
    }

    @Test
    fun `턴·이미지 체험이 남고 끄면 20 에서 0`() {
        val cost = chatTurnCost(20, LITE, policy, Trials(chatTurn = left, chatImage = left), withRealtimeImage = false)
        assertEquals(ChatTurnCost(full = 20, discounted = 0), cost)
    }

    @Test
    fun `이미지 체험만 남고 켜면 80 에서 20`() {
        val cost = chatTurnCost(20, LITE, policy, Trials(chatTurn = spent, chatImage = left), withRealtimeImage = true)
        assertEquals(ChatTurnCost(full = 80, discounted = 20), cost)
    }

    @Test
    fun `이미지 체험만 남고 끄면 취소선 없이 20`() {
        val cost = chatTurnCost(20, LITE, policy, Trials(chatTurn = spent, chatImage = left), withRealtimeImage = false)
        assertEquals(ChatTurnCost(full = 20, discounted = 20), cost)
        assertEquals(false, cost.isDiscounted)
    }

    @Test
    fun `무제한 체험은 무료다`() {
        val unlimited = TrialUsage(used = 100, limit = null)
        val cost =
            chatTurnCost(20, LITE, policy, Trials(chatTurn = unlimited, chatImage = spent), withRealtimeImage = true)
        assertEquals(ChatTurnCost(full = 80, discounted = 60), cost)
    }

    @Test
    fun `잔여를 못 받으면 정가만 있고 적용가는 없다`() {
        assertEquals(
            ChatTurnCost(full = 20, discounted = null),
            chatTurnCost(20, LITE, policy, null, withRealtimeImage = false),
        )
        // 이미지를 합산하는데 이미지 잔여만 없어도 적용가를 확정하지 않는다.
        val cost = chatTurnCost(20, LITE, policy, Trials(chatTurn = left, chatImage = null), withRealtimeImage = true)
        assertEquals(ChatTurnCost(full = 80, discounted = null), cost)
    }

    @Test
    fun `체험 모델이 아니면 턴 체험이 남아도 그 모델 가격을 낸다`() {
        val cost =
            chatTurnCost(50, "AURORA", policy, Trials(chatTurn = left, chatImage = spent), withRealtimeImage = true)
        assertEquals(ChatTurnCost(full = 110, discounted = 110), cost)
        assertEquals(false, cost.isDiscounted)
    }

    @Test
    fun `체험 모델이 아니면 턴 잔여를 몰라도 적용가를 정한다`() {
        assertEquals(ChatTurnCost(50, 50), chatTurnCost(50, "AURORA", policy, null, withRealtimeImage = false))
        assertEquals(null, Trials(chatTurn = left).chatTurnFor("AURORA", 50))
        assertEquals(left, Trials(chatTurn = left).chatTurnFor(LITE, 20))
    }

    @Test
    fun `프로모션이 진행 중이면 정가에 취소선을 긋고 프로모션 가격을 낸다`() {
        val cost =
            chatTurnCost(
                50,
                "AURORA",
                policy,
                Trials(chatTurn = left, chatImage = spent),
                withRealtimeImage = true,
                promotionTurnCost = 30,
            )
        assertEquals(ChatTurnCost(full = 110, discounted = 90, withoutTrials = 90), cost)
        assertEquals(true, cost.isDiscounted)
    }

    @Test
    fun `체험 모델의 프로모션 가격에도 남은 턴 체험을 쓴다`() {
        val trials = Trials(chatTurn = left)
        val cost = chatTurnCost(20, LITE, policy, trials, withRealtimeImage = false, promotionTurnCost = 10)
        assertEquals(ChatTurnCost(full = 20, discounted = 0, withoutTrials = 10), cost)
    }

    @Test
    fun `프로모션으로 0 이 된 턴은 체험을 쓰지 않아 잔여를 몰라도 0 이다`() {
        val cost = chatTurnCost(20, LITE, policy, null, withRealtimeImage = false, promotionTurnCost = 0)
        assertEquals(ChatTurnCost(full = 20, discounted = 0, withoutTrials = 0), cost)
        assertEquals(null, Trials(chatTurn = left).chatTurnFor(LITE, 0))
    }

    @Test
    fun `잔여를 못 받아도 체험 전 비용은 프로모션 가격으로 정한다`() {
        val cost = chatTurnCost(20, LITE, policy, null, withRealtimeImage = false, promotionTurnCost = 10)
        assertEquals(ChatTurnCost(full = 20, discounted = null, withoutTrials = 10), cost)
    }

    @Test
    fun `모델 목록을 못 받으면 숫자를 보이지 않는다`() {
        assertEquals(ChatTurnCost(null, null), chatTurnCost(null, LITE, policy, null, withRealtimeImage = false))
    }

    @Test
    fun `이미지 정책값이 없으면 켰을 때만 숫자를 보이지 않는다`() {
        val noImage = CreditPolicy()
        assertEquals(
            ChatTurnCost(null, null),
            chatTurnCost(20, LITE, noImage, Trials(chatTurn = left), withRealtimeImage = true),
        )
        assertEquals(
            ChatTurnCost(20, 0),
            chatTurnCost(20, LITE, noImage, Trials(chatTurn = left), withRealtimeImage = false),
        )
    }

    @Test
    fun `남은 체험 횟수는 한도에서 사용량을 빼고 0 아래로 내려가지 않으며 무제한은 null`() {
        assertEquals(2L, left.remaining)
        assertEquals(0L, TrialUsage(used = 4, limit = 3).remaining)
        assertEquals(null, TrialUsage(used = 4, limit = null).remaining)
    }

    @Test
    fun `비용 안내 한 줄은 프로모션만 있으면 프로모션 가격`() {
        assertEquals(10L, appliedCost(cost = 20, trial = spent, promotionCost = 10))
    }

    @Test
    fun `비용 안내 한 줄은 무료 체험이 남으면 프로모션이 있어도 0`() {
        assertEquals(0L, appliedCost(cost = 20, trial = left, promotionCost = 10))
    }

    @Test
    fun `비용 안내 한 줄은 0 이프 프로모션이면 0`() {
        assertEquals(0L, appliedCost(cost = 20, trial = null, promotionCost = 0))
    }

    @Test
    fun `비용 안내 한 줄은 할인이 없으면 정가`() {
        assertEquals(20L, appliedCost(cost = 20, trial = spent, promotionCost = null))
    }
}
