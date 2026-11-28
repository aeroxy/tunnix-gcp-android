#!/usr/bin/env bash
# Cross-compiles the tunnix client for Android (arm64) from the release tag in gradle.properties and
# installs it as app/src/main/jniLibs/arm64-v8a/libtunnix.so. The lib*.so name is how a binary gets
# into an APK: Android extracts native libraries to the app's library directory, the one place an
# app may execute files from.
#
# Needs git, rustup and an Android NDK (r27 or newer) in $ANDROID_NDK_LATEST_HOME or $ANDROID_NDK_HOME.
set -euo pipefail
cd "$(dirname "$0")/.."

version=$(sed -n 's/^tunnix.version=//p' gradle.properties)
ndk=''
for candidate in "${ANDROID_NDK_LATEST_HOME:-}" "${ANDROID_NDK_HOME:-}"; do
  if [ -n "$candidate" ] && [ -d "$candidate" ]; then ndk=$candidate && break; fi
done
[ -n "$version" ] || { echo "tunnix.version is missing from gradle.properties" >&2; exit 1; }
[ -d "$ndk" ] || { echo "set ANDROID_NDK_HOME to an Android NDK" >&2; exit 1; }

api=29 # the app's minSdk
target=aarch64-linux-android
src=build/tunnix-src
out=app/src/main/jniLibs/arm64-v8a/libtunnix.so
bin=$(echo "$ndk"/toolchains/llvm/prebuilt/*/bin)

if [ "$(git -C "$src" describe --tags --exact-match 2> /dev/null)" != "$version" ]; then
  rm -rf "$src"
  git clone --quiet --depth 1 --branch "$version" https://github.com/aeroxy/tunnix.git "$src"
fi

rustup target add "$target"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$bin/$target$api-clang"
export CC_aarch64_linux_android="$bin/$target$api-clang"
export CXX_aarch64_linux_android="$bin/$target$api-clang++"
export AR_aarch64_linux_android="$bin/llvm-ar"
# Android 15+ devices may use 16 KB memory pages, where a binary aligned for 4 KB pages won't start.
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
export CARGO_PROFILE_RELEASE_STRIP=symbols
(cd "$src" && cargo build --locked --release --target "$target")

built="$src/target/$target/release/tunnix"
# Checked before it goes where Gradle picks it up, so a rejected binary never gets packaged.
aligns=$("$bin/llvm-readelf" -lW "$built" | awk '$1 == "LOAD" { print $NF }' | sort -u)
if [ "$aligns" != "0x4000" ]; then
  echo "$built has LOAD segments aligned to $aligns, not 16 KB (0x4000)" >&2
  exit 1
fi
mkdir -p "$(dirname "$out")"
install -m 755 "$built" "$out"
echo "built $out (tunnix $version, $(du -h "$out" | cut -f1))"
