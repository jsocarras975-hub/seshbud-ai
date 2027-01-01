plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val seshBudApiBaseUrl = providers.gradleProperty("SESHBUD_API_BASE_URL").orElse("https://seshbud-api.vercel.app").get()

android {
    namespace = "com.seshbud.ai"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.seshbud.ai"
        minSdk = 26
        targetSdk = 35
        versionCode = 37
        versionName = "3.0.1"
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
            // Never sign debuggable builds with the permanent release keystore.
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
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // 2.0.0: biometric/PIN app lock (MainActivity is a FragmentActivity).
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    // 2.7.0 Stage A: ViewModel + StateFlow architecture layer.
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    // 2.7.0 Stage A: Room local-first store (offline dose queue,
    // cure logs, gallery metadata cache), account-scoped.
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    // 2.7.0 Stage A: passkeys via Credential Manager. Gated honestly
    // in the UI until the server + domain verification are live.
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    // 2.8.0 Stage B chunk 3: Glance home-screen widgets (the placed
    // Quick Log widget keeps its QuickLogWidgetProvider component;
    // it becomes a GlanceAppWidgetReceiver) + Wear OS Data Layer
    // phone side (watch talks to phone only, never to the API).
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.1")
    // 2.9.0 Stage C: QR decode from snapped/picked photos (pure
    // Java, offline, no Play services / live-preview stack).
    implementation("com.google.zxing:core:3.5.3")
    // 2.9.0 Stage C: installs the hand-written baseline profile
    // rules in src/main/baseline-prof.txt (see that file for what
    // a generated profile still needs).
    implementation("androidx.profileinstaller:profileinstaller:1.4.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
