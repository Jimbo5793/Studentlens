// AGP 9 compiles Kotlin itself ("built-in Kotlin"), so no separate Kotlin plugin is needed.
plugins {
    id("com.android.library")
}

/*
 * Shared by phone-app and glasses-app: recognition logic, matching rules and
 * the interfaces (CameraSource, FaceMatcher, Display, GlassesLink).
 * No activities, layouts or views live here.
 */
android {
    namespace = "com.jim.studentlens.core"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        // Tests in src/androidTest run on a phone (they need real Android classes such as
        // Rect and Bitmap). They install as a separate test app, so the real app's data is untouched.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The model must stay uncompressed so TensorFlow Lite can memory-map it (also in the test app)
    androidResources {
        noCompress += "tflite"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")

    // ML Kit face detection, BUNDLED variant: the model ships inside the APK,
    // so it works without Google Play services (required for the Rokid glasses).
    implementation("com.google.mlkit:face-detection:16.1.7")

    // TensorFlow Lite runtime (standalone, CPU) to run MobileFaceNet
    implementation("org.tensorflow:tensorflow-lite:2.17.0")

    // Plain JVM tests (src/test) for rules that need no Android
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
