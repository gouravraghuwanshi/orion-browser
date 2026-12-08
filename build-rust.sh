#!/bin/sh
# Builds the adblock JNI library for all ABIs and copies it into app/src/main/jniLibs.
# Run inside Alpine:  linux sh build-rust.sh
set -e
. "$HOME/.cargo/env"
cd "$(dirname "$0")"
ROOT=$PWD
cd rust/adblock-jni
for pair in aarch64-linux-android:arm64-v8a armv7-linux-androideabi:armeabi-v7a x86_64-linux-android:x86_64; do
  t=${pair%%:*}; abi=${pair##*:}
  cargo build --release --target "$t"
  mkdir -p "$ROOT/app/src/main/jniLibs/$abi"
  cp "target/$t/release/libember_adblock.so" "$ROOT/app/src/main/jniLibs/$abi/"
done
ls -la "$ROOT"/app/src/main/jniLibs/*/
