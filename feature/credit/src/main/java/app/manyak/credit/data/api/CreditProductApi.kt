package app.manyak.credit.data.api

import app.manyak.credit.data.dto.CreditProductsResponseDto
import retrofit2.Response
import retrofit2.http.GET

/** 충전 상품의 공개 조회. 인증이 필요 없어 토큰을 붙이지 않는 클라이언트로 호출한다. */
interface CreditProductApi {
    @GET("credits/products")
    suspend fun products(): Response<CreditProductsResponseDto>
}
