# Android emulator lab

Test the [KOGG 1.3.2 release](https://github.com/ukeme02/kogg-os/releases/tag/v1.3.2) or build the app from the platform inputs on Google's prebuilt Android 16 or 17 AOSP emulator. Each run creates a new x86_64 virtual phone, installs the app and selects KOGG as Home. The lab uses a 720 × 1576 main display at 272 dpi and simulates a 296 × 240 secondary display at 213 dpi.

## Run a test

Both [Android 16](https://github.com/ukeme02/kogg-os/actions/runs/49629285264) and [Android 17](https://github.com/ukeme02/kogg-os/actions/runs/49629111261) completed the two-boot test with the same lab revision. The Android 17 lab uses SDK command-line tools 22.0 and verifies the AVD target to avoid [incorrect API 37 metadata on older runners](https://github.com/actions/runner-images/issues/14484).

1. Open [KOGG Android lab](https://github.com/ukeme02/kogg-os/actions/workflows/android-lab.yml) with write access to the repository.
2. Select **Run workflow**, choose **main** and select Android 16 (default) or Android 17.
3. Select the **release** or **product-app** variant and start the run.
4. Read the job summary and download **kogg-android-16** or **kogg-android-17** from the run page within three days. On failure, check the failing step and any partial report before interpreting the screenshots.

## Choosing a variant

**release** verifies the SHA-256 of the public 1.3.2 APK and tests the exact release. **product-app** compiles the current Java sources, resources and [product manifest](../settings/SettingsManifest.xml) with the Android SDK. The manifest merger adds the Settings entries before the host tests run. A temporary signing key is generated on the runner. The workflow never publishes the key or that APK.

The product-app runs on [Android 16](https://github.com/ukeme02/kogg-os/actions/runs/49635961813) and [Android 17](https://github.com/ukeme02/kogg-os/actions/runs/49636412082) resolved both Settings components and opened the notification shortcut after cold boot. The lab checks the accessible labels on notification access, pop-ups and voice replies. Because the APK is installed as a user app, these tests cannot prove that [Settings will list the entries](https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-16.0.0_r4/packages/SettingsLib/Tile/src/com/android/settingslib/drawer/TileUtils.java) in the system dashboard. That check needs an image with KOGG included as a system app.

The workflow is manual and limited to a public repository on a standard GitHub-hosted Linux runner. The guest has no personal accounts, physical phone connection, camera feed, private signing keys or message access. The job publishes only test results and guest screenshots as artifacts. It discards the emulator at the end.

## What the checks cover

| Test | Evidence |
| --- | --- |
| Boot and Home | Android reports API 36 or 37, the expected emulator name, an x86_64 guest, the KOGG Home role and a resumed Home activity. |
| Settings | Android's notification settings action opens the KOGG preferences activity. |
| Controls and inbox | The test opens each tile from Android Settings and looks for the corresponding KOGG view. Inbox checks run without granting notification access. |
| Clock Studio | On the disposable emulator, select Analog, return to Stacked and change the rotation from 90° to 180°. Check the selected face, summary and rotation again after a cold boot. The 180° value is a test marker. |
| Mini screen | Remove the simulated rear display, attach an unrelated 800 × 600 display, then reconnect the rear screen at 240 × 296 and 296 × 240. Expect no KOGG presentation while disconnected or on the unrelated screen. For each rear size require exactly one drawn KOGG window on the correct display. Protected content may appear black in screenshots. |
| Restart | The lab reuses the [emulator's data disk](https://developer.android.com/studio/run/emulator-commandline) after shutdown with snapshots disabled. It checks Home, the tiles and the secondary window before opening any app or reapplying settings. |

The lab uses standard Android. The [KOGG Cuttlefish product](../README.md) also includes framework fonts, SystemUI resources and OTA checks that require a full source build. A virtual pass cannot establish Play20C bootloader eligibility, driver compatibility, camera quality, touch rotation, wake gestures or physical device recovery. Never install the emulator image on a phone.
