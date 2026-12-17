plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.bodle.voice"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.bodle.voice"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.1"

        // sherpa-onnx AAR ships several ABIs; phones are arm64-v8a.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // Model files must stay uncompressed so the native code can read
    // them straight from the APK assets.
    androidResources {
        noCompress += listOf("onnx", "wav", "txt")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.0.21")
}
