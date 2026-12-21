// A tiny app that plays one HTML game full screen. It is never published by itself: Aura keeps the built (unsigned) APK in its
// assets and, on the phone, puts the user's game into it, gives it its own name and package, and signs it (GameApk.kt).
plugins { id("com.android.application") }

android {
    namespace = "com.aura.gameplayer"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.aura.gameplayer.template"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
