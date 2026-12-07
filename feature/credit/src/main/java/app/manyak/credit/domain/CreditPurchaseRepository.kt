package app.manyak.credit.domain

import app.manyak.common.domain.error.DomainResult
import app.manyak.credit.entity.CreditProduct

/** 충전 상품 목록과 Google Play 구매 적립. */
interface CreditPurchaseRepository {
    /** 서버 상품 목록. 순서는 서버가 정한 표시 순서다. */
    suspend fun products(): DomainResult<List<CreditProduct>>

    /** 결제 완료 구매를 서버에 적립한다. 같은 토큰을 다시 보내면 같은 주문으로 성공한다. */
    suspend fun creditGooglePlayPurchase(
        productId: String,
        purchaseToken: String,
    ): DomainResult<Unit>
}
