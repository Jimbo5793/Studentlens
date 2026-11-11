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
}
