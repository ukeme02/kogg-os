# KOGG-OS Cuttlefish source target

For ARM64 see the [offline Android 16 partition](arm64/README.md) or the [source-based generic ARM64 target](arm64_source/README.md). Neither is a tested Play20C firmware release.

For the **boot-tested Android 16 development image**, see the [x86_64 emulator product](image/README.md). It uses a prebuilt AOSP base. This page covers the separate source build.

**Android 16 engineering preview · x86_64 Cuttlefish only**

This is a source target for a virtual Android phone. The project has passed component checks. A complete system build and first boot are still pending. No physical handset image or production OTA is available. Never flash these outputs to an HONOR phone.

For an app test on a prebuilt Android 16 or 17 image, use the [Android emulator lab](avd/README.md). It runs independently of the Cuttlefish build.

## What changes inside Android

| Component | Product change | What still needs a running guest |
| --- | --- | --- |
| Home | Compile the app in this repository as an ordinary product app using Soong. Keep Launcher3 Quickstep for Recents and fallback. | Select KOGG and test Home, Back, recent apps and gestures. |
| Settings | The [product manifest](settings/README.md) adds Mini screen under Display and Mini screen alerts under Notifications → Privacy. | Confirm that the alert link scrolls to notification controls. Check Back and primary profile visibility for both shortcuts. |
| Quick Settings | Add KOGG panel and Mini screen after Internet and Bluetooth in both AOSP default layouts. Offer KOGG inbox through Edit. | Confirm the three actions on a fresh user, including after a restart. Existing user layouts are preserved. |
| Notifications | Adjust compact panel margins, card corners and quick tile spacing with SystemUI resources. Keep Android's notification service, lock-screen redaction and permission model. | Check clipped text, expanded alerts, reply, grouping and lock behavior. |
| Type | Register the bundled [Nunito Sans](../app/assets/OFL.txt) variable font at width 125 for framework body and headline resources. Keep script fallback. | Check text shaping and common languages at normal and large font scales. Apps can use their own typefaces. |
| Updates | Include an optional development A/B OTA target and a local package checker. | Test installation, reboot, rollback and data retention on disposable guests. |

The product does not grant camera or notification access automatically. The app keeps its existing user controls. The development build uses AOSP test signing. Do not mix it with production APK updates or use personal accounts on the test image.

## Build on a Linux development host

Start with the [AOSP prerequisites](https://source.android.com/docs/setup/start/requirements), an x86_64 Linux machine, Python 3.10+, 64 GB RAM and at least 400 GB of free disk. Install [Cuttlefish host packages and KVM](https://source.android.com/docs/devices/cuttlefish/get-started) before attempting to run the guest. Use a separate checkout and keep this repository outside it.

The tag fixes a reproducible development baseline. It is not a current security release. These commands start in this repository and use a new, empty directory. The Android sync is a large download.

```sh
export KOGG_ROOT="$PWD"
export AOSP_ROOT="$HOME/kogg-aosp-r4"
mkdir "$AOSP_ROOT" && cd "$AOSP_ROOT" || exit 1
repo init -u https://android.googlesource.com/platform/manifest -b android-16.0.0_r4
repo sync -c -j8
bash "$KOGG_ROOT/platform/build_virtual.sh" "$AOSP_ROOT" --check
bash "$KOGG_ROOT/platform/build_virtual.sh" "$AOSP_ROOT" --build
```

The check validates the manifest tag, [base product](https://android.googlesource.com/device/google/cuttlefish/+/refs/tags/android-16.0.0_r4/vsoc_x86_64_only/phone/aosp_cf.mk) and upstream resource names. It cannot verify every project revision or substitute for compilation. Staging adds only `device/kogg/cuttlefish` and `packages/apps/KoggHome`. It refuses conflicts and repeated identical runs add no files. Review local edits separately before using a fresh tree for changed sources.

For a development update package use `--ota` in place of `--build`. The wrapper builds the guest, runs `m otapackage` and checks the virtual product identity, A/B metadata, wipe and downgrade flags, payload length and SHA-256. This verifies consistency within a locally built ZIP. It does not authenticate the signer or establish compatibility with installed firmware. Release signing, key rotation, a delivery service and recovery testing remain separate work.

## Boot and verify a disposable guest

After a successful build, in a shell with the same paths set, run

```sh
cd "$AOSP_ROOT"
source build/envsetup.sh
lunch kogg_cf_x86_64_only_phone-aosp_current-userdebug
launch_cvd --daemon --start_webrtc=true \
  --display0=width=720,height=1576,dpi=272 \
  --display1=width=296,height=240,dpi=213
adb devices
```

Complete guest setup, open Quick Settings once, then use the actual **virtual** ADB serial. The second command below changes only the verified guest's Home selection for user 0.

```sh
python3 -B "$KOGG_ROOT/platform/verify_virtual.py" --serial localhost:6520
python3 -B "$KOGG_ROOT/platform/verify_virtual.py" --serial localhost:6520 --select-home
```

The verifier checks the guest, APK location, Home choices, Quickstep, Settings discovery, font references and both SystemUI layouts. A missing presentation display or an unpopulated tile setting is reported separately. Verify the actual UI with a fresh guest. The simulated second display may lack the public presentation flag, touch routing or vendor wake gestures. These cannot be inferred from a screenshot or resolution. Use the mini-screen preview for layout review if the display is unavailable.

Use a test notification with no personal content. Verify locked text stays hidden. Exercise the clock, media controls, camera framing, review and privacy indicators with virtual inputs. Confirm the original controls remain available when the simulated display disconnects.

## Run checks without Android or a device

From the repository root, run

```sh
python3 -B -m unittest discover -s platform/tests -v
python3 -B platform/verify_upstream.py
```

The tests use synthetic source trees, fake ADB replies and in-memory OTA examples. Set `KOGG_MERGED_MANIFEST` to a merged app manifest in text XML format to also verify Android's manifest merger output. The second command downloads five pinned source files from Google, verifies their hashes and tests staging in a temporary directory. Neither command needs cloud compute. The Cuttlefish guest verifier requires an explicit ADB serial and rejects nonmatching targets before making a change. The separate emulator lab only targets its own named virtual phone on a disposable runner.

## Verify the Android resource replacements

Use Android SDK Build Tools 35.0.1 to check that AAPT2 can link KOGG’s framework font names, SystemUI dimensions and Quick Settings lists against Android 16. From the repository root, run

```sh
python3 -B platform/verify_resource_link.py --aapt2 "$ANDROID_HOME/build-tools/35.0.1/aapt2"
```

This fetches and verifies the same five pinned files as the upstream check. To work offline, add `--source-root /path/to/checkout` with those files at their original paths. The verifier creates two small test packages in a temporary directory, checks the linked resource values and removes the temporary files. It does not install packages or contact a device. A complete Android build is still required to evaluate actual system rendering.

## Physical device milestones

A new phone port needs manufacturer-supported boot and recovery paths, a board target with vendor support, working verified boot and an update strategy. Preserve the rear display controller, camera, touch routing and power policy. Validate telephony, data, sensors, charging, suspend, biometrics, encryption and rollback on matching hardware. A generic Android image cannot establish any of these properties. No stock firmware, keys or device-specific dumps are included here.
