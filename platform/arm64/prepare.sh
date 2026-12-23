#!/usr/bin/env bash
# Offline inspection. Treat all files in the community base as data.
set -euo pipefail
[[ "$GITHUB_ACTIONS" == true && "$KOGG_HOST" == github-hosted && "$RUNNER_OS" == Linux ]]
mkdir arm64-results
root="$RUNNER_TEMP"
image="$root/base.img"
python3 -B platform/arm64/release17.py | tee arm64-results/upstream.txt
url=https://downloads.sourceforge.net/project/andyyan-gsi/aosp-pure-userdebug/CP4A.261205.010-gsi_arm64-cp4a-userdebug.img.gz
checksum=98fd6fea3a357da0249673ba230c17e6afa27cb733780466062fc7608ab848b9
curl --proto '=https' --proto-redir '=https' --fail -LsS --retry 4 -o "$image.gz" "$url"
echo "$checksum  $image.gz" | sha256sum -c
gzip -dk "$image.gz"
echo "b030b1690e889ff3423c938ad909da029d5596b4334839c3cc86a889620a9019  $image" | sha256sum -c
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
  dump "ls -p /system/system_ext/apex" | grep vndk || true
  dump "cat /system/product/etc/fonts_customization.xml" | head -c 800 || true
  dump "ls -p /system/product/overlay/config" | head -c 300 || true
  for path in /system/product/media/bootanimation.zip /system/product/etc/fonts_customization.xml /system/product/overlay/config/config.xml; do
    echo "$path"
    dump "stat $path" | head -3
  done
  tail -c 65536 "$image" | strings | grep -iE 'com.android.build.system|avbtool|2026-' |cut -c1-140 || true
  tail -c 64 "$image" | od -An -tx1
} | tee arm64-results/base.txt
dump "dump /system/etc/vintf/compatibility_matrix.7.xml arm64-results/compatibility_matrix.7.xml"
dump "dump /system/bin/app_process64 $root/app_process64"
readelf -hW "$root/app_process64" | grep -E 'Class:|Machine:' | tee -a arm64-results/base.txt
readelf -lW "$root/app_process64" | grep LOAD | tee -a arm64-results/base.txt
test -s arm64-results/compatibility_matrix.7.xml
