package app.manyak.update.data.api.dto

import app.manyak.update.entity.AppVersion
import app.manyak.update.entity.AppVersionPolicy
import kotlinx.serialization.Serializable
import java.net.URI

@Serializable
data class AppVersionPolicyDto(
    val minimumVersion: String? = null,
    val recommendedVersion: String? = null,
    val storeUrl: String? = null,
) {
    fun toEntity(): AppVersionPolicy =
        AppVersionPolicy(
            minimum = minimumVersion?.let(AppVersion::parse),
            recommended = recommendedVersion?.let(AppVersion::parse),
            storeUrl = storeUrl?.takeIf(::isOpenableStoreUrl),
        )
}

/** 서버 값으로 임의의 스킴이나 호스트 없는 주소를 열지 않는다. */
private fun isOpenableStoreUrl(value: String): Boolean {
    val uri = runCatching { URI(value) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
}
