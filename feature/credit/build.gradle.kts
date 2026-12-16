plugins {
    id("manyak.android.feature")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.manyak.credit"
}

dependencies {
    implementation(projects.core.network)
    implementation(projects.core.analytics)
    implementation(projects.core.auth)
    implementation(projects.core.navigation)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.retrofit)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.okhttp.bom))
    implementation(libs.billing.ktx)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
