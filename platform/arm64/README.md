# KOGG-OS 0.3-dev for ARM64

**Android 17, build CP4A.261205.010, platform security patch 5 December 2026.**

This is a development-only Android system partition. It has not booted on the Play20C or been validated on a physical device. Do not flash or sideload it. A system partition alone does not supply a bootloader, kernel, vendor firmware, board support, trusted OEM signature or recovery image.

## Build record

The [23 December 2026 workflow](https://github.com/ukeme02/kogg-os/actions/runs/51356211351) built and signed a 2,080,374,784-byte ARM64 system partition. It then reconstructed the partition from the original base and the exported changes. A direct byte comparison matched the signed result.

| Check | Result |
| --- | --- |
| Android platform | Android 17 r2, API 37, ARM64 with 32-bit app support |
| System patch date | 2026-12-05 in both the original and KOGG signed properties |
| Android Verified Boot | SHA256_RSA4096 development identity, SHA-256 integrity tree and two error-correction roots |
| Raw system SHA-256 | `3b102b7370934b3dd4e9f1b5922c38bcb28bd1973056256be3c92ecbacbbd61e` |
| Actual system boot | Untested. No production OTA or installation approval. |

## Provenance and changes

The [community-built AOSP base](https://sourceforge.net/projects/andyyan-gsi/files/aosp-pure-userdebug/) is an upstream-style Android 17 GSI. Its publisher describes the build as unsuitable for daily use. The [release checker](release17.py) pins the official [Android build identifier](https://android.googlesource.com/platform/build/+/refs/tags/android-17.0.0_r2/core/build_id.mk) and [security patch date](https://android.googlesource.com/platform/build/release/+/refs/tags/android-17.0.0_r2/flag_values/cp4a/RELEASE_PLATFORM_SECURITY_PATCH.textproto). These checks establish metadata consistency. They cannot independently audit every upstream fix.

The image includes KOGG Home as a system app, Android Settings shortcuts, Quick Settings resources, notification styling, a Nunito Sans Expanded font family and a boot animation. The builder checks the upstream archive and raw image hashes. It verifies the source and output integrity trees, preserves the platform properties and rollback index, checks product file contents and SELinux labels, and verifies the filesystem. It excludes the standard development su executable. The build still uses a userdebug base and temporary test keys. No private key is exported.

## Play20C status

The Android 16 phone with a 5 October 2026 platform patch reported a locked bootloader and green Verified Boot. The new platform patch meets the [Android DSU date requirement](https://source.android.com/docs/core/ota/dynamic-system-updates). [Bootloader trust](https://source.android.com/docs/security/features/verifiedboot/device-state) is independent of that date. No trusted KOGG key, documented owner unlock or tested recovery path was established. No on-device update occurred.

A level 7 comparison with the live device manifest found the same 57 matches among 88 named instances as stock Android, with zero lost matches. The new system includes VNDK 33. This single-level check does not verify the kernel, vendor extensions, voice calls, camera, physical panel drivers, startup or recovery. The [Android 16 profile diagnostic](kogg-profile.c) is available separately. Its previous run was on HONOR Android 16. It is not bundled as an Android 17 system tool.

## Rebuild and test

Run the [manual workflow](https://github.com/ukeme02/kogg-os/actions/workflows/arm64.yml) on main with **build**. The other modes inspect the base or compile the separate Android 16 host diagnostic. Each run uses fresh development keys. Download the **arm64-report** and **arm64-dev-delta** from the same run within seven days. Keep device manifest XML private.

Run the following from the repository root with Python 3.11 or newer. The first two commands use local inputs. The last command downloads the 1.17 GB original GSI, validates it and writes a new compressed image. Use a local drive with at least 4 GB free and hard-link support. Supply `--base /path/to/original.img.gz` instead of `--download-base` for an offline reconstruction.

```sh
python3 -B -m unittest discover -s platform/arm64 -v
python3 -B platform/arm64/compat.py --device merged-device.xml --matrix arm64-report --baseline stock7.xml --json
python3 -B platform/arm64/restore_release.py arm64-dev-delta KOGG-0.3-ARM64.img.gz --download-base
```

The helper verifies every decompressed byte against the manifest. It also checks ext4 geometry and the AVB footer. Its local verification flag for signature checking is false because the full signature checks take place in the Linux build. The helper has no ADB or firmware installation function.

The older [Android 16 development build](https://github.com/ukeme02/kogg-os/tree/b5b1913/platform/arm64) and [separate Android 16 source target](../arm64_source/README.md) remain available for comparison. The x86_64 emulator results are specific to that virtual product.
