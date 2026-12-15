pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "StudentLens"

// core:        recognition logic, matching rules and interfaces – no screens
// phone-app:   the app: enrolment, recognition, phone cameras and the tethered Rokid glasses
// glasses-app: placeholder for glasses that run their own Android (not used with Rokid)
// whisper:     offline speech recognition (whisper.cpp, native) and its test bench (whisper/bench)
// translation: live translation – microphone to subtitles, independent of everything else
include(":core", ":phone-app", ":glasses-app", ":whisper", ":translation")
