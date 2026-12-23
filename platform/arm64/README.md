# KOGG-OS 0.2-dev for ARM64

**Offline Android 16 development image. No handset or emulator boot of this build has been demonstrated. Do not flash this image or use it with DSU.**

The [23 December build](https://github.com/ukeme02/kogg-os/actions/runs/51350115077) produced a 2,222,981,120-byte raw ext4 Android system partition for ARM64. It uses a prebuilt [TrebleDroid vanilla Android 16 base](https://github.com/TrebleDroid/treble_experimentations/releases/tag/ci-20250617) with the 5 June 2025 patch. The upstream project labels the build experimental. Use the [separate AOSP source target](../arm64_source/README.md) to work toward a clean source build. The [x86_64 emulator](../image/README.md) has a different product, kernel and virtual vendor implementation. Its boot results do not transfer to ARM64.

## What the build includes

* A KOGG product identity and release record, Home app with built-in Settings entries, framework and SystemUI overlays, Quick Settings defaults, Nunito Sans Expanded and boot artwork.
* A small native [hardware profile check](kogg-profile.c) compiled with the Android NDK. It reports CPU and page size, compares platform and SDK properties, and checks the main and presentation display dimensions. It makes no settings changes and has no network or account code.
* A new Android Verified Boot (AVB) hash tree, two error-correction roots and an ephemeral RSA-4096 development signature. The offline build checks the original and final trees, source and target file hashes, the SELinux file contexts and filesystem consistency. It preserves the original system patch date and rollback metadata. No signing secret is exported.

The standard development `su` executable is excluded from the output. The userdebug base still contains third-party modifications, test keys and old security patches. Neither a successful signature check with our own key nor a matching architecture grants a locked device permission to boot it.

## Device test limits

The same [native binary](https://github.com/ukeme02/kogg-os/actions/runs/51349353757) ran temporarily under stock Android on a Play20C. The test confirmed a 64-bit process, 4096-byte pages, the ums512 platform, Android API 36 and vendor SDK 33. Both a 720 × 1576 front screen and a 296 × 240 presentation display were reported. The executable was removed after the test.

The framework matrix and the phone's original matrix each matched 57 of 88 named instances at level 7. The matching sets were identical. This single-level comparison omits other requirements, alternative versions and vendor extensions. The image includes the VNDK 33 compatibility package. Neither test validates actual driver behavior, camera, radio, rear touch, power management, boot or recovery.

This output contains no HONOR kernel, vendor implementation, boot image, board support package, factory restoration package or production OTA. No compatible owner unlock or trusted KOGG signing route is established. The [DSU anti-rollback check](https://source.android.com/docs/core/ota/dynamic-system-updates) requires a newer security patch than the installed one. The development image predates the test phone's October 2026 patch. [AOSP GSI requirements](https://source.android.com/docs/core/tests/vts/gsi) also describe when physical installation is supported.

## Reproduce the offline checks

From the project root use Python 3.11 or newer.

```sh
python3 -B -m unittest discover -s platform/arm64 -v
python3 -B platform/arm64/compat.py --device merged-device.xml --matrix arm64-report --baseline stock7.xml --json
```

Use a merged device manifest from Android's VINTF service and the corresponding stock framework matrix. Keep device inputs private. The comparator prints aggregate counts only.

The manual [ARM64 workflow](https://github.com/ukeme02/kogg-os/actions/workflows/arm64.yml) runs on a disposable standard Ubuntu runner. Select **profile** to build only the diagnostic, **inspect** for the pinned base or **build** to generate and verify the new system. The binary identity check in the product script stops if the compiler output differs from the handset-tested diagnostic. Revalidate any toolchain change before updating that pin.

Save the **arm64-report** and **arm64-dev-delta** artifacts from the same trusted run. Artifacts expire after seven days. Each build uses fresh development keys so the disk hash changes. The original base is required for local reconstruction. Only the changes and build records are exported. Check the compressed input against the upstream release SHA-256 in [prepare.sh](prepare.sh). Never substitute a different base with the same name.

```sh
python3 -B platform/arm64/delta.py apply system-td-arm64-vanilla.img.xz arm64-dev-delta KOGG-system.img.xz
python3 -B platform/arm64/verify_download.py KOGG-system.img.xz --sha256 RAW_DISK_SHA256 --size RAW_DISK_BYTES
```

Use the raw hash and size from the build record. The verifier streams the compressed file, checking every byte of uncompressed data, ext4 structure and the AVB footer. The separate AVB signature and hash tree checks run in the Linux build.

The disk SHA-256 from [commit b5b1913](https://github.com/ukeme02/kogg-os/commit/b5b1913e1b9cb7ac277379806f8e4644637ba8c3) was `436e8f243bdd6452e9490a6c308fce19014c6b798575fa0a2922604d3d9c9b2e`. No bootloader commands or phone images are included in this workflow.
