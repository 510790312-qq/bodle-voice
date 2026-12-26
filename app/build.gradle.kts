plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.bodle.voice"
    compileSdk = 35

    defaultConfig {
        applicationId = "x.yy.py"
        minSdk = 26
        targetSdk = 34
        versionCode = 21
        versionName = "1.1.21"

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
            buildConfigField("Boolean", "MINI", "false")
        }
        create("lite") {
            dimension = "package"
            buildConfigField("Boolean", "LITE", "true")
            buildConfigField("Boolean", "MINI", "false")
        }
        // Mini (v1.3.14): like lite, plus no native libraries in the
        // APK (sherpa-onnx .so ~28MB downloaded once on first use),
        // so update packages stay a few MB. Links the patched AAR
        // whose classes do not loadLibrary() by name; EngineLibs
        // loads the downloaded .so files by absolute path instead.
        create("mini") {
            dimension = "package"
            buildConfigField("Boolean", "LITE", "true")
            buildConfigField("Boolean", "MINI", "true")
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
        noCompress += listOf("onnx", "wav")
        // Built-in voices removed v1.3.11: reference WAVs never ship.
        ignoreAssetsPattern = "reference*"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

// Mini must not bundle the sherpa-onnx native libraries; they are
// downloaded once on first use (see EngineLibs). The small
// libandroidx.graphics.path.so stays.
androidComponents {
    // ORT native libs never ship: core comes from sherpa, the
    // 111KB JNI lib downloads with the Japanese model pack.
    onVariants(selector().all()) { variant ->
        variant.packaging.jniLibs.excludes.addAll(
            listOf("lib/**/libonnxruntime4j_jni.so")
        )
    }
    onVariants(selector().withFlavor("package" to "mini")) { variant ->
        variant.packaging.jniLibs.excludes.addAll(
            listOf(
                "lib/**/libonnxruntime.so",
                "lib/**/libsherpa-onnx-jni.so",
                "lib/**/libsherpa-onnx-c-api.so",
                "lib/**/libsherpa-onnx-cxx-api.so",
            )
        )
    }
}

dependencies {
    add("fullImplementation", files("libs/sherpa-onnx-2.0.4.aar"))
    add("liteImplementation", files("libs/sherpa-onnx-2.0.4.aar"))
    add("miniImplementation", files("libs/sherpa-onnx-2.0.4-noload.aar"))
    implementation(files("libs/jump3r-1.0.5.jar"))
    // GPT-SoVITS Japanese clone (v1.1.5): ORT Java API from a
    // patched onnxruntime-android 1.28.0 AAR (loadLibrary
    // neutralized, no .so in any APK). libonnxruntime4j_jni.so
    // (111KB) downloads with the ja-model pack and binds to the
    // sherpa-bundled libonnxruntime.so (1.28.2, same SONAME).
    implementation(files("libs/onnxruntime-android-1.28.0-noload.aar"))
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.2.21")
    implementation("androidx.activity:activity:1.10.1")
    implementation("androidx.compose.ui:ui:1.9.4")
    implementation("androidx.compose.ui:ui-graphics:1.9.4")
    implementation("androidx.compose.foundation:foundation:1.9.4")
    implementation("androidx.compose.animation:animation:1.9.4")
    implementation("io.github.kyant0:backdrop:1.0.0")
}
