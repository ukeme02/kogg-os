#!/usr/bin/env bash
# Build the read-only product and launch only a fresh virtual phone.
set -euo pipefail
[[ "$GITHUB_ACTIONS" == true && "$KOGG_HOST" == github-hosted && "$RUNNER_OS" == Linux ]]
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_AVD_HOME="$RUNNER_TEMP/kogg-virtual"
export PYTHONDONTWRITEBYTECODE=1
work="$RUNNER_TEMP"
mkdir -p "$ANDROID_AVD_HOME"
report() { echo "$*" | tee -a image-results/report.txt; }
report "KOGG-OS 0.1-dev • AOSP 16 x86_64 development image • $GITHUB_SHA"
python3 -m unittest discover -s platform/bundle
python3 -m unittest discover -s platform/avd
bash platform/avd/build-product-app.sh "$work/KoggHome.apk"
bash platform/image/overlays.sh
python3 -m pip install --disable-pip-version-check --only-binary=:all: Pillow==11.3.0
python3 platform/image_art/boot_animation.py "$work/bootanimation.zip" --preview image-results/boot-design.png
python3 platform/image/product.py "$work" "$GITHUB_SHA" | tee -a image-results/files.txt
python3 platform/sign_virtual/sign.py "$work" | tee -a image-results/signing.txt
python3 platform/image/disk.py "$KOGG_BASE/system.img" "$work"
report "Product filesystem, development signatures and five reassembled partitions verified"
sha256sum "$work/kogg-system.img" | tee -a image-results/report.txt
# Keep the original SDK installation separate. Give the AVD a complete
# read-only sysdir so it picks up the matching VerifiedBootParams file.
sys="$work/KoggOS"
mkdir "$sys"
for src in "$KOGG_BASE"/*; do
  case "$(basename "$src")" in
    system.img|VerifiedBootParams.textproto) continue ;;
  esac
  cp -a "$src" "$sys/"
done
ln "$work/kogg-system.img" "$sys/system.img"
cp "$work/VerifiedBootParams.textproto" "$sys/"
[[ -c /dev/kvm ]]
if [[ ! -w /dev/kvm ]]; then
  sudo chgrp "$(id -gn)" /dev/kvm
  sudo chmod g+rw /dev/kvm
fi
name=KoggOS16
printf 'no\n' | avdmanager create avd --name "$name" --package 'system-images;android-36;default;x86_64' --device pixel_5
conf="$ANDROID_AVD_HOME/$name.avd/config.ini"
sed -i -E '/^(image.sysdir.1|hw.lcd.(width|height|density)|hw.ramSize|showDeviceFrame) *=/d' "$conf"
cat >>"$conf" <<EOF
image.sysdir.1=$sys/
hw.lcd.width=720
hw.lcd.height=1576
hw.lcd.density=272
hw.ramSize=3072
showDeviceFrame=no
EOF
adb start-server
guest() { adb -s emulator-5554 "$@"; }
shell() { guest shell "$@"; }
screenshot() { guest exec-out screencap -p > "image-results/$1.png"; }
dump_ui() {
  local path="$1"
  for attempt in {1..4}; do
    shell rm -f "$path"
    if shell uiautomator dump --compressed "$path" && shell test -s "$path"; then return; fi
    sleep 2
  done
  return 1
}
cleanup() {
  if [[ $? != 0 ]]; then
    tail -45 "$work/emulator.log" | cut -c1-200 || true
    timeout 8 adb -s emulator-5554 logcat -b crash -t 45 | cut -c1-180 || true
  fi
  if [[ -n "${pid:-}" ]]; then kill "$pid" 2>/dev/null || true; fi
}
trap cleanup EXIT
boot() {
  emulator -avd "$name" -port 5554 -sysdir "$sys" -system "$sys/system.img" \
    -no-window -no-audio -no-snapshot -no-metrics -gpu swiftshader -accel on \
    -cores 2 -memory 3072 -camera-back none -camera-front none -show-kernel \
    > "$work/emulator.log" 2>&1 &
  pid=$!
  for attempt in {1..110}; do
    kill -0 "$pid"
    if [[ "$(shell getprop sys.boot_completed 2>/dev/null || true)" == 1 ]]; then break; fi
    sleep 2
  done
  [[ "$(guest emu avd name | head -1 | tr -d '\r')" == "$name" ]]
  [[ "$(shell getprop ro.kernel.qemu)" == 1 || "$(shell getprop ro.boot.qemu)" == 1 ]]
  [[ "$(shell getprop sys.boot_completed)" == 1 ]]
  [[ "$(shell getprop ro.product.cpu.abi)" == x86_64 ]]
  report "Boot $1: Android $(shell getprop ro.build.version.release), $(shell getprop ro.product.model)"
  shell cat /product/etc/kogg-release
  shell cat /product/etc/kogg-release | grep -Fx "$GITHUB_SHA"
  shell pm list packages -s -f "$package" | grep -Fx "package:/product/app/KoggHome/KoggHome.apk=$package"
  report "Boot $1: KoggHome is preinstalled under /product/app with Android system status"
  shell input keyevent KEYCODE_WAKEUP
  shell wm dismiss-keyguard
  sleep 3
}
package=dev.rearclock.play20c
boot 1
resources() {
  local overlays tiles components
  overlays=$(shell cmd overlay list | grep 'dev.kogg')
  report "$overlays"
  grep -Fx '[x] dev.kogg.framework' <<< "$overlays"
  grep -Fx '[x] dev.kogg.systemui' <<< "$overlays"
  shell cmd overlay lookup android android:string/config_bodyFontFamily | grep -Fx kogg-nunito-expanded | tee -a image-results/report.txt
  shell cmd overlay lookup com.android.systemui com.android.systemui:dimen/qs_corner_radius | grep -Fx 22.0dip | tee -a image-results/report.txt
  tiles=$(shell settings get secure sysui_qs_tiles)
  report "$tiles"
  [[ "$tiles" == "internet,bt,custom($package/.PanelTile),custom($package/.RearTile),"* ]]
  components=$(shell cmd package query-activities --brief --components -a com.android.settings.action.EXTRA_SETTINGS -p "$package")
  report "$components"
  grep -Fx "$package/.MainActivity" <<< "$components"
  grep -Fx "$package/.MiniAlertSettings" <<< "$components"
}
resources
shell cmd role get-role-holders android.app.role.HOME
if [[ "$(shell cmd role get-role-holders android.app.role.HOME)" != "$package" ]]; then
  shell cmd package set-home-activity --user 0 "$package/.HomeActivity"
  report "Selected KOGG for the emulator Home role during first-run setup"
fi
shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME
sleep 3
screenshot home
shell am start -W -a android.settings.DISPLAY_SETTINGS
sleep 2
screenshot display
for step in 1 2 3; do
  shell input swipe 370 1350 370 255 440
  sleep 1
  dump_ui /data/local/tmp/kogg-display.xml
  if shell cat /data/local/tmp/kogg-display.xml | grep -F 'text="Mini screen"' > /dev/null; then
    report "Mini screen row visible in Android Display settings"
    break
  fi
done
screenshot display-more
shell am start -W -a android.settings.DEVICE_INFO_SETTINGS
sleep 2
screenshot about
shell cmd statusbar expand-settings
sleep 3
screenshot shade
shell cmd statusbar click-tile "$package/.PanelTile"
for attempt in {1..12}; do
  sleep 1
  if shell dumpsys activity "$package/.HomeActivity" | grep -F "$package.QuickPanel" > /dev/null; then break; fi
done
shell dumpsys activity "$package/.HomeActivity" | grep -F "$package.QuickPanel" | cut -c1-180
report "Android Quick Settings opened the KOGG panel"
sleep 1
screenshot panel
shell cmd statusbar collapse
shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME
shell settings put global overlay_display_devices '296x240/213,secure,own_content_only'
sleep 5
rear() {
  shell cmd display get-displays > "$work/displays.txt"
  shell dumpsys window windows > "$work/windows.txt"
  python3 platform/avd/check_rear.py 296x240 "$work/displays.txt" "$work/windows.txt" | tee -a image-results/report.txt
}
rear
screenshot dual
clock_test() {
  sleep 3
  python3 -B platform/avd/check_clock.py emulator-5554 "$1"
  screenshot "clock-$1"
  report "Clock Studio confirmed Stacked with a nondefault rotation ($1)"
  shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME
  sleep 2
}
clock_test select
shell sync
shell reboot -p || true
for attempt in {1..30}; do
  if ! kill -0 "$pid" 2>/dev/null; then break; fi
  sleep 1
done
if kill -0 "$pid" 2>/dev/null; then guest emu kill; fi
wait "$pid" || true
pid=
sleep 3
boot 2
sleep 5
shell cmd role get-role-holders android.app.role.HOME | grep -Fx "$package"
shell dumpsys activity activities | grep 'topResumedActivity' | grep -F "$package/.HomeActivity"
rear
screenshot reboot
resources
clock_test restored
shell am start -W -a "$package.NOTIFICATION_SETTINGS" -n "$package/.MiniAlertSettings"
sleep 3
dump_ui /data/local/tmp/kogg-alerts.xml
for title in "Notification access" "Message pop-ups" "Previews &amp; voice replies"; do
  shell cat /data/local/tmp/kogg-alerts.xml | grep -F "$title" > /dev/null
done
screenshot alert-settings
report "Mini screen alerts opened notification controls after the second boot"
shell input keyevent KEYCODE_BACK
sleep 1
shell am start -W -a com.android.settings.action.EXTRA_SETTINGS -n "$package/.MainActivity"
sleep 2
shell dumpsys activity activities | grep 'topResumedActivity' | grep -F "$package/.MainActivity"
screenshot mini-settings
report "Mini screen opened the built-in preferences after the second boot"
report "Two full boots, Home retained and simulated rear window restored. No APK installed during testing."
python3 platform/bundle/pack.py "$KOGG_BASE/system.img" "$sys/system.img" "$sys/VerifiedBootParams.textproto" image-delta
cat image-results/report.txt >> "$GITHUB_STEP_SUMMARY"
