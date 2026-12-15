#!/usr/bin/env bash
# Operate on a synchronized AOSP source tree only. Never run adb, fastboot or a flasher.
set -e
if [[ $# != 2 ]] || [[ "$2" != --check && "$2" != --build && "$2" != --ota ]]; then
  echo "Usage: bash platform/build_virtual.sh AOSP_ROOT --check|--build|--ota" >&2
  exit 2
fi

here="$(cd "$(dirname "$0")" && pwd -P)"
root="$(cd "$1" && pwd -P)"
python3 -B "$here/stage.py" "$root"
if [[ "$2" == --check ]]; then
  echo "Only input resources checked. No platform build was run."
  exit 0
fi

if [[ "$(uname -s)" != Linux || "$(uname -m)" != x86_64 ]]; then
  echo "Build on a 64-bit x86 Linux host." >&2
  exit 1
fi
if [[ "$root" == *" "* || ! -f "$root/build/envsetup.sh" || ! -f "$root/build/soong/soong_ui.bash" ]]; then
  echo "Provide a full synchronized AOSP tree in a path without spaces." >&2
  exit 1
fi
mode="$2"
python3 -B "$here/stage.py" "$root" --apply
cd "$root"
source build/envsetup.sh || exit 1
lunch kogg_cf_x86_64_only_phone-aosp_current-userdebug || exit 1
if [[ "$TARGET_PRODUCT" != kogg_cf_x86_64_only_phone ||
      "$(build/soong/soong_ui.bash --dumpvar-mode TARGET_DEVICE)" != vsoc_x86_64_only ]]; then
  echo "Unexpected product. Stopping before build." >&2
  exit 1
fi
m
for part in system product vendor; do
  test -s "$ANDROID_PRODUCT_OUT/$part.img" || { echo "Missing $part.img" >&2; exit 1; }
done
test -s "$ANDROID_PRODUCT_OUT/product/app/KoggHome/KoggHome.apk" || {
  echo "Missing KoggHome in the virtual product." >&2
  exit 1
}
if [[ "$mode" == --ota ]]; then
  m otapackage
  python3 -B "$here/check_ota.py" "$ANDROID_PRODUCT_OUT/$TARGET_PRODUCT-ota.zip"
fi
echo "Cuttlefish output only: $ANDROID_PRODUCT_OUT"
