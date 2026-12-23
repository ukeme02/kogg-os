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
  sha256sum "$base/system.img"
  sfdisk -d "$base/system.img" || true
  blkid -p "$base/system.img" || true
  for tool in simg2img lpdump lpunpack lpmake avbtool mkfs.erofs mkfs.ext4 debugfs; do
    command -v "$tool" || true
  done
  find "$ANDROID_HOME/emulator" -type f \( -name '*img*' -o -name '*super*' -o -name 'avb*' \) | head -40
} | tee image-results/layout.txt
