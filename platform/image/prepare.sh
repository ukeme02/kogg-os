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
  echo "e4a0d85f11c5996ff3eded87800ac55a441829fb193502841ea128af82027d86  $base/system.img" | sha256sum -c
  sfdisk -d "$base/system.img" || true
  blkid -p "$base/system.img" || true
  for tool in simg2img lpdump lpunpack lpmake avbtool mkfs.erofs mkfs.ext4 debugfs; do
    command -v "$tool" || true
  done
  find "$ANDROID_HOME/emulator" -type f \( -name '*img*' -o -name '*super*' -o -name 'avb*' \) | head -40
} | tee image-results/layout.txt
python3 -B platform/image/split.py "$base/system.img" "$RUNNER_TEMP"
product="$RUNNER_TEMP/product.img"
file "$product"
if file "$product" | grep -q 'ext[234]'; then
  for cmd in 'ls -l /' 'ls -l /etc' 'ls -l /overlay' 'ls -l /fonts' 'ls -l /media' 'ls -l /app' 'cat /etc/build.prop' 'ea_list /app' 'ea_list /etc/build.prop' 'ls -l /etc/sysconfig'; do
    debugfs -R "$cmd" "$product" 2>&1 | head -90 || true
  done
else
  sudo apt-get -qq update
  sudo apt-get -qq install erofs-utils
  dump.erofs -s "$product"
  dump.erofs --ls --path=/ "$product"
fi
