import org.gradle.api.JavaVersion

/** :app 과 라이브러리 컨벤션 플러그인이 함께 따르는 SDK 와 Java 버전. */
object AndroidSdk {
    const val COMPILE = 37
    const val MIN = 24
    val java = JavaVersion.VERSION_11
}
