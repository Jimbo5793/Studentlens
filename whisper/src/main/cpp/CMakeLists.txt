# Offline speech recognition: whisper.cpp (git submodule, pinned to v1.9.6) built
# for the phone's CPU, plus a small JNI bridge (whisper_jni.cpp).
cmake_minimum_required(VERSION 3.22.1)
project(whisper_jni C CXX)

set(CMAKE_CXX_STANDARD 17)

# Whisper is unusably slow without optimisation (measured: a 3-second sentence
# took over 30 s), so it is always optimised, also in the app's debug build.
# The Android toolchain sets its own per-build-type flags as normal variables,
# which hide cache entries, so the options are added directly as well.
foreach(lang C CXX)
    set(CMAKE_${lang}_FLAGS_DEBUG "-O3 -DNDEBUG")
    set(CMAKE_${lang}_FLAGS_RELEASE "-O3 -DNDEBUG")
endforeach()
add_compile_options(-O3 -DNDEBUG)

# Static libraries linked into one .so; no tests, examples or tools
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
# Cross-compiling: no "-march=native"; ggml's own thread pool instead of OpenMP (no extra libomp.so)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
# Half-precision and dot-product instructions: every 64-bit ARM phone from about 2018 on has them
set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)

add_subdirectory(whisper.cpp)

# speech_engine.cpp is shared with the test bench (../../../bench), so the bench measures this exact code
add_library(whisper_jni SHARED whisper_jni.cpp speech_engine.cpp)
target_link_libraries(whisper_jni PRIVATE whisper log android)
target_link_options(whisper_jni PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
