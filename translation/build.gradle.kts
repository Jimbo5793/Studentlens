// Live translation as its own module: microphone -> pieces of speech -> Whisper
// (language + text) -> ML Kit translation -> events. No screens, no glasses, no
// face recognition: the app shows the events (see phone-app TranslationFeature).
plugins {
    id("com.android.library")
}

android {
    namespace = "com.jim.studentlens.translation"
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
    // api: the app uses WhisperModel (download) from it too
    api(project(":whisper"))

    // Offline translation English / Russian / Chinese (models downloaded once, then on-device)
    implementation("com.google.mlkit:translate:17.0.3")

    testImplementation("junit:junit:4.13.2")
}
