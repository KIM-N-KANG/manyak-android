package app.manyak.update.data.api

import app.manyak.update.data.api.dto.AppVersionPolicyDto
import retrofit2.Response
import retrofit2.http.GET

/** 인증이 필요 없고 최소 버전보다 낮은 앱의 요청도 거절하지 않는다. */
interface AppVersionPolicyApi {
    @GET("app-version-policies/android")
    suspend fun androidPolicy(): Response<AppVersionPolicyDto>
}
