// AGP 9 compiles Kotlin itself ("built-in Kotlin"), so no separate Kotlin plugin is needed.
plugins {
    id("com.android.application")
}

android {
    namespace = "com.jim.studentlens"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.jim.studentlens"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // .tflite model files must stay uncompressed so TensorFlow Lite can memory-map them.
    androidResources {
        noCompress += "tflite"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-ktx:1.8.1")

    // CameraX: camera access (camera2), lifecycle handling, and the PreviewView widget
    val cameraxVersion = "1.6.2"
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    // ML Kit face detection, BUNDLED variant: the model ships inside the APK,
    // so it works without Google Play services (required for the Rokid glasses).
    implementation("com.google.mlkit:face-detection:16.1.7")

    // TensorFlow Lite runtime (standalone, CPU) to run MobileFaceNet
    implementation("org.tensorflow:tensorflow-lite:2.17.0")
}
