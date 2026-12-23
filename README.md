# KOGG-OS

**Version 1.3.2 · Build 9** · [Download the signed APK](https://github.com/ukeme02/kogg-os/releases/download/v1.3.2/KOGG-OS.apk) · [Try the web demo](https://kogg-os.pages.dev/#mini-screen) · [Changelog](CHANGELOG.md)

The **HONOR Play20C** release is an Android launcher and mini screen companion. Use the back display to frame a selfie with the rear camera, check a message, change the music or start a timer. Your Android firmware, lock screen and system settings stay in place.

## Android platform development

**[KOGG-OS 0.2-dev ARM64](platform/arm64/README.md)** is an offline Android 16 Treble system partition. The [image build and signature checks](https://github.com/ukeme02/kogg-os/actions/runs/51350115077) passed. One native diagnostic from the image ran on a Play20C under its original Android installation. The ARM64 OS has not booted. The experimental base predates the phone's security patch and the device has no verified way to accept the development signature. Do not flash this build or load it through DSU.

The separate [AOSP ARM64 source target](platform/arm64_source/README.md) has passed staging checks only. Full compilation, boot, recovery and hardware validation are pending.

**[KOGG-OS 0.1-dev](platform/image/README.md)** is a bootable Android 16 system image for an x86_64 emulator. A new product partition includes KOGG Home, Settings shortcuts, SystemUI resources, Nunito Sans Expanded and a boot animation. [Two cold boots passed](https://github.com/ukeme02/kogg-os/actions/runs/51342955331) on a Linux runner with the prebuilt AOSP emulator kernel, framework and vendor files. The emulator saved the Home choice and restored the simulated rear window. Never flash an emulator image to a handset.

Run the [Android emulator lab](platform/avd/README.md) to test the signed release or build the current platform app with both Settings shortcuts on Android 16 or 17. The [GitHub workflow](https://github.com/ukeme02/kogg-os/actions/workflows/android-lab.yml) uses a temporary virtual phone with Play20C display sizes and saves screenshots and test results.

The separate [Cuttlefish source target](platform/README.md) integrates these changes into an AOSP source tree. Its complete build and boot test are pending. The signed APK remains the installable release for the Play20C.

## Get started

Open the signed APK in Android Files and review the installation prompt. Launch **KOGG-OS** and tap **Mini screen** to set a start page, adjust rotation or try **Test message pop-up**. The front preview uses sample data.

To make KOGG-OS your default or switch back, go to **Android Settings → Apps → Default apps → Home app**. The switch in **Mini screen** controls the rear panel independently.

Home requires Android 8.0 or later. The rear panel needs a public 240 × 296 Android presentation display in either orientation. HONOR controls wake gestures and timeout. Rear capture and recent photo review require Android 10 or later.

## Get around

| Where | What to do |
| --- | --- |
| Home | Swipe up for apps. Hold an icon to move, replace or unpin it. |
| Left half of Home | Swipe down below the status bar for notifications. Tap one to expand it. Dismiss also clears the alert in Android. |
| Right half of Home | Swipe down for quick controls. Adjust media volume or Home brightness. **Reset** restores system brightness. |
| Wallpaper | Hold an empty area for Control centre, fonts, wallpaper and icon sizes. Tap the large clock for Clock Studio. |
| Rear display | Swipe sideways between Clock, Alerts, Music, Tools and Camera. Swipe vertically in Tools for the timer, stopwatch and calendar. |
| Android Quick Settings | Open **Mini screen → Quick access**. Add **KOGG inbox** to open notifications from another app or **KOGG controls** for the control panel. The **Mini screen** tile toggles the rear panel. You can move or remove all three in Android’s tile editor. |

## Rear camera and photo review

1. Unlock the phone and tap the camera beside Search. Allow camera access, tap **Start preview**, keep the front controls open and wake the mini screen.
2. Tap the live image for **Rotate**, **Flip** and **Fill/Fit**. Fit shows the whole image. Fill crops the edges on screen. These adjustments affect only the viewfinder and photo review. The saved file stays unchanged.
3. Tap the white rear shutter to save a JPEG in `DCIM/KOGG-OS`. The photo appears on the back and is visible in your phone’s gallery.

Open **Mini screen → View photos** to browse recent KOGG shots. **Choose a photo** uses Android’s picker to share just the selected image. The live camera stops when you leave the controls, lock the phone or let the rear screen sleep.

## Notifications and privacy

Optional **Notification access** lets KOGG-OS read active alerts. **Previews & voice replies** starts enabled. Turn it off before granting access to show only app names and counts. Message text stays hidden while locked. Anyone looking at the back of an unlocked phone may see a preview.

**Reply** appears for compatible notifications. Your speech provider may process audio online. Review the draft on the front and tap **Send** to confirm. KOGG-OS saves no message history and requests no internet permission. Revoke notification access in Android Settings at any time.

## Updates

Download a newer signed APK. In **Control centre → KOGG-OS updates → Check local APK**, select the file to compare its app ID, signing certificate, Android requirement and build number against the installed version. This is a preliminary check. If the signer differs, stop and keep the installed app.

Open the same file in Android Files to approve the update. Android verifies the APK signature and integrity and checks that the signer can update the installed app. **Check Android updates** opens the phone’s system updater separately.

## Build from source

Use JDK 17, Gradle 8.9 and the Android SDK with platform 35 installed. Set `ANDROID_HOME` to your SDK directory. This repository uses Android Gradle Plugin 8.7.3 and relies on a local Gradle installation.

From the repository root, build the debug APK with

```sh
gradle :app:assembleDebug
```

The output is `app/build/outputs/apk/debug/app-debug.apk`. To build and install on a connected Android test device with USB debugging authorised, run

```sh
gradle :app:installDebug
```

Debug builds use `dev.rearclock.play20c.debug` so they can coexist with the release app, `dev.rearclock.play20c`. Each has its own settings and notification access.

## Project files

Browse the [Android source](app/src/dev/rearclock/play20c/) and [Nunito Sans font licence](app/assets/OFL.txt). Cloudflare Pages serves [kogg-os.pages.dev](https://kogg-os.pages.dev/) directly from [site/](site/). Serve that directory locally with any static server. The web demo uses sample content and local time.
