#!/usr/bin/env bash
# Standard public hosted runner only. This script never targets a USB device.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${KOGG_HOST:-}" == github-hosted && "${RUNNER_OS:-}" == Linux ]]
mkdir -p image-results
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
target='system-images;android-36;default;x86_64'
sdkmanager --install emulator platform-tools "$target" > "$RUNNER_TEMP/sdk.log" 2>&1 || {
  tail -c 1500 "$RUNNER_TEMP/sdk.log"; exit 1;
}
base=$ANDROID_HOME/system-images/android-36/default/x86_64
echo "KOGG_BASE=$base" >> "$GITHUB_ENV"
{
  df -h "$RUNNER_TEMP"
  ls -lh "$base"
  cat "$base/source.properties"
  file "$base"/*.img
  echo "e4a0d85f11c5996ff3eded87800ac55a441829fb193502841ea128af82027d86  $base/system.img" | sha256sum -c
  sfdisk -d "$base/system.img" || true
  blkid -p "$base/system.img" || true
} | tee image-results/layout.txt
python3 -B platform/image/split.py "$base/system.img" "$RUNNER_TEMP"
product="$RUNNER_TEMP/product.img"
file "$product" | tee -a image-results/layout.txt
file "$product" | grep -q 'ext[234]'
