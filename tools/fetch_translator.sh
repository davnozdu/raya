#!/bin/sh
# Downloads llama.cpp (MIT, https://github.com/ggml-org/llama.cpp) built by its authors for the neural unit of Snapdragon: the engine of the translator.
# It cannot be built here: the part that runs on the unit needs the closed Hexagon SDK.
set -eu
cd "$(dirname "$0")/.."
BUILD=b13729
SHA256=42f58a58e5f1697ccfea7f03b027c0e29063ea92f18a3391e712b8495410fe4a
OUT=$PWD/native-libs/translator
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
curl -fsSL --retry 3 -o "$TMP/engine.tar.gz" "https://github.com/ggml-org/llama.cpp/releases/download/$BUILD/llama-$BUILD-bin-android-arm64-snapdragon.tar.gz"
echo "$SHA256  $TMP/engine.tar.gz" | shasum -a 256 -c -
tar -xzf "$TMP/engine.tar.gz" -C "$TMP"
mkdir -p "$OUT/arm64-v8a" "$OUT-include"
# v81 is the unit of Snapdragon 8 Elite Gen 5; phones with another one translate on the processor.
for lib in llama ggml ggml-base ggml-cpu ggml-rpc ggml-opencl ggml-hexagon ggml-htp-v81; do cp "$TMP/llama-$BUILD/lib/lib$lib.so" "$OUT/arm64-v8a/"; done
cp "$TMP/llama-$BUILD"/include/*.h "$OUT-include/"
