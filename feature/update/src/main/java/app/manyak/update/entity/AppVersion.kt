package app.manyak.update.entity

/**
 * 마케팅 버전(`1.11.0`). 서버의 버전 판정과 같은 형식만 받는다: 점으로 나눈 0 이상 정수 1~3개,
 * 자리마다 1~9자리 숫자, 빠진 자리는 0, 앞뒤 공백은 무시한다. `versionCode`는 보지 않는다.
 */
data class AppVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int =
        compareValuesBy(this, other, AppVersion::major, AppVersion::minor, AppVersion::patch)

    /** 세 자리로 맞춘 표기. `1.12`와 `1.12.0`은 같은 문자열이 된다. */
    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val FORMAT = Regex("""[0-9]{1,9}(\.[0-9]{1,9}){0,2}""")

        /** 형식이 아니면 null 이다. 접미사(`1.2.0-beta`)나 네 자리 버전도 형식이 아니다. */
        fun parse(raw: String): AppVersion? {
            val text = raw.trim()
            if (!FORMAT.matches(text)) return null
            val parts = text.split('.').map(String::toInt) + listOf(0, 0)
            return AppVersion(parts[0], parts[1], parts[2])
        }
    }
}
