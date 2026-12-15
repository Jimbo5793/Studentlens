// Offline speech recognition (whisper.cpp, built from source with the NDK).
// Kept in its own module so the native build only touches this part of the app.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.jim.studentlens.whisper"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 26
        // Only 64-bit ARM: every phone that drives the glasses has it, and each
        // extra ABI would add a full native build and several MB to the APK.
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
