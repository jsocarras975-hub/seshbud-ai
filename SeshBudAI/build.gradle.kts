plugins {
    id("com.android.application") version "8.9.1" apply false
    id("org.jetbrains.kotlin.android") version "2.1.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.10" apply false
    // 2.7.0 Stage A: KSP for the Room compiler (matches Kotlin 2.1.10).
    id("com.google.devtools.ksp") version "2.1.10-1.0.29" apply false
}
