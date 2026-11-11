// AGP 9 compiles Kotlin itself ("built-in Kotlin"), so no separate Kotlin plugin is needed.
plugins {
    id("com.android.application")
}

android {
    namespace = "com.jim.studentlens.glasses"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.jim.studentlens.glasses"
        minSdk = 26 // the glasses run Android 9 (API 28)
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        noCompress += "tflite"
    }
}

dependencies {
    implementation(project(":core"))
    implementation("androidx.core:core-ktx:1.16.0")
}
