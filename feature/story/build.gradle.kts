plugins {
    id("manyak.android.feature")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.manyak.story"
}

dependencies {
    implementation(projects.core.report)
    implementation(projects.core.network)
    implementation(projects.core.analytics)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.coil.compose)
    implementation(libs.retrofit)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.okhttp.bom))
    debugImplementation(libs.androidx.compose.ui.tooling)
}
