# Test bench for live translation's hearing step, run on the Mac:
# the same speech_engine.cpp and whisper.cpp as the app, on recorded clips.
#   ./run.sh            (builds, then runs on clips/ with models/)
cmake_minimum_required(VERSION 3.22.1)
project(speech_bench C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_BUILD_TYPE Release)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_METAL OFF CACHE BOOL "" FORCE)   # CPU only, like the phone
set(GGML_BLAS OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)

add_subdirectory(../src/main/cpp/whisper.cpp whisper)
add_executable(bench bench.cpp ../src/main/cpp/speech_engine.cpp)
target_include_directories(bench PRIVATE ../src/main/cpp)
target_link_libraries(bench PRIVATE whisper)
