plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.photometadatacleaner"
    compileSdk = 36 // c2pa-release.aar 0.1.2 requires compileSdk 36

    defaultConfig {
        applicationId = "com.example.photometadatacleaner"
        minSdk = 28 // c2pa-android (c2pa-rs) requires API 28+
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        // Android phones: arm64 + legacy 32-bit ARM. Excludes x86 emulator ABIs
        // to avoid shipping ~50 MB of unused native C2PA libraries.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    // Official Content Authenticity Initiative Android bindings (wraps c2pa-rs).
    // CI downloads the pinned AAR into app/libs/c2pa-release.aar before building.
    // For local builds see README.md ("Menyiapkan library C2PA").
    implementation(files("libs/c2pa-release.aar"))
}
