package app.manyak.core.navigation

import androidx.navigation3.runtime.NavKey
import java.net.URI
import java.net.URISyntaxException

/**
 * 서버가 알림에 실어 보내는 웹 주소를 내부 목적지로 바꾼다. 허용 호스트의 `https` 이고 아는 경로일 때만 값이 있다.
 *
 * `android.net.Uri` 가 아니라 `java.net.URI` 를 쓰는 이유는 JVM 유닛 테스트에서 전자가 빈 스텁이라서다.
 */
object DeepLink {
    private const val HTTPS_PORT = 443
    private val allowedHosts = setOf("manyak.app", "www.manyak.app")

    fun routeOf(url: String): NavKey? {
        val uri =
            try {
                URI(url)
            } catch (_: URISyntaxException) {
                return null
            }
        if (uri.scheme != "https" || uri.host?.lowercase() !in allowedHosts) return null
        if (uri.userInfo != null || uri.port !in listOf(-1, HTTPS_PORT)) return null
        val segments =
            uri.path
                .orEmpty()
                .split('/')
                .filter { it.isNotEmpty() }
        return when {
            segments.size == 2 && segments[0] == "stories" -> StoryDetailRoute(segments[1])
            segments == listOf("notices") -> NoticeListRoute
            segments.size == 2 && segments[0] == "notices" -> NoticeDetailRoute(segments[1])
            segments == listOf("studio") -> StudioRoute
            segments == listOf("my", "credits") -> MyCreditChargeRoute(creditChargeTabOf(uri.queryParameter("tab")))
            else -> null
        }
    }

    /** 웹과 같은 값만 해석한다. 대소문자가 다르거나 모르는 값은 기본 탭인 구매다. */
    private fun creditChargeTabOf(value: String?): CreditChargeInitialTab =
        when (value) {
            "free" -> CreditChargeInitialTab.FREE
            "history" -> CreditChargeInitialTab.HISTORY
            else -> CreditChargeInitialTab.PURCHASE
        }

    private fun URI.queryParameter(name: String): String? =
        rawQuery
            ?.split('&')
            ?.firstNotNullOfOrNull { pair -> pair.split('=', limit = 2).takeIf { it[0] == name }?.getOrNull(1) }
}
