plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.municipalpipeline"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.municipalpipeline"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86_64")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    // 9.7.0 仍包含 x86/x86_64 so，便于 Windows x86 模拟器原生运行
    implementation("com.amap.api:3dmap:9.7.0")
}
