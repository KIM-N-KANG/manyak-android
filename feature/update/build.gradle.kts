plugins {
    id("manyak.android.feature")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.manyak.update"
}

dependencies {
    implementation(projects.core.network)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.retrofit)
    implementation(platform(libs.okhttp.bom))
    debugImplementation(libs.androidx.compose.ui.tooling)
}
