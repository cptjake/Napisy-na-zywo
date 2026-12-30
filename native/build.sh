#!/bin/sh
# Rebuilds app/src/main/jniLibs/arm64-v8a/libtinyasr_jni.so.
# Needs git, Rust with the aarch64-linux-android target, and ANDROID_NDK_HOME.
set -e
REVISION=c2e03f2
cd "$(dirname "$0")"
[ -d tinyasr ] || git clone https://github.com/dkaraush/tinyasr
git -C tinyasr checkout -q "$REVISION"
CLANG=$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin)/aarch64-linux-android23-clang
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CLANG"
(cd tinyasr && cargo build --release --features c-api --target aarch64-linux-android)
"$CLANG" -O2 -Wall -shared -fPIC -Itinyasr/include tinyasr_jni.c \
    tinyasr/target/aarch64-linux-android/release/libtinyasr.a -llog -lm -ldl \
    -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384 -s \
    -o ../app/src/main/jniLibs/arm64-v8a/libtinyasr_jni.so
