plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appVersion = (project.findProperty("appVersion") as String?) ?: "0.1.0"
val appCode = (project.findProperty("appCode") as String?)?.toIntOrNull() ?: 1
// The Google Play build (an app bundle): the natural voice goes into an install-time asset pack (the app itself may be 200 MB at most), no
// chat model is built in (the first start offers a download), and the uncensored models are not listed.
val playBundle = project.hasProperty("playBundle")

android {
    namespace = "tech.scorpionai.phone"
    compileSdk = 37

    defaultConfig {
        applicationId = "tech.scorpionai.phone"
        minSdk = 26
        targetSdk = 36
        versionCode = appCode
        versionName = appVersion
        // The phones this is for (Snapdragon and the like) are all 64-bit ARM; the model engine ships one library per kind.
        ndk { abiFilters += listOf("arm64-v8a") }
        buildConfigField("boolean", "STORE", playBundle.toString())
    }

    buildFeatures { buildConfig = true }

    // The key that signs the upload to Google Play (given by the build's environment, never kept in the repository).
    val keystorePath = System.getenv("ANDROID_KEYSTORE_FILE")
    if (!keystorePath.isNullOrBlank() && file(keystorePath).exists()) {
        signingConfigs {
            create("upload") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }
    if (playBundle) assetPacks += listOf(":voicepack", ":modelpack")

    buildTypes {
        // The key of the Google Play upload signs this one too, when the build has it: a new version then installs over the one before it, and
        // chats and models stay. (Without it every build computer makes a key of its own, and the old version has to be removed first.)
        debug {
            signingConfigs.findByName("upload")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("upload")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // The engine's native libraries are loaded by name, so they must be unpacked on the phone.
        jniLibs.useLegacyPackaging = true
        // The model engine and the natural voice's engine each bring the same C++ runtime.
        jniLibs.pickFirsts += "**/libc++_shared.so"
    }

    androidResources {
        // The model that comes with the app is stored as it is (it is already packed tight), which also makes it quick to copy out.
        noCompress += listOf("gguf", "onnx", "bin")
    }
}

dependencies {
    // llama.cpp for Android (Kotlin bindings): runs GGUF models on the phone itself.
    implementation("com.llamatik:core:2.6.0")

    // Face tracking: the camera (CameraX, which needs an activity that is a lifecycle owner) and the phone-side face detector (ML Kit, model inside the app).
    implementation("androidx.activity:activity:1.12.3")
    implementation("androidx.camera:camera-core:1.6.1")
    implementation("androidx.camera:camera-camera2:1.6.1")
    implementation("androidx.camera:camera-lifecycle:1.6.1")
    implementation("com.google.mlkit:face-detection:16.1.7")

    // The natural voice: sherpa-onnx (fetched by the build into app/libs, see .github/workflows/android.yml) and the unpacker of its model download.
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.3.aar"))
    implementation("org.apache.commons:commons-compress:1.28.0")

    // Google Play Billing: the one-time purchase that unlocks the other models (used only in the Google Play build).
    implementation("com.android.billingclient:billing:8.0.0")

    // Google Play Asset Delivery: reads the built-in model that Google Play downloads after the install (Google Play build).
    implementation("com.google.android.play:asset-delivery:2.3.0")

    // Reads the text of a PDF.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Hands the camera app a place for a photo (FileProvider).
    implementation("androidx.core:core:1.16.0")

    // The tests of the spoken text (gradle testDebugUnitTest).
    testImplementation("junit:junit:4.13.2")
}
