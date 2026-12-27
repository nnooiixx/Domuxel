#!/usr/bin/env bash
# Builds the Rust core for Android and generates its Kotlin API.
# Needs: rustup target add aarch64-linux-android x86_64-linux-android, cargo install cargo-ndk, the Android NDK.
set -euo pipefail
cd "$(dirname "$0")/.."
main=android/app/src/main
# x86_64 is only packaged in debug builds, for the emulator.
cargo ndk -t arm64-v8a -t x86_64 -o "$main/jniLibs" build --release -p domuxel-ffi
cargo build -p domuxel-ffi
case "$(uname)" in Darwin) ext=dylib ;; *) ext=so ;; esac
cargo run -p domuxel-ffi --features bindgen --bin uniffi-bindgen -- generate \
  --library "target/debug/libdomuxel_ffi.$ext" --language kotlin --no-format --out-dir "$main/generated"
