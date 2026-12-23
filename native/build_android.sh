#!/usr/bin/env bash
# Cross-compile the hdc client for Android and drop it into app/src/main/jniLibs as libhdc.so.
# Usage: native/build_android.sh [abi...]   (default: arm64-v8a armeabi-v7a)
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_NDK_ROOT="${ANDROID_NDK_ROOT:-$(ls -d "$SDK"/ndk/* | sort -V | tail -1)}"
API=24
ABIS=("$@")
[[ ${#ABIS[@]} -eq 0 ]] && ABIS=(arm64-v8a armeabi-v7a)

STRIP="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"

for ABI in "${ABIS[@]}"; do
    echo "==> $ABI"
    OUT="$HERE/out/$ABI"
    "$HERE/build_openssl.sh" "$ABI" "$OUT/openssl"
    cmake -S "$HERE" -B "$OUT/build" -G Ninja \
        -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI="$ABI" -DANDROID_PLATFORM="android-$API" -DANDROID_STL=c++_static \
        -DCMAKE_BUILD_TYPE=Release -DOPENSSL_PREFIX="$OUT/openssl" >/dev/null
    ninja -C "$OUT/build" hdc hap-sign-tool
    DEST="$ROOT/app/src/main/jniLibs/$ABI"
    mkdir -p "$DEST"
    "$STRIP" -o "$DEST/libhdc.so" "$OUT/build/hdc"
    "$STRIP" -o "$DEST/libhapsign.so" "$OUT/build/hap-sign-tool"
    ls -la "$DEST"
done
