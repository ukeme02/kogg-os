#!/usr/bin/env bash
# Only run in the disposable Linux VM of the public Android lab workflow.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${KOGG_HOST:-}" == github-hosted && "${RUNNER_OS:-}" == Linux ]] || {
  echo "Use the public GitHub Actions Android lab on a fresh hosted runner." >&2
  exit 2
}
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_AVD_HOME="$RUNNER_TEMP/kogg-avds"
mkdir -p "$ANDROID_AVD_HOME" lab-results
report() { echo "$*" | tee -a lab-results/report.txt; }
trap 'echo "Android lab check failed at line $LINENO" >&2' ERR
apk="$RUNNER_TEMP/KOGG-OS.apk"
case "$KOGG_ANDROID" in
  16) api=36; platform=android-36 ;;
  17) api=37; platform=android-37.0 ;;
  *) echo "Unsupported Android release"; exit 2 ;;
esac
name="KoggLab$api"
package=dev.rearclock.play20c
target="system-images;$platform;default;x86_64"
serial=emulator-5554
guest() { adb -s "$serial" "$@"; }
shell() { guest shell "$@"; }
image() { guest exec-out screencap -p > "lab-results/$1.png"; }
[[ -c /dev/kvm ]] || { echo "No KVM on this runner"; exit 1; }
if [[ ! -w /dev/kvm ]]; then
  sudo chgrp "$(id -gn)" /dev/kvm
  sudo chmod g+rw /dev/kvm
fi
case "$KOGG_VARIANT" in
  release)
    curl --fail --silent --show-error --location --retry 3 \
      https://github.com/ukeme02/kogg-os/releases/download/v1.3.2/KOGG-OS.apk -o "$apk"
    echo "7c3560ff9a4a1d0034b2370167d857ae17d2b4433181dcb9be4bee9c2a7a4a70  $apk" | sha256sum --check
    report "KOGG 1.3.2 release SHA-256 matched"
    ;;
  product-app)
    bash platform/avd/build-product-app.sh "$apk"
    report "Compiled the product app with Settings manifest from $GITHUB_SHA"
    ;;
  *) exit 2 ;;
esac
if [[ "$api" == 37 ]]; then
  # The runner's old avdmanager can silently treat android-37.0 as android-0.
  sdkmanager --install 'cmdline-tools;22.0' > "$RUNNER_TEMP/tools.log" 2>&1 || {
    tail -c 1200 "$RUNNER_TEMP/tools.log"; exit 1;
  }
  export PATH="$ANDROID_HOME/cmdline-tools/22.0/bin:$PATH"
  sdkmanager --version
fi
sdkmanager --install "emulator" "platform-tools" "$target" > "$RUNNER_TEMP/sdk.log" 2>&1 || {
  tail -c 1400 "$RUNNER_TEMP/sdk.log"; exit 1;
}
printf 'no\n' | avdmanager create avd --name "$name" --package "$target" --device pixel_5
grep -Fx "target=$platform" "$ANDROID_AVD_HOME/$name.ini"
sed -i -E '/^(hw\.lcd\.(width|height|density)|hw\.ramSize|showDeviceFrame) *=/d' "$ANDROID_AVD_HOME/$name.avd/config.ini"
cat >> "$ANDROID_AVD_HOME/$name.avd/config.ini" <<'EOF'
hw.lcd.width=720
hw.lcd.height=1576
hw.lcd.density=272
hw.ramSize=3072
showDeviceFrame=no
EOF
adb start-server
render=(-gpu swiftshader)
if [[ "$api" == 37 ]]; then
  render=(-gpu software)
fi
boot_guest() {
emulator -avd "$name" -port 5554 -no-window -no-audio -no-boot-anim -no-snapshot \
  -no-metrics "${render[@]}" -accel on -cores 2 -memory 3072 -camera-back none -camera-front none \
  > "$RUNNER_TEMP/emulator.log" 2>&1 &
pid=$!
cleanup() {
  status=$?
  if (( status != 0 )); then
    grep -E 'ERROR|FATAL|Boot completed' "$RUNNER_TEMP/emulator.log" | tail -n 10 || true
    guest logcat -d -b crash 2>/dev/null | grep -E 'Cmdline:|Abort message:|FATAL EXCEPTION|Fatal signal|Process:|#0[0-4] pc' | cut -c1-205 | tail -20 || true
  fi
  kill "$pid" 2>/dev/null || true
}
trap cleanup EXIT
for i in {1..130}; do
  kill -0 "$pid" || exit 1
  if [[ "$(shell getprop sys.boot_completed 2>/dev/null || true)" == 1 ]]; then break; fi
  sleep 2
done
[[ "$(guest emu avd name | head -1 | tr -d '\r')" == "$name" ]]
[[ "$(shell getprop ro.kernel.qemu)" == 1 || "$(shell getprop ro.boot.qemu)" == 1 ]]
[[ "$(shell getprop sys.boot_completed)" == 1 && "$(shell getprop ro.build.version.sdk)" == "$api" ]]
[[ "$(shell getprop ro.product.cpu.abi)" == x86_64 ]]
report "Android $(shell getprop ro.build.version.release) API $api booted on $name, x86_64"
shell input keyevent KEYCODE_WAKEUP
shell wm dismiss-keyguard
server=$(shell pidof system_server)
[[ -n "$server" ]]
}
check_server() {
  if [[ "$(shell pidof system_server)" != "$server" ]]; then
    report "FAIL Android system service restarted unexpectedly"
    exit 1
  fi
}
boot_guest
shell wm size 720x1576
shell wm density 272
sleep 2
guest install "$apk"
shell cmd package set-home-activity --user 0 "$package/.HomeActivity"
home() { shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME; sleep 2; }
home
shell cmd role get-role-holders android.app.role.HOME | grep -Fx "$package"
shell dumpsys activity activities | grep 'topResumedActivity' | grep -F "$package/.HomeActivity"
report "KOGG Home is the foreground default launcher"
image home
shell am start -W -a android.service.notification.action.SETTINGS_HOME -p "$package"
sleep 2
shell dumpsys activity activities | grep 'topResumedActivity' | grep -F "$package/.MainActivity"
report "KOGG notification preferences opened"
image preferences
home
product_settings() {
  local components
  components=$(shell cmd package query-activities --brief --components -a com.android.settings.action.EXTRA_SETTINGS -p "$package")
  echo "$components"
  grep -Fx "$package/.MainActivity" <<< "$components"
  grep -Fx "$package/.MiniAlertSettings" <<< "$components"
  report "The two product Settings components resolve in Android"
  shell am start -W -a "$package.NOTIFICATION_SETTINGS" -n "$package/.MiniAlertSettings"
  sleep 2
  shell dumpsys activity activities | grep 'topResumedActivity' | grep -E 'dev\.rearclock\.play20c/\.(MiniAlertSettings|MainActivity)'
  image product-alerts
  local ui="$RUNNER_TEMP/alerts.xml"
  shell uiautomator dump --compressed /data/local/tmp/kogg-alerts.xml
  guest pull /data/local/tmp/kogg-alerts.xml "$ui"
  python3 - "$ui" <<'PY'
import sys
import xml.etree.ElementTree as ET
nodes = ET.parse(sys.argv[1]).iter("node")
# MainActivity exposes each row as one labelled accessibility action. Its
# visible child captions are deliberately hidden from accessibility services.
labels = [(n.get("text", "") + " " + n.get("content-desc", "")).strip()
          for n in nodes if n.get("package") == "dev.rearclock.play20c" and n.get("clickable") == "true"]
for title in ("Notification access", "Message pop-ups", "Previews & voice replies"):
    if not any(label.startswith(title) for label in labels):
        raise SystemExit(f"Missing visible {title} action, found {labels!r}")
PY
  report "The mini-screen alerts alias opened notification controls after cold boot"
}
for tile in PanelTile InboxTile RearTile; do
  shell cmd statusbar add-tile "$package/.$tile"
  sleep 1
done
shell cmd statusbar expand-settings
sleep 2
image quick-settings
shell cmd statusbar collapse
sleep 1
test_tile() {
  shell am start -W -a android.settings.SETTINGS
  shell cmd statusbar expand-settings
  sleep 2
  shell cmd statusbar click-tile "$package/.$1"
  for attempt in {1..12}; do
    sleep 1
    if shell dumpsys activity "$package/.HomeActivity" | grep -F "$package.$2" | cut -c1-180; then
      shell dumpsys activity activities | grep 'topResumedActivity' | grep -F "$package/.HomeActivity"
      return
    fi
  done
  shell dumpsys activity activities | grep 'topResumedActivity' || true
  shell logcat -d -t 500 | grep -E 'INBOX|PANEL|[Tt]ileService|[Tt]ileManager|[Tt]ileLifecycle' | cut -c1-230 | tail -15 || true
  return 1
}
failures=0
if test_tile PanelTile QuickPanel; then
report "System Quick Settings opened the KOGG controls"
image controls
else
  report "FAIL controls tile"
  failures=1
fi
if test_tile InboxTile InboxView; then
report "Inbox opened without an account or message access"
else
  report "FAIL inbox tile"
  failures=1
fi
home
# Verify the actual presentation owner, display ID and drawn surface. Android
# tears down overlay windows asynchronously, so require two matching samples.
check_rear() {
  local expected=$1 result="" previous="" attempt
  for attempt in {1..15}; do
    shell cmd display get-displays > "$RUNNER_TEMP/displays.txt" || return 1
    shell dumpsys window windows > "$RUNNER_TEMP/windows.txt" || return 1
    if result=$(python3 -B platform/avd/check_rear.py "$expected" \
        "$RUNNER_TEMP/displays.txt" "$RUNNER_TEMP/windows.txt" 2>&1); then
      if [[ -n "$result" && "$result" == "$previous" ]]; then
        check_server
        report "$result"
        return 0
      fi
      previous=$result
    else
      previous=""
    fi
    sleep 1
  done
  echo "$result" >&2
  grep -E 'Display id [0-9]+:' "$RUNNER_TEMP/displays.txt" | cut -c1-300 || true
  return 1
}
overlay() {
  if [[ "$1" == off ]]; then
    shell settings delete global overlay_display_devices
  else
    shell settings put global overlay_display_devices "$1/213,secure,own_content_only"
  fi
  if ! check_rear "$1"; then report "FAIL display transition to $1"; failures=1; fi
}
clock_studio() {
  if python3 -B platform/avd/check_clock.py "$serial" "$1"; then
    report "Clock Studio verified Stacked ($1)"
  else
    report "FAIL Clock Studio ($1)"
    failures=1
  fi
  check_server
  image "stacked-$1"
  home
}
python3 -B -m unittest discover -s platform/avd -p 'test_*.py'
overlay 296x240
image dual-display
clock_studio select
overlay off
overlay 800x600
overlay 240x296
image portrait
overlay 296x240
check_server
# Power off and boot the same userdata with snapshots disabled. Do not set
# Home or configure either display a second time.
inspect_state() {
  shell pm list packages "$package"
  shell cmd role get-role-holders --user 0 android.app.role.HOME
  shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
  shell settings get global overlay_display_devices
  shell settings get secure sysui_qs_tiles
  shell dumpsys activity activities | grep 'topResumedActivity' || true
}
inspect_state
shell sync
shell reboot -p || true
for i in {1..30}; do
  if ! kill -0 "$pid" 2>/dev/null; then break; fi
  sleep 1
done
if kill -0 "$pid" 2>/dev/null; then guest emu kill; fi
wait "$pid" || true
trap - EXIT
sleep 2
boot_guest
sleep 5
for attempt in {1..20}; do
  if shell cmd role get-role-holders --user 0 android.app.role.HOME | grep -Fx "$package" &&
      shell dumpsys activity activities | grep 'topResumedActivity' | grep -F "$package/.HomeActivity"; then
    break
  fi
  sleep 1
done
inspect_state
image restart
if shell cmd role get-role-holders --user 0 android.app.role.HOME | grep -Fx "$package" &&
    shell dumpsys activity activities | grep 'topResumedActivity' | grep -F "$package/.HomeActivity"; then
  report "Cold boot returned directly to KOGG Home"
else
  report "FAIL KOGG Home after cold boot"
  failures=1
fi
tiles=$(shell settings get secure sysui_qs_tiles)
for tile in PanelTile InboxTile RearTile; do
  if [[ "$tiles" == *"$package/.$tile"* || "$tiles" == *"$package/$package.$tile"* ]]; then
    report "$tile persisted after cold boot"
  else
    report "FAIL $tile after cold boot"
    failures=1
  fi
done
if ! check_rear 296x240; then report "FAIL presentation after cold boot"; failures=1; fi
clock_studio restored
if [[ "$KOGG_VARIANT" == product-app ]]; then product_settings; fi
check_server
cat lab-results/report.txt >> "$GITHUB_STEP_SUMMARY"
exit "$failures"
