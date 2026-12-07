package app.manyak.credit.data.purchase

import app.manyak.common.domain.session.UserScopedStore
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 서버가 400으로 거절한 구매 토큰. 같은 로그인 상태에서 다시 보내지 않으려고 메모리에만 둔다.
 *
 * 앱을 다시 실행하거나 회원이 바뀌면 다시 보내야 하므로 디스크에 남기지 않고 종료 정리에서 비운다.
 */
@Singleton
class RejectedPurchaseStore
    @Inject
    constructor() : UserScopedStore {
        private val tokens = ConcurrentHashMap.newKeySet<String>()

        override val storeName: String = "rejected_purchases"

        fun contains(purchaseToken: String): Boolean = purchaseToken in tokens

        fun add(purchaseToken: String) {
            tokens += purchaseToken
        }

        override suspend fun clearUserData(): Boolean {
            tokens.clear()
            return true
        }
    }
