// AGP 9 compiles Kotlin itself ("built-in Kotlin"), so no separate Kotlin plugin is needed.
plugins {
    id("com.android.application")
}

android {
    namespace = "com.jim.studentlens"
    compileSdk = 36

    defaultConfig {
        // Unchanged from the single-module app, so students enrolled before the
        // restructure are still there after updating.
        applicationId = "com.jim.studentlens"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.2"

        // 64-bit ARM only: the offline speech model (whisper module) is built for it, and
        // every phone able to drive the glasses has it. Keeps the APK from carrying
        // four copies of every native library.
        ndk { abiFilters += "arm64-v8a" }
    }

    // JVM tests may create Android classes such as Rect without running Android
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // .tflite model files (they come from core) must stay uncompressed so
    // TensorFlow Lite can memory-map them.
    androidResources {
        noCompress += listOf("tflite", "task")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":whisper"))

    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-ktx:1.8.1")

    // CameraX: camera access (camera2), lifecycle handling, and the PreviewView widget.
    // Only the phone uses it: the glasses show no preview (see glasses-app).
    val cameraxVersion = "1.6.2"
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    // The Rokid glasses' USB camera: Samsung does not offer it through the camera
    // system, and it needs isochronous USB transfers, so libusb/libuvc read it.
    implementation("com.herohan:UVCAndroid:1.0.13")

    // Hand tracking for gestures: Google MediaPipe's hand landmarker (an existing
    // model, assets/hand_landmarker.task); the gestures themselves are our own rules.
    implementation("com.google.mediapipe:tasks-vision:0.10.35")

    // Offline translation English / Russian / Chinese (models downloaded once, then on-device)
    implementation("com.google.mlkit:translate:17.0.3")

    // Plain JVM tests (src/test) for code that needs no Android, e.g. the log files
    testImplementation("junit:junit:4.13.2")
}
