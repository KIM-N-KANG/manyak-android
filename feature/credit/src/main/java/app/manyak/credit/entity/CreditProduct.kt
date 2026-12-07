package app.manyak.credit.entity

/**
 * 서버가 정한 충전 상품. 화면의 상품 이름은 수량으로 그리고 스토어의 상품 이름은 쓰지 않는다.
 *
 * @param productId Google Play 상품 ID와 같은 값이다.
 */
data class CreditProduct(
    val productId: String,
    val baseCredits: Long,
    val bonusCredits: Long,
    val totalCredits: Long,
)

/** Google Play가 같은 상품 ID로 돌려준 표시 가격을 붙인 상품. */
data class PurchasableProduct(
    val product: CreditProduct,
    val formattedPrice: String,
)

/**
 * Google Play의 결제 완료 구매 한 건.
 *
 * @param accountId 결제를 시작할 때 넣은 계정 식별값. 다른 경로로 생긴 구매는 없을 수 있다.
 */
data class StorePurchase(
    val productId: String,
    val purchaseToken: String,
    val accountId: String?,
)
