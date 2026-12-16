plugins {
    id("manyak.android.feature")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.manyak.my"
}

dependencies {
    implementation(projects.core.auth)
    implementation(projects.core.navigation)
    implementation(projects.core.network)
    implementation(projects.core.analytics)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.coil.compose)
    implementation(libs.aboutlibraries.compose.core)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.retrofit)
    implementation(libs.kotlinx.serialization.json)
    implementation(platform(libs.okhttp.bom))
    debugImplementation(libs.androidx.compose.ui.tooling)
}
