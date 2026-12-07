package app.manyak.credit.data.billing

import android.content.Context
import app.manyak.auth.data.provider.ActivityProvider
import app.manyak.credit.domain.StoreBilling
import app.manyak.credit.entity.StorePurchase
import app.manyak.credit.entity.StorePurchaseResult
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds

/**
 * Google Play 결제 연결. 앱 전체에서 연결 하나를 쓴다.
 *
 * 구매를 소비하거나 확인 처리하지 않는다. 서버가 적립하면서 소비하므로, 앱이 먼저 소비하면 서버가
 * 검증할 구매가 사라진다.
 */
@Singleton
class GooglePlayBilling
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val activityProvider: ActivityProvider,
    ) : StoreBilling {
        private val results = MutableSharedFlow<StorePurchaseResult>(extraBufferCapacity = RESULT_BUFFER)

        override val purchaseResults: Flow<StorePurchaseResult> = results.asSharedFlow()

        private val client: BillingClient by lazy {
            BillingClient
                .newBuilder(context)
                .setListener { billingResult, purchases -> results.tryEmit(resultOf(billingResult, purchases)) }
                .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
                .enableAutoServiceReconnection()
                .build()
        }

        private val connectLock = Mutex()

        /** 마지막 가격 조회의 상품 상세. 결제 화면은 조회한 상세를 그대로 받아야 열린다. */
        private val details = ConcurrentHashMap<String, ProductDetails>()

        override suspend fun prices(productIds: List<String>): Map<String, String>? {
            if (productIds.isEmpty()) return emptyMap()
            if (!connect()) return null
            val params =
                QueryProductDetailsParams
                    .newBuilder()
                    .setProductList(
                        productIds.map { id ->
                            QueryProductDetailsParams.Product
                                .newBuilder()
                                .setProductId(id)
                                .setProductType(ProductType.INAPP)
                                .build()
                        },
                    ).build()
            val result = client.queryProductDetails(params)
            if (result.billingResult.responseCode != BillingResponseCode.OK) return null
            val found = result.productDetailsList.orEmpty()
            found.forEach { details[it.productId] = it }
            return found
                .mapNotNull { detail ->
                    detail.oneTimePurchaseOfferDetails?.formattedPrice?.let { price -> detail.productId to price }
                }.toMap()
        }

        override suspend fun launchPurchase(
            productId: String,
            accountId: String,
        ): Boolean {
            val detail = details[productId] ?: return false
            if (!connect()) return false
            val params =
                BillingFlowParams
                    .newBuilder()
                    .setProductDetailsParamsList(
                        listOf(
                            BillingFlowParams.ProductDetailsParams
                                .newBuilder()
                                .setProductDetails(detail)
                                .build(),
                        ),
                    ).setObfuscatedAccountId(accountId)
                    .build()
            // 바로 실패를 돌려줘도 같은 결과가 결과 수신기로 오므로 응답 코드는 따로 처리하지 않는다.
            return withContext(Dispatchers.Main) {
                val activity = activityProvider.currentActivity() ?: return@withContext false
                client.launchBillingFlow(activity, params)
                true
            }
        }

        override suspend fun purchasedPurchases(): List<StorePurchase>? {
            if (!connect()) return null
            val result =
                client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(ProductType.INAPP).build())
            if (result.billingResult.responseCode != BillingResponseCode.OK) return null
            return result.purchasesList.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }.map(
                ::storePurchaseOf,
            )
        }

        /**
         * 처음 한 번 연결한다. 연결이 끊기면 자동 재연결이 다음 호출에서 다시 잇는다. 연결에 실패하면
         * 다음 호출이 다시 시도한다. Play 스토어가 응답하지 않으면 뒤의 조회와 결제가 이 잠금에서 멈추므로
         * 기다리는 시간을 제한한다.
         */
        private suspend fun connect(): Boolean =
            connectLock.withLock {
                if (client.isReady) return@withLock true
                withTimeoutOrNull(CONNECT_TIMEOUT) { awaitConnection() } ?: false
            }

        private suspend fun awaitConnection(): Boolean =
            suspendCancellableCoroutine { continuation ->
                client.startConnection(
                    object : BillingClientStateListener {
                        override fun onBillingSetupFinished(billingResult: BillingResult) {
                            if (continuation.isActive) {
                                continuation.resume(billingResult.responseCode == BillingResponseCode.OK)
                            }
                        }

                        override fun onBillingServiceDisconnected() {
                            if (continuation.isActive) continuation.resume(false)
                        }
                    },
                )
            }

        private fun resultOf(
            billingResult: BillingResult,
            purchases: List<Purchase>?,
        ): StorePurchaseResult =
            when (billingResult.responseCode) {
                BillingResponseCode.OK -> {
                    val purchased = purchases.orEmpty().filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                    val pending = purchases.orEmpty().filter { it.purchaseState == Purchase.PurchaseState.PENDING }
                    when {
                        purchased.isNotEmpty() -> StorePurchaseResult.Purchased(purchased.map(::storePurchaseOf))
                        pending.isNotEmpty() -> StorePurchaseResult.Pending(pending.map { it.purchaseToken })
                        else -> StorePurchaseResult.Failed
                    }
                }

                BillingResponseCode.USER_CANCELED -> StorePurchaseResult.Cancelled
                BillingResponseCode.ITEM_ALREADY_OWNED -> StorePurchaseResult.AlreadyOwned
                else -> StorePurchaseResult.Failed
            }

        private fun storePurchaseOf(purchase: Purchase): StorePurchase =
            StorePurchase(
                productId = purchase.products.first(),
                purchaseToken = purchase.purchaseToken,
                accountId = purchase.accountIdentifiers?.obfuscatedAccountId,
            )

        private companion object {
            /** 결과를 받는 쪽이 잠깐 늦어도 결제 결과를 잃지 않을 만큼. */
            const val RESULT_BUFFER = 8
            val CONNECT_TIMEOUT = 10.seconds
        }
    }
