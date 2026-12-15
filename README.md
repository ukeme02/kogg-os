# KOGG-OS

KOGG-OS is an Android launcher and mini screen companion designed for the **HONOR Play20C**. Pin your favourite apps on the front, then turn the phone over to read an alert, pause a song or check a timer.

It runs as a regular Android app. Your existing firmware, lock screen and system settings stay in place. You can try the launcher before making it your default Home app.

[Try the mini screen](https://kogg-os.pages.dev/#mini-screen) · [Website source](site/) · [Changelog](CHANGELOG.md) · [Android project](app/)

## Get around

| Where | What to do |
| --- | --- |
| Home | Swipe up to find an app. Hold an icon to replace it or move it to the dock. |
| Controls | Swipe down on Home to change the wallpaper, interface font or icon size. |
| Clock Studio | Choose a clock face, numerals, colours and background. Save a preset to use again. |
| Mini screen | Pick a start page, rotate the display in quarter turns and try a sample alert. |
| Back of the phone | Swipe sideways between Clock, Alerts, Music and Tools. Tap the clock to jump to alerts. |
| Tools | Swipe up or down to switch between a countdown, stopwatch and month calendar. |

## Try it on a phone

1. Install a [debug build](#build-from-source) and open **KOGG-OS**. Swipe down and choose **Mini screen**. You can also open **Mini screen** directly from the app drawer.
2. Wake the rear display, turn on the mini screen switch and choose your start page. Use **Rotate mini screen** if the clock faces sideways.
3. Try **Test message pop-up** before enabling real alerts. The front preview uses sample data.
4. To use KOGG-OS every time you press Home, select **Use KOGG-OS as Home** in controls. To switch back, open Android Settings, search for **Home app** and choose your previous launcher.

The app requires Android 8.0 (API 26) or later. Rear controls depend on Android exposing a public 240 × 296 presentation display in either orientation. The front preview can work without that hardware. HONOR controls wake gestures and screen timeout.

## Notifications and privacy

Android notification access is optional and permits KOGG-OS to read active notifications. **Previews & voice replies** starts enabled. Turn it off before granting access if you prefer to show only app names and counts. Message text stays hidden while the phone is locked. Anyone looking at the back of an unlocked phone may see a preview.

With access enabled, tap a notification to read the text its app provides. **Reply** appears when the source app offers a compatible reply action. Your phone's speech recognizer may process audio online. Review the draft on the front screen and tap **Send** to confirm.

You can turn off **Message pop-ups** separately or revoke **Notification access** in Android Settings. The launcher requests no internet permission.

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

## Updates

**KOGG-OS updates** compares a local APK's app ID, signing certificate, Android requirement and build number with the installed app. Android performs the final integrity check when you choose to install an update. The separate system update shortcut opens Android settings where available.

## Project files

The [Android source](app/src/dev/rearclock/play20c/) contains the Home launcher, mini screen, notification listener and clock editor. The [site directory](site/) contains the public landing page. The bundled Nunito Sans typeface includes its [SIL Open Font License](app/assets/OFL.txt).

## Website

The landing page uses local HTML, CSS, JavaScript and assets. Serve the `site` directory with a static server for development. The demo uses local time and fictional content. It does not read phone notifications, record speech or control a real device.

Cloudflare Pages serves the contents of `site` directly, with no build step. The public site is at [kogg-os.pages.dev](https://kogg-os.pages.dev/).
