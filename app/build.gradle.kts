plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.davnozdu.openvision"
    compileSdk = 37
    ndkVersion = "29.0.14206865"
    buildFeatures { buildConfig = true; compose = true }

    defaultConfig {
        applicationId = "com.davnozdu.openvision"
        minSdk = 31
        targetSdk = 36
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.2.0-beta ($versionCode)"
        ndk { abiFilters += "arm64-v8a" }
        // Change together with tools/models.sha256: the models are unpacked again.
        buildConfigField("String", "MODELS_VERSION", "\"1\"")
        manifestPlaceholders["mwdat_application_id"] = "0"
        manifestPlaceholders["mwdat_client_token"] = "0"
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    // One key for every build, or a new version could not be installed over the old one.
    val store = System.getenv("KEYSTORE_FILE")
    if (store != null) signingConfigs.create("own") {
        storeFile = file(store)
        storePassword = System.getenv("KEYSTORE_PASSWORD")
        keyAlias = "openvision"
        keyPassword = System.getenv("KEYSTORE_PASSWORD")
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (store != null) signingConfig = signingConfigs.getByName("own")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // From tools/fetch_translator.sh
    sourceSets["main"].jniLibs.srcDir("../native-libs/translator")
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        jniLibs {
            // The neural unit reads its part of the engine from a file, not out of the APK.
            useLegacyPackaging = true
            // It is not for the phone's processor, and its strip does not know it.
            keepDebugSymbols += "**/libggml-htp-*.so"
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.video)
    implementation(libs.androidx.camera.view)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.onnxruntime)
    implementation(libs.readability)
    implementation(libs.jsoup)
    implementation(libs.mwdat.core)
    implementation(libs.mwdat.camera)
    implementation(libs.mwdat.motion)
    implementation(libs.mwdat.inputs)
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
