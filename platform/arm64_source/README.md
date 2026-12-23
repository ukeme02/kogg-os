# KOGG-OS generic ARM64 source target

`kogg_arm64` is a development recipe for an Android 16 Generic System Image (GSI).
The source staging check has passed. Compilation, image verification, boot and
hardware support remain untested. A GSI relies on a compatible kernel, boot
chain, vendor partitions and hardware interfaces. This recipe supplies none of
those device-specific components and grants no authority to boot on a locked
phone. Keep its output in the lab.

## Check the recipe

Use Python 3.10 or later with Pillow and FreeType for the boot artwork.
From the KOGG repository root, run

```sh
python3 -B platform/arm64_source/check_upstream.py
```

This uses a temporary directory and downloads nine hash-pinned AOSP source
files from Gitiles. It checks the manifest, release alias, product and board
files, framework resources and SystemUI resource names. It exercises the dry
run, repeated staging and rejection of changed sources and conflicting files.
It does not run Soong or validate the complete checkout.

## Prepare an independent build tree

Use a dedicated, empty checkout on an [AOSP Linux build host](https://source.android.com/docs/setup/start/requirements)
with Repo installed. Keep the KOGG repository outside that tree. A full sync and
build require substantial disk space, memory and network bandwidth.

```bash
# Start in the KOGG repository root.
KOGG="$PWD/platform/arm64_source"
mkdir "$HOME/kogg-android16-r4" && cd "$HOME/kogg-android16-r4" || exit 1
repo init -u https://android.googlesource.com/platform/manifest -b android-16.0.0_r4 || exit 1
repo sync -c -j4 || exit 1
python3 -B "$KOGG/prepare.py" "$PWD" || exit 1
python3 -B "$KOGG/prepare.py" "$PWD" --apply || exit 1
```

The helper creates files only under `device/kogg/arm64` and
`packages/apps/KoggHome`. It refuses to overwrite a local change. Use a fresh
tree for revised inputs. The new product inherits [AOSP ARM64](https://android.googlesource.com/platform/build/+/refs/tags/android-16.0.0_r4/target/product/aosp_arm64.mk)
and follows the [derived ARM64 target pattern](https://android.googlesource.com/platform/build/+/refs/tags/android-16.0.0_r4/target/product/aosp_arm64_fullmte.mk)
to include [GSI release settings](https://android.googlesource.com/platform/build/+/refs/tags/android-16.0.0_r4/target/product/gsi_release.mk).
It keeps the [generic board configuration](https://android.googlesource.com/platform/build/+/refs/tags/android-16.0.0_r4/target/board/BoardConfigGsiCommon.mk),
including its development signing policy. The public AOSP development keys
are unsuitable for production. The selected tag is a fixed development baseline.

## Build and inspect on the Linux host

From the staged checkout, use a dedicated output path and the user variant.

```bash
export OUT_DIR="$PWD/out-kogg-arm64"
source build/envsetup.sh || exit 1
lunch kogg_arm64-aosp_current-user || exit 1
test "$TARGET_PRODUCT" = kogg_arm64 && test "$(get_build_var TARGET_DEVICE)" = generic_arm64 || exit 1
m systemimage || exit 1
img="$ANDROID_PRODUCT_OUT/system.img"
test -s "$img" || exit 1
avbtool verify_image --image "$img" || exit 1
for file in app/KoggHome/KoggHome.apk fonts/NunitoSans-12ptExtraLight.ttf etc/fonts_customization.xml bin/kogg-profile media/bootanimation.zip; do
  debugfs -R "stat /system/product/$file" "$img" | grep -q '^Inode:' || exit 1
done
sha256sum "$img"
```

The default raw ext4 GSI carries product files under `/system/product`.
The checks require the AOSP host tools and e2fsprogs. Verifying a signature
with its embedded key checks integrity only. Device trust and support remain
separate questions. Keep the font's OFL license with the image.

KoggHome is an ordinary product app. The recipe keeps Quickstep and adds
Settings entries, two Quick Settings tiles, SystemUI dimensions and the Nunito
Sans Expanded font family. User consent still governs notification and camera
access. A generic build cannot supply the manufacturer's mini-display driver.
