plugins {
    id("com.android.application") // brings Kotlin with it
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.domuxel"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "app.domuxel"
        minSdk = 30
        targetSdk = 36
        versionCode = 3
        versionName = "0.3.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        // Public development key: it only lets test builds update each other.
        // A store release needs a private key, kept out of this repository.
        create("dev") {
            storeFile = rootProject.file("dev.keystore")
            storePassword = "domuxel-dev"
            keyAlias = "dev"
            keyPassword = "domuxel-dev"
        }
    }
    buildTypes {
        debug { ndk { abiFilters += "x86_64" } } // for the emulator
        release {
            signingConfig = signingConfigs.getByName("dev")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "rules.pro")
        }
        // Same code as the release, but runs on the emulator: this is what CI tests.
        create("rehearsal") {
            initWith(getByName("release"))
            ndk { abiFilters += "x86_64" }
            matchingFallbacks += "release"
        }
    }
    buildFeatures { compose = true }
    androidResources { noCompress += "tflite" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Written by android/build-rust.sh
    sourceSets["main"].kotlin.directories.add("src/main/generated")
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("com.google.ar:core:1.58.0")
    implementation("com.google.ai.edge.litert:litert:2.5.0")
    implementation("net.java.dev.jna:jna:5.19.1@aar") // used by the UniFFI bindings
}
