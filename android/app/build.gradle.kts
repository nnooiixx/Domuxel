plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.domuxel"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.domuxel"
        minSdk = 30
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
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
        release { signingConfig = signingConfigs.getByName("dev") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // Written by android/build-rust.sh
    sourceSets["main"].kotlin.srcDir("src/main/generated")
}

dependencies {
    implementation("com.google.ar:core:1.47.0")
    implementation("net.java.dev.jna:jna:5.17.0@aar") // used by the UniFFI bindings
}
