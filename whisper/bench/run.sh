#!/bin/sh
# Builds the bench (first time: a minute or two) and runs it.
#   ./run.sh [base|small] [en,ru,zh] [detector window: 0 = 30 s, 256, 512, ...] [compare]
set -e
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}/cmake/3.22.1/bin"
MODEL="${1:-base}"
LANGS="${2:-en,ru,zh}"
mkdir -p models
FILE="models/ggml-$MODEL-q5_1.bin"
[ -f "$FILE" ] || curl -L --fail -o "$FILE" "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-$MODEL-q5_1.bin"
"$SDK/cmake" -S . -B build -G Ninja -DCMAKE_MAKE_PROGRAM="$SDK/ninja" > /dev/null
"$SDK/ninja" -C build bench > /dev/null
./build/bench "$FILE" clips "$LANGS" 8 "${3:-0}" "${4:-}"
