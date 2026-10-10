#!/bin/sh
# Compile libbergamot-jni.so pour le Pixel (arm64-v8a) et l'émulateur (x86_64), puis copie dans jniLibs.
# Usage : native/bergamot/build.sh [abi…]   (source : /data/src/moz-translations/inference)
set -e
HERE=$(cd "$(dirname "$0")" && pwd); APP=$HERE/../../app/src/main/jniLibs
NDK=/opt/android-sdk/ndk/29.0.14206865; CMAKE=/opt/android-sdk/cmake/3.31.6/bin/cmake
SRC=${BERGAMOT_SRC:-/data/src/moz-translations/inference}
BERGAMOT_SRC=$SRC "$HERE/patches.sh"
for ABI in ${@:-arm64-v8a x86_64}; do
  # arm64 : GEMM par ruy (ARM). x86_64 (émulateur seulement) : sans MKL, Marian n'a de GEMM float
  # que dans les sources « compatibles WASM » (sgemm onnxjs) ; plus lent, mais suffisant pour tester.
  case $ABI in arm64-v8a) ARCH=armv8-a; EXTRA= ;; x86_64) ARCH=x86-64-v2; EXTRA=-DUSE_WASM_COMPATIBLE_SOURCE=ON ;; esac
  B=/data/build/bergamot-$ABI; mkdir -p /data/build
  $CMAKE -S "$HERE" -B "$B" -G Ninja -DCMAKE_MAKE_PROGRAM=/opt/android-sdk/cmake/3.31.6/bin/ninja \
    -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-29 \
    -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DBUILD_ARCH=$ARCH -DBERGAMOT_SRC="$SRC" \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 $EXTRA > "$B.log" 2>&1 || { tail -30 "$B.log"; exit 1; }
  $CMAKE --build "$B" --target bergamot-jni -j12 >> "$B.log" 2>&1 || { grep -m10 -E "error|Error" "$B.log"; exit 1; }
  mkdir -p "$APP/$ABI" && cp "$B/libbergamot-jni.so" "$APP/$ABI/"
  ls -la "$APP/$ABI/libbergamot-jni.so"
done
