plugins {
    alias(libs.plugins.photx.android.feature)
}

android {
    namespace = "com.example.photx.feature.auth"
}

dependencies {
    implementation(projects.core.ui)
}
