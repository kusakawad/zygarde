plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "ai.muse.sociallite"
    compileSdk = 35
    defaultConfig {
        applicationId = "ai.muse.sociallite"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    // 複数プロファイル（ACCOUNTS.md）: ProfileStore / WebViewCompat.setProfile
    implementation("androidx.webkit:webkit:1.12.1")
}
