#!/usr/bin/env bash
set -euo pipefail
root="$(pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
# Fixed upstream revision, MIT license. No binaries from unverified mirrors.
git clone --quiet --depth 1 --branch v0.16.2 https://github.com/quickjs-ng/quickjs.git "$work/src"
test "$(git -C "$work/src" rev-parse HEAD)" = "1ab8676f4b6d6d669baeb5f21790fb9734636a20"
ndk="$ANDROID_HOME/ndk/28.2.13676358"
test -f "$ndk/build/cmake/android.toolchain.cmake"
for abi in arm64-v8a armeabi-v7a x86_64 x86; do
    cmake -S "$work/src" -B "$work/$abi" -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-24 -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DQJS_ENABLE_INSTALL=OFF
    cmake --build "$work/$abi" --target qjs_exe --parallel 2
    mkdir -p "$root/app/src/main/jniLibs/$abi"
    cp "$work/$abi/qjs" "$root/app/src/main/jniLibs/$abi/libkuroqjs.so"
done
mkdir -p "$root/app/src/main/assets/licenses"
cp "$work/src/LICENSE" "$root/app/src/main/assets/licenses/QuickJS-NG.txt"
cmake -S "$work/src" -B "$work/host" -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DQJS_ENABLE_INSTALL=OFF
cmake --build "$work/host" --target qjs_exe --parallel 2
mkdir -p "$root/build-tools"
cp "$work/host/qjs" "$root/build-tools/qjs"
"$root/build-tools/qjs" --version
