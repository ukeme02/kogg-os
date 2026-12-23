#!/usr/bin/env bash
set -euo pipefail
[[ "$GITHUB_ACTIONS" == true && "$KOGG_HOST" == github-hosted && "$RUNNER_OS" == Linux ]]
ndk="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_ROOT:-}}"
if [[ -z "$ndk" ]]; then ndk=$(find "$ANDROID_HOME/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1); fi
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
mkdir -p arm64-native
out=arm64-native/kogg-profile
"$bin/aarch64-linux-android33-clang" -std=gnu17 -O2 -fPIE -pie -Wall -Werror -D_FORTIFY_SOURCE=2 \
  -fstack-protector-strong -Wl,-z,relro,-z,now -Wl,-z,max-page-size=16384 -s \
  platform/arm64/kogg-profile.c -o "$out"
readelf -hW "$out" | grep AArch64
readelf -lW "$out" | grep '/system/bin/linker64'
sha256sum "$out" | tee arm64-native/sha256.txt
