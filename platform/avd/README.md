# Android emulator lab

Test the [KOGG 1.3.2 release](https://github.com/ukeme02/kogg-os/releases/tag/v1.3.2) on Google's prebuilt Android 16 or 17 AOSP emulator. Each run creates a new x86_64 virtual phone, verifies the APK hash, installs the app and selects KOGG as Home. The lab uses a 720 × 1576 main display at 272 dpi and simulates a 296 × 240 secondary display at 213 dpi.

## Run a test

Both [Android 16](https://github.com/ukeme02/kogg-os/actions/runs/49629285264) and [Android 17](https://github.com/ukeme02/kogg-os/actions/runs/49629111261) completed the two-boot test with the same lab revision. The Android 17 lab uses SDK command-line tools 22.0 and verifies the AVD target to avoid [incorrect API 37 metadata on older runners](https://github.com/actions/runner-images/issues/14484).

1. Open [KOGG Android lab](https://github.com/ukeme02/kogg-os/actions/workflows/android-lab.yml) with write access to the repository.
2. Select **Run workflow**, choose **main** and select Android 16 (default) or Android 17.
3. Read the job summary and download **kogg-android-16** or **kogg-android-17** from the run page within three days. On failure, check the failing step and any partial report before interpreting the screenshots.

The workflow is manual and limited to a public repository on a standard GitHub-hosted Linux runner. The guest has no personal accounts, physical phone connection, camera feed, private signing keys or message access. The job publishes only test results and guest screenshots as artifacts. It discards the emulator at the end.

## What the checks cover

| Test | Evidence |
| --- | --- |
| Boot and Home | Android reports API 36, the expected emulator name, an x86_64 guest, the KOGG Home role and a resumed Home activity. |
| Settings | Android's notification settings action opens the KOGG preferences activity. |
| Controls and inbox | The test opens each tile from Android Settings and looks for the corresponding KOGG view. Inbox checks run without granting notification access. |
| Mini screen | Android reports a presentation display of the expected size and a presentation window owned by KOGG. Protected content can appear as a black rectangle in screenshots. |
| Restart | The lab reuses the [emulator's data disk](https://developer.android.com/studio/run/emulator-commandline) after shutdown with snapshots disabled. It checks Home, the tiles and the secondary window before opening any app or reapplying settings. |

This tests the signed app on standard Android. The [KOGG Cuttlefish product](../README.md) has separate Settings entries, framework fonts, SystemUI resources and OTA checks that require a full source build. A virtual pass cannot establish Play20C bootloader eligibility, driver compatibility, camera quality, touch rotation, wake gestures or physical device recovery. Never install the emulator image on a phone.
