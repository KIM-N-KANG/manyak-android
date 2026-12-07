package app.manyak.credit.data.dto

import app.manyak.credit.entity.CreditProduct
import kotlinx.serialization.Serializable

@Serializable
data class CreditProductsResponseDto(
    val items: List<CreditProductDto> = emptyList(),
)

/** 웹 가격(`webPriceKrw`)은 받지 않는다. 앱의 가격은 Google Play가 돌려준 값이다. */
@Serializable
data class CreditProductDto(
    val productId: String,
    val baseCredits: Long,
    val bonusCredits: Long = 0,
    val totalCredits: Long,
)

fun CreditProductDto.toDomain(): CreditProduct =
    CreditProduct(
        productId = productId,
        baseCredits = baseCredits,
        bonusCredits = bonusCredits,
        totalCredits = totalCredits,
    )

@Serializable
data class GooglePlayPurchaseRequestDto(
    val productId: String,
    val purchaseToken: String,
)

/** 잔액은 쓰지 않는다. 잔액의 정본인 프로필을 다시 읽는다. */
@Serializable
data class GooglePlayPurchaseResponseDto(
    val orderId: String,
)
