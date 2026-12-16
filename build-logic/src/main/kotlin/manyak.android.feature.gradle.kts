// 모든 화면 기능 모듈이 실제로 쓰는 것만 둔다. 일부 모듈만 쓰는 의존성은 그 모듈 build.gradle.kts 에 남긴다.
plugins {
    id("manyak.android.compose")
    id("manyak.hilt")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

fun library(alias: String) = libs.findLibrary(alias).get()

dependencies {
    "implementation"(project(":core:common"))
    "implementation"(project(":core:designsystem"))
    "implementation"(platform(library("androidx-compose-bom")))
    "implementation"(library("androidx-compose-material3"))
    "implementation"(library("androidx-compose-ui"))
    "implementation"(library("androidx-lifecycle-runtime-compose"))
    "implementation"(library("androidx-hilt-lifecycle-viewmodel-compose"))
    "implementation"(library("kotlinx-coroutines-core"))

    "testImplementation"(project(":core:testing"))
    "testImplementation"(library("junit"))
    "testImplementation"(library("kotlinx-coroutines-test"))
}
