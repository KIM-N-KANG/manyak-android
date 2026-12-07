package app.manyak.credit.entity

/** Google Play 결제 화면이 돌려준 결과. */
sealed interface StorePurchaseResult {
    data class Purchased(
        val purchases: List<StorePurchase>,
    ) : StorePurchaseResult

    /** 결제 수단 승인을 기다린다. 완료되면 같은 토큰의 구매가 [Purchased]로 다시 온다. */
    data class Pending(
        val purchaseTokens: List<String>,
    ) : StorePurchaseResult

    data object Cancelled : StorePurchaseResult

    /** 같은 상품의 소비되지 않은 구매가 남아 새 결제를 시작하지 못했다. */
    data object AlreadyOwned : StorePurchaseResult

    data object Failed : StorePurchaseResult
}

/** 화면이 안내할 구매 결과. 결제 결과와 서버 적립 결과를 합친다. */
sealed interface PurchaseOutcome {
    data class Credited(
        val productId: String,
    ) : PurchaseOutcome

    /** 적립 응답을 받지 못해 같은 구매를 다시 보내는 중이다. */
    data object Confirming : PurchaseOutcome

    /** 서버가 구매를 확인하지 못했다. 같은 로그인 상태에서는 다시 보내지 않는다. */
    data object Rejected : PurchaseOutcome

    data object Pending : PurchaseOutcome

    data object Cancelled : PurchaseOutcome

    data object Failed : PurchaseOutcome
}
