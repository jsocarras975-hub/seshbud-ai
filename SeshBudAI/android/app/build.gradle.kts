plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val seshBudApiBaseUrl = providers.gradleProperty("SESHBUD_API_BASE_URL").orElse("https://YOUR_API_HOST").get()

android {
    namespace = "com.seshbud.ai"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.seshbud.ai"
        minSdk = 26
        targetSdk = 35
        versionCode = 23
        versionName = "2.0.3"
        buildConfigField("String", "SESHBUD_API_BASE_URL", "\"$seshBudApiBaseUrl\"")
    }
    buildFeatures { compose = true; buildConfig = true }
    // 2.0.1: permanent signing key. CI injects the dedicated SeshBud
    // keystore via repo secrets (SESHBUD_KEYSTORE_BASE64 etc.) so every
    // APK installs over the last. Without the env vars (local dev, forks,
    // PRs) Gradle falls back to the ephemeral debug key — those APKs will
    // NOT install over a properly signed build. Never commit the keystore.
    signingConfigs {
        create("seshbud") {
            val ksPath = System.getenv("SESHBUD_KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("SESHBUD_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SESHBUD_KEY_ALIAS") ?: "seshbud"
                keyPassword = System.getenv("SESHBUD_KEY_PASSWORD")
                    ?: System.getenv("SESHBUD_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        debug {
            if (!System.getenv("SESHBUD_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("seshbud")
            }
        }
        release {
            if (!System.getenv("SESHBUD_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("seshbud")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // 2.0.0: biometric/PIN app lock (MainActivity is a FragmentActivity).
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
