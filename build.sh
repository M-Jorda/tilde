#!/usr/bin/env bash
# Rebuilds everything in order: Rust tests, Rust libs for Android, Kotlin bindings, APK.
# Usage: ./build.sh [install]   (install = push the APK to the connected device)
set -euo pipefail
cd "$(dirname "$0")"
. "$HOME/.cargo/env"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/27.1.12297006}"

cargo test -q
cargo ndk -t arm64-v8a -t x86_64 -o app/src/main/jniLibs build -p tilde_core --release
cargo run -q -p uniffi-bindgen generate \
    --library target/aarch64-linux-android/release/libtilde_core.so \
    --language kotlin --no-format --out-dir app/src/main/java
./gradlew assembleDebug
if [ "${1:-}" = "install" ]; then
    adb install -r app/build/outputs/apk/debug/app-debug.apk
fi
