#!/bin/sh
# Compile libllama-jni.so pour le Pixel (arm64-v8a) et l'émulateur (x86_64), puis copie dans jniLibs.
# Usage : native/llama/build.sh [abi…]   (source : /data/src/llama.cpp, a97cce8 du 27/09/2026)
set -e
HERE=$(cd "$(dirname "$0")" && pwd); APP=$HERE/../../app/src/main/jniLibs
NDK=/opt/android-sdk/ndk/29.0.14206865; CMAKE=/opt/android-sdk/cmake/3.31.6/bin/cmake
SRC=${LLAMA_SRC:-/data/src/llama.cpp}
for ABI in ${@:-arm64-v8a x86_64}; do
  # Pixel 9 (Tensor G4, Armv9.2) : produits scalaires int8 (dotprod, i8mm) pour les modèles quantifiés.
  case $ABI in arm64-v8a) EXTRA="-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+i8mm+fp16" ;; x86_64) EXTRA="-DGGML_AVX2=OFF -DGGML_FMA=OFF -DGGML_F16C=OFF" ;; esac
  B=/data/build/llama-$ABI; mkdir -p /data/build
  $CMAKE -S "$HERE" -B "$B" -G Ninja -DCMAKE_MAKE_PROGRAM=/opt/android-sdk/cmake/3.31.6/bin/ninja \
    -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-29 \
    -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DLLAMA_SRC="$SRC" $EXTRA > "$B.log" 2>&1 || { tail -30 "$B.log"; exit 1; }
  $CMAKE --build "$B" --target llama-jni -j12 >> "$B.log" 2>&1 || { grep -m10 -E "error|Error" "$B.log"; exit 1; }
  mkdir -p "$APP/$ABI" && cp "$B/libllama-jni.so" "$APP/$ABI/"
  ls -la "$APP/$ABI/libllama-jni.so"
done
