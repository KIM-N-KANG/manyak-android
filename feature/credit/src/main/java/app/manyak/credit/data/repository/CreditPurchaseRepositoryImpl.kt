package app.manyak.credit.data.repository

import app.manyak.common.domain.error.DomainResult
import app.manyak.common.domain.error.map
import app.manyak.credit.data.api.CreditProductApi
import app.manyak.credit.data.api.CreditPurchaseApi
import app.manyak.credit.data.dto.GooglePlayPurchaseRequestDto
import app.manyak.credit.data.dto.toDomain
import app.manyak.credit.domain.CreditPurchaseRepository
import app.manyak.credit.entity.CreditProduct
import app.manyak.network.data.api.apiCall
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CreditPurchaseRepositoryImpl
    @Inject
    constructor(
        private val productApi: CreditProductApi,
        private val purchaseApi: CreditPurchaseApi,
    ) : CreditPurchaseRepository {
        override suspend fun products(): DomainResult<List<CreditProduct>> =
            apiCall { productApi.products() }.map { dto -> dto.items.map { it.toDomain() } }

        override suspend fun creditGooglePlayPurchase(
            productId: String,
            purchaseToken: String,
        ): DomainResult<Unit> =
            apiCall {
                purchaseApi.creditGooglePlayPurchase(GooglePlayPurchaseRequestDto(productId, purchaseToken))
            }.map { }
    }
