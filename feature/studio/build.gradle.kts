plugins {
    id("manyak.android.feature")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.manyak.studio"
}

dependencies {
    implementation(projects.core.report)
    implementation(projects.core.network)
    implementation(projects.core.analytics)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.retrofit)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.okhttp.bom))
    debugImplementation(libs.androidx.compose.ui.tooling)
}
