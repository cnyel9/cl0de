#!/usr/bin/env bash
# libtermux.so (the PTY JNI from termux-app, see NOTICE.md) for 64-bit phones into jniLibs.
# 32-bit ones get none: the terminal is guarded by localSupported there, like proot.
set -euo pipefail
cd "$(dirname "$0")"
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}"
test -d "$NDK" || { echo "no Android NDK"; exit 1; }
mkdir -p ../../app/src/main/jniLibs/arm64-v8a
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang" \
  -shared -fPIC -O2 -Wl,-z,max-page-size=16384 \
  -o ../../app/src/main/jniLibs/arm64-v8a/libtermux.so termux.c
