plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 2.8.0 Stage B chunk 3: Wear OS companion. Same applicationId as
// the phone app (wear form factor of the same listing). The watch
// holds no auth token and never calls the API: dose taps go to the
// phone over the Wearable Data Layer and queue/sync there.
android {
    namespace = "com.seshbud.ai.wear"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.seshbud.ai"
        minSdk = 30
        targetSdk = 35
        // Kept in step with the phone app; coordinator bumps both.
        versionCode = 37
        versionName = "3.0.1"
    }
    buildFeatures { compose = true }
    // Same signing contract as the phone app: CI injects the
    // dedicated SeshBud keystore; without it, debug key fallback
    // (those builds will not install over a properly signed one).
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
            // Never sign debuggable builds with the release keystore.
        }
        release {
            if (!System.getenv("SESHBUD_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("seshbud")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro")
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
    implementation("androidx.wear.compose:compose-material3:1.5.0")
    implementation("androidx.wear.compose:compose-foundation:1.5.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.1")
    // Data Layer sync with the phone (messages + sesh-status item).
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    // Watch-face complication (sesh status / elapsed).
    implementation("androidx.wear.watchface:watchface-complications-data:1.2.1")
    implementation("androidx.wear.watchface:watchface-complications-data-source-ktx:1.2.1")
    testImplementation("junit:junit:4.13.2")
}
