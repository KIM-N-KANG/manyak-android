package app.manyak.network.data.interceptor

import app.manyak.network.domain.AppUpdateRequiredSignal
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Provider

/**
 * 최소 버전보다 낮은 앱의 요청을 서버가 426으로 거절하면 화면과 무관하게 알린다.
 *
 * 응답은 그대로 돌려준다. 요청한 화면은 평소 오류로 끝나고 그 위를 업데이트 화면이 덮는다.
 * 신호를 받는 쪽이 정책 조회 API를 쓰고 그 API가 다시 이 인터셉터를 거치므로 지연해서 꺼낸다.
 */
class AppUpdateRequiredInterceptor
    @Inject
    constructor(
        private val signal: Provider<AppUpdateRequiredSignal>,
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val response = chain.proceed(chain.request())
            if (response.code == HTTP_UPGRADE_REQUIRED) signal.get().onAppUpdateRequired()
            return response
        }

        private companion object {
            const val HTTP_UPGRADE_REQUIRED = 426
        }
    }
