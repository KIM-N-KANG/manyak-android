plugins {
    id("manyak.android.feature")
}

android {
    namespace = "app.manyak.login"
}

dependencies {
    implementation(projects.core.auth)
    implementation(projects.core.navigation)
    implementation(projects.core.analytics)
    implementation(libs.androidx.compose.ui.graphics)
}
