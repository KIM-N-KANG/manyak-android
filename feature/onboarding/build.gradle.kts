plugins {
    id("manyak.android.feature")
}

android {
    namespace = "app.manyak.onboarding"
}

dependencies {
    implementation(projects.core.analytics)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.datastore.preferences)
}
