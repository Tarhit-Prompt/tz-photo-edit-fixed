#!/usr/bin/env bash
set -euo pipefail

# Builds arm64-v8a and armeabi-v7a libvtracer_jni.so into app/src/main/jniLibs/
# Prerequisites:
#   1. Rust stable toolchain (rustup)
#   2. rustup target add aarch64-linux-android armv7-linux-androideabi
#   3. cargo install cargo-ndk
#   4. ANDROID_NDK_HOME pointing to installed Android NDK (r26+)

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT_DIR="${SCRIPT_DIR}/../jniLibs"

cd "${SCRIPT_DIR}"
mkdir -p "${OUT_DIR}"

cargo ndk \
  -t arm64-v8a \
  -t armeabi-v7a \
  -o "${OUT_DIR}" \
  build --release -p vtracer_jni

echo "Built libvtracer_jni.so into ${OUT_DIR}:"
ls -lh "${OUT_DIR}/arm64-v8a/libvtracer_jni.so" "${OUT_DIR}/armeabi-v7a/libvtracer_jni.so"
