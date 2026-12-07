package app.manyak.credit.domain

import app.manyak.credit.entity.StorePurchase
import app.manyak.credit.entity.StorePurchaseResult
import kotlinx.coroutines.flow.Flow
import java.security.MessageDigest

/** Google Play 결제. 구매를 소비하거나 확인 처리하지 않는다. 소비는 서버가 한다. */
interface StoreBilling {
    /** 결제 화면의 결과. 결제 대기였던 구매가 앱 실행 중에 완료되어도 여기로 온다. */
    val purchaseResults: Flow<StorePurchaseResult>

    /** 상품 ID별 표시 가격. Google Play에 없는 상품은 빠진다. 조회하지 못하면 null이다. */
    suspend fun prices(productIds: List<String>): Map<String, String>?

    /**
     * [accountId]를 실어 [productId] 결제 화면을 띄운다. Google Play에 요청했으면 성공과 실패 모두 결과가
     * [purchaseResults]로 오므로 true다. 요청조차 하지 못했으면 결과가 오지 않으므로 false다.
     */
    suspend fun launchPurchase(
        productId: String,
        accountId: String,
    ): Boolean

    /** 소비되지 않은 결제 완료 구매. 조회하지 못하면 null이다. */
    suspend fun purchasedPurchases(): List<StorePurchase>?
}

/** 결제에 싣는 계정 식별값. 서버가 같은 값을 계산해 구매한 회원과 적립 요청 회원을 맞춘다. */
fun purchaseAccountIdOf(memberId: String): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(memberId.lowercase().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
