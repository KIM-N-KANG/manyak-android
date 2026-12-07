package app.manyak.credit.domain

import app.manyak.credit.entity.PurchaseOutcome
import kotlinx.coroutines.flow.Flow

/** 결제 완료 구매를 서버에 적립한다. 화면과 무관하게 앱 범위에서 돈다. */
interface PurchaseCrediting {
    /** 결제와 적립 결과. 구독하는 화면이 없을 때 생긴 결과는 버린다. */
    val outcomes: Flow<PurchaseOutcome>

    /**
     * [memberId] 회원의 구매를 적립한다. 취소될 때까지 돌며, 시작할 때와 [resendTriggers]가 올 때마다
     * 소비되지 않은 결제 완료 구매를 다시 보낸다. 회원이 바뀌거나 세션이 끝나면 호출부가 취소한다.
     */
    suspend fun serve(
        memberId: String,
        resendTriggers: Flow<Unit>,
    )
}
