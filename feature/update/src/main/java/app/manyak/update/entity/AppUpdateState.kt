package app.manyak.update.entity

enum class AppUpdateRequirement {
    NONE,

    /** 닫을 수 있는 안내. */
    RECOMMENDED,

    /** 닫을 수 없는 업데이트 화면. */
    REQUIRED,
}

/**
 * 서버의 플랫폼별 버전 정책. 형식이 아닌 버전 값은 없는 것으로 받는다.
 *
 * @property storeUrl https 이고 호스트가 있는 링크만 담는다.
 */
data class AppVersionPolicy(
    val minimum: AppVersion?,
    val recommended: AppVersion?,
    val storeUrl: String?,
) {
    /** 링크가 없으면 권장 안내에 누를 곳이 없어 띄우지 않는다. 필수 화면은 링크 없이도 막는다. */
    fun requirementFor(current: AppVersion): AppUpdateRequirement =
        when {
            minimum != null && current < minimum -> AppUpdateRequirement.REQUIRED
            recommended != null && current < recommended && storeUrl != null -> AppUpdateRequirement.RECOMMENDED
            else -> AppUpdateRequirement.NONE
        }
}

/**
 * 지금 띄울 업데이트 안내.
 *
 * @property storeUrl 정책이 알려 준 스토어 링크. 정책을 받기 전에 426을 받았으면 없다.
 */
data class AppUpdateState(
    val requirement: AppUpdateRequirement = AppUpdateRequirement.NONE,
    val storeUrl: String? = null,
)
