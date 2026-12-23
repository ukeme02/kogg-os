#!/usr/bin/env bash
# Offline inspection. Treat all files in the community base as data.
set -euo pipefail
[[ "$GITHUB_ACTIONS" == true && "$KOGG_HOST" == github-hosted && "$RUNNER_OS" == Linux ]]
mkdir arm64-results
root="$RUNNER_TEMP"
image="$root/base.img"
xz="$image.xz"
url=https://github.com/TrebleDroid/treble_experimentations/releases/download/ci-20250617/system-td-arm64-vanilla.img.xz
curl --proto '=https' --proto-redir '=https' --fail -LsS --retry 4 -o "$xz" "$url"
echo "d06c66e45c6d1e8d61b45d1261a65cb7ccf2e7946739602011e500a12ae55ad6  $xz" | sha256sum -c
xz -d "$xz"
dump() { debugfs -R "$*" "$image" 2>/dev/null; }
{
  file "$image"
  sha256sum "$image"
  stat -c %s "$image"
  dumpe2fs -h "$image" 2>/dev/null | grep -E '(Block (size|count)|Free (blocks|inodes)|Filesystem (features|state)|Inode size)'
  for p in / /system /system/product /system/etc/vintf /system/product/etc /system/product/overlay /system/product/fonts /system/product/media; do
    echo "$p"
    dump "ls -p $p" | cut -d/ -f6 | paste -sd ' '
  done
  for p in /system/build.prop /system/product/etc/build.prop /system/etc/build.prop; do
    echo "$p"
    dump "cat $p" | grep -E '^(ro\.(build\.(version\.(security_patch|sdk|release)|id|type)|product\.(system|product)\.(model|brand|device|name|manufacturer)|bionic\.|system\.build\.version\.(sdk|security_patch)|system\.product\.cpu|zygote))' || true
  done
  for p in /system/bin/su /system/xbin/su /system/bin/app_process64 /system/product /system/product/etc/build.prop /system/product/etc/fonts_customization.xml; do
    echo "$p"
    dump "stat $p" | head -2
    dump "ea_list $p"
  done
  dump "ls -p /system/apex" | grep vndk || true
  tail -c 64 "$image" | od -An -tx1
} | tee arm64-results/base.txt
dump "dump /system/etc/vintf/compatibility_matrix.7.xml arm64-results/compatibility_matrix.7.xml"
dump "dump /system/bin/app_process64 $root/app_process64"
readelf -hW "$root/app_process64" | grep -E 'Class:|Machine:' | tee -a arm64-results/base.txt
readelf -lW "$root/app_process64" | grep LOAD | tee -a arm64-results/base.txt
test -s arm64-results/compatibility_matrix.7.xml
