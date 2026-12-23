#!/usr/bin/env bash
# Usage: build_openssl.sh <host|arm64-v8a|armeabi-v7a|x86_64> <prefix>
set -euo pipefail

ABI="$1"
PREFIX="$2"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/third_party/openssl"
API=24
OPENSSL_VERSION=3.0.15

if [[ -f "$PREFIX/lib/libcrypto.a" && -f "$PREFIX/lib/libssl.a" ]]; then
    exit 0
fi

if [[ ! -f "$SRC/Configure" ]]; then
    mkdir -p "$SRC"
    curl -fL "https://github.com/openssl/openssl/releases/download/openssl-$OPENSSL_VERSION/openssl-$OPENSSL_VERSION.tar.gz" \
        | tar -xz --strip-components=1 -C "$SRC"
fi

BUILD="$PREFIX-build"
rm -rf "$BUILD" && mkdir -p "$BUILD" && cd "$BUILD"

OPTS=(no-shared no-tests no-engine no-dso no-ui-console --libdir=lib "--prefix=$PREFIX")

case "$ABI" in
    host)        TARGET=linux-x86_64 ;;
    arm64-v8a)   TARGET=android-arm64 ;;
    armeabi-v7a) TARGET=android-arm ;;
    x86_64)      TARGET=android-x86_64 ;;
    *) echo "unknown abi $ABI" >&2; exit 1 ;;
esac

if [[ "$ABI" != host ]]; then
    : "${ANDROID_NDK_ROOT:?ANDROID_NDK_ROOT not set}"
    export PATH="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH"
    OPTS+=("-D__ANDROID_API__=$API")
fi

perl "$SRC/Configure" "$TARGET" "${OPTS[@]}" >/dev/null
make -j"$(nproc)" build_libs >/dev/null
make install_dev >/dev/null
