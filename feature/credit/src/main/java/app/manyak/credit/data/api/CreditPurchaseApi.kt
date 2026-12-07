package app.manyak.credit.data.api

import app.manyak.credit.data.dto.GooglePlayPurchaseRequestDto
import app.manyak.credit.data.dto.GooglePlayPurchaseResponseDto
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.POST

interface CreditPurchaseApi {
    /**
     * Google Play 구매 적립. 서버가 구매를 검증하고 소비한다. 같은 토큰의 재요청은 같은 주문으로 200이다.
     * 400은 확인할 수 없는 구매, 502는 Google Play 조회 실패, 503은 서버 결제 미설정이다.
     */
    @POST("users/me/credits/purchases/google-play")
    suspend fun creditGooglePlayPurchase(
        @Body body: GooglePlayPurchaseRequestDto,
    ): Response<GooglePlayPurchaseResponseDto>
}
