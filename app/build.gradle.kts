plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.bodle.voice"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bodle.voice"
        minSdk = 26
        targetSdk = 34
        versionCode = 37
        versionName = "1.3.13"

        // sherpa-onnx AAR ships several ABIs; phones are arm64-v8a.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS") ?: "bodle"
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    // Dual package (v1.3.11): full bundles the ~176MB ZipVoice model in
    // assets; lite excludes the .onnx files (~20MB APK) and downloads the
    // model once on first generation into filesDir/model. Same
    // applicationId/signing/version, so the two install over each other.
    flavorDimensions += "package"
    productFlavors {
        create("full") {
            dimension = "package"
            buildConfigField("Boolean", "LITE", "false")
        }
        create("lite") {
            dimension = "package"
            buildConfigField("Boolean", "LITE", "true")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (!System.getenv("KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    lint {
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Model files must stay uncompressed so the native code can read
    // them straight from the APK assets.
    androidResources {
        noCompress += listOf("onnx", "wav", "txt")
        // Built-in voices removed v1.3.11: reference WAVs never ship.
        ignoreAssetsPattern = "reference*.wav:reference*.wav.b64"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))
    implementation(files("libs/jump3r-1.0.5.jar"))
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.2.21")
    implementation("androidx.activity:activity:1.10.1")
    implementation("androidx.compose.ui:ui:1.9.4")
    implementation("androidx.compose.ui:ui-graphics:1.9.4")
    implementation("androidx.compose.foundation:foundation:1.9.4")
    implementation("androidx.compose.animation:animation:1.9.4")
    implementation("io.github.kyant0:backdrop:1.0.0")
}
