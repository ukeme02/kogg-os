# KOGG-OS virtual Android image

**Android 16, API 36, x86_64 development guest only.** This system uses the open-source Android platform from the AOSP emulator target. The kernel, vendor support and base framework are prebuilt. KOGG builds a new product filesystem, compiles its app and overlays, and assembles a complete emulator disk. The separate [Cuttlefish source product](../README.md) remains an independent build.

The virtual product has no HONOR drivers or physical phone installation path. Never flash these files to a handset. Use test data only. The emulator base is a userdebug build with a July 2025 Android security patch. Test keys and the ephemeral build identity are unsuitable for production or OTA updates.

## Build and test

In the public project, manually run **KOGG virtual system image** on main and choose **build**. The workflow uses a disposable, standard Ubuntu GitHub runner with KVM. The **inspect** option checks the pinned AOSP disk layout only.

1. Verify the SDK 36 default x86_64 revision 2 disk hash and split the five read-only images using the [logical partition format](https://android.googlesource.com/platform/system/core/+/refs/tags/android-16.0.0_r4/fs_mgr/liblp/include/liblp/metadata_format.h).
2. Compile the KOGG product app with its [Settings manifest](../settings/README.md), two product resource overlays and a [boot animation](../image_art/boot_animation.py). Add the font family, licence, product identity and boot artwork to the product filesystem. Read each file back and run a filesystem check.
3. Use [Android Verified Boot tools](https://android.googlesource.com/platform/external/avb/+/refs/tags/android-16.0.0_r4/README.md) and a new temporary development identity. Verify the new product, preserve the system chain and the remaining descriptors, and assemble the disk with lpmake. Compare all five partition contents with their inputs. The SDK omits a standalone vendor_boot image, so that original signed descriptor is retained without an independent vendor_boot file check.
4. Boot a fresh emulator with the new disk, check Android system package status and record the runtime resources. Select Home during setup if needed and simulate the rear screen. Shut the guest down and relaunch with snapshots disabled. Check the Home role and the drawn presentation again.
5. The report artifact contains only guest screenshots and text records. The second artifact holds [the KOGG changes and checksums](../bundle/README.md). It excludes the original SDK archive, the unchanged vendor partition, user data and signing keys. Keep reconstructed SDK archives local.

## Boot a local copy

Use an x86_64 computer with virtualization, a current Android SDK with the emulator and command-line tools, the AOSP API 36 default x86_64 package, Python 3.11+ and at least 8 GiB free. Follow the [bundle steps](../bundle/README.md) to obtain the matching local ZIP and delta directory. Check the ZIP and run the guest from the repository root.

```sh
python3 -B platform/bundle/verify_archive.py x86_64-36_r02.zip delta local-kogg-x86_64.zip
python3 -B platform/bundle/boot_virtual.py local-kogg-x86_64.zip delta ./kogg-avd --sdk /path/to/android-sdk
```

Use a new work folder per build. The helper creates a separate emulator profile and checks its disk before launch. The default launch starts the main display. Choose KOGG-OS on the first boot if prompted. If Launcher3 starts automatically, use **Settings → Apps → Default apps → Home app → KOGG-OS**.

For a simulated mini screen, install Android SDK platform-tools and append `--setup-dual` to the boot command. This chooses KOGG Home and sets up a 296 × 240 display on the virtual phone. Keep emulator port 5580 free. This mode sends ADB commands only to `emulator-5580` and checks its name, architecture, virtual product and release marker before changing guest settings. The settings persist in that emulator profile. A real rear panel still needs compatible hardware and vendor support.

## Boot evidence

The [expanded run on 23 December 2026](https://github.com/ukeme02/kogg-os/actions/runs/51345995796) tested disk `328c180816c231a2f2283bc15debd69130a5048697611d7972455431d8019877`. Android displayed the Mini screen row in Settings and opened the KOGG panel from Quick Settings. After a full shutdown the test confirmed the saved clock rotation and opened the mini screen and alert preferences. See the [guest report](boot-0.1/report.txt). The test did not use personal messages, send replies or capture camera images.

| System Quick Settings | Android Display settings | Mini screen preferences |
| --- | --- | --- |
| ![KOGG panel and Mini screen tiles](boot-0.1/shade.png) | ![Mini screen in Display settings](boot-0.1/display-more.png) | ![Clock, alerts, music, tools and camera in the guest](boot-0.1/mini-settings.png) |

The [first successful run](https://github.com/ukeme02/kogg-os/actions/runs/51342955331) booted disk `130b3b1408f70fedcccacf442e5803577ebbbf6a22f85a3e84eaaadc19993d48` twice. The product release record matched the commit. Android found KOGG Home under `/product/app` with system status, selected both custom overlays, and used the new Quick Settings layout. The test selected Home on first setup. Home and the simulated rear window returned on the second boot. The protected presentation is black in screenshots. The window check confirms that Android drew a surface, without evaluating the rear screen's pixels or touch input.
