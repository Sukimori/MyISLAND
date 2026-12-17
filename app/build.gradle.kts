plugins {
    id("com.android.application")
    // AGP 9 sudah membawa Kotlin bawaan, jadi plugin kotlin.android tidak dipakai lagi.
}

android {
    namespace = "com.skmri.pula"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.skmri.pula"
        minSdk = 26
        targetSdk = 33   // sengaja 33: menghindari aturan foregroundServiceType Android 14
        versionCode = 1
        versionName = "0.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
// Sengaja tanpa dependency: semua pakai API Android bawaan.
