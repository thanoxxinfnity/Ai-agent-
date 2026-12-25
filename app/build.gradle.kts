plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.aura.agent"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.aura.agent"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        versionName = "1.0.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
    }

    signingConfigs {
        create("release") {
            // A public release is signed with a private key that only CI has (GitHub secrets AURA_KEYSTORE_B64, AURA_KEYSTORE_PASS,
            // AURA_KEY_ALIAS, AURA_KEY_PASS). Without them the build uses the shared development key kept in the repository.
            storeFile = file(System.getenv("AURA_KEYSTORE_FILE") ?: "aura-release.jks")
            storePassword = System.getenv("AURA_KEYSTORE_PASS") ?: "aura-release"
            keyAlias = System.getenv("AURA_KEY_ALIAS") ?: "aura"
            keyPassword = System.getenv("AURA_KEY_PASS") ?: "aura-release"
        }
    }

    buildTypes {
        release {
            // leaves out unused library code and resources; the rules are in proguard-rules.pro
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    testOptions { unitTests { isIncludeAndroidResources = true; isReturnDefaultValues = true; all { it.setForkEvery(1); it.environment("AURA_OBSCURA_URL", "http://127.0.0.1:9/none"); it.jvmArgs("--add-opens=java.base/java.io=ALL-UNNAMED") } } }
}

/** The game player template (module gameplayer) travels inside Aura as assets/gameplayer/template.apk (GameApk.kt). */
abstract class CopyGamePlayer : DefaultTask() {
    @get:InputFile abstract val apk: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @TaskAction fun copy() {
        val dir = outputDir.get().asFile.resolve("gameplayer").also { it.mkdirs() }
        apk.get().asFile.copyTo(dir.resolve("template.apk"), overwrite = true)
    }
}
val copyGamePlayer = tasks.register<CopyGamePlayer>("copyGamePlayer") {
    dependsOn(":gameplayer:assembleRelease")
    apk.set(project(":gameplayer").layout.buildDirectory.file("outputs/apk/release/gameplayer-release-unsigned.apk"))
}
androidComponents {
    onVariants { variant -> variant.sources.assets?.addGeneratedSourceDirectory(copyGamePlayer, CopyGamePlayer::outputDir) }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    // play-services brings a very old fragment library; the activity result APIs need a current one
    implementation("androidx.fragment:fragment:1.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.3")
    implementation("androidx.lifecycle:lifecycle-process:2.8.3")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.17.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.android.tools.build:apksig:8.5.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
