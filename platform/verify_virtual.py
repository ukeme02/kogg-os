#!/usr/bin/env python3
"""Check a running KOGG Cuttlefish guest. No writes unless --select-home is explicit."""

import argparse
import re
import subprocess
import sys


GUEST = {
    "ro.product.device": "vsoc_x86_64_only",
    "ro.product.name": "kogg_cf_x86_64_only_phone",
    "ro.hardware": "cutf_cvm",
    "ro.hardware.virtual_device": "1",
    "sys.boot_completed": "1",
}
APP = "dev.rearclock.play20c"
HOME = APP + "/.HomeActivity"
STOCK = "com.android.launcher3"
RECENTS = STOCK + "/com.android.quickstep.RecentsActivity"
HOME_INTENT = ("--components", "--user", "0", "-a", "android.intent.action.MAIN",
               "-c", "android.intent.category.HOME")


class CheckFailed(Exception):
    pass


def require(ok, reason):
    if not ok:
        raise CheckFailed(reason)


def check_tiles(value, allow_unset=True):
    if value in ("", "null"):
        require(allow_unset, "Cannot resolve a built-in Quick Settings layout.")
        print("SKIP  Android has not populated Quick Settings for user 0 yet.")
        return
    tiles = {s.strip() for s in value.split(",")}
    for cls in ("PanelTile", "RearTile"):
        forms = {f"custom({APP}/{prefix}.{cls})" for prefix in ("", APP)}
        require(tiles & forms, f"Quick Settings for user 0 is missing {cls}.")
    if allow_unset:
        print("PASS  Both KOGG tiles are in Quick Settings.")


def display_report(report):
    """Check the current mode, not a matching inactive entry in supportedModes."""
    for line in report.splitlines():
        display = re.match(r"\s*Display id ([1-9]\d*):", line)
        if not display or "FLAG_PRIVATE" in line or "FLAG_PRESENTATION" not in line:
            continue
        mode = re.search(r", mode (\d+),", line)
        if not mode:
            continue
        size = re.search(r"\{id=" + mode[1] + r",[^{}]*?width=(\d+), height=(\d+),", line)
        if size and set(size.groups()) == {"296", "240"}:
            return (f"INFO  Display {display[1]} offers a public 296x240 presentation mode. "
                    "Touch, wake and physical rear-panel behavior remain untested.")
    return ("INFO  No public secondary 296x240 presentation mode confirmed. "
            "The Mini screen preview alone cannot verify the physical panel.")


def verify(adb, serial, select_home=False):
    require(re.fullmatch(r"[A-Za-z0-9_\[.][A-Za-z0-9_:\[\].-]*", serial),
            "Supply an explicit Cuttlefish ADB serial.")

    def shell(*args):
        result = subprocess.run(
            [adb, "-s", serial, "shell", *args], stdin=subprocess.DEVNULL,
            capture_output=True, encoding="utf-8", timeout=15, check=True)
        return result.stdout.strip()

    # Until this passes, read only the individual identity and boot properties.
    for key, expected in GUEST.items():
        require(shell("getprop", key) == expected,
                f"Expected {key}={expected}. Refusing this target.")
    print("PASS  Running KOGG x86_64 Cuttlefish guest verified.")

    def package(*args):
        return shell("cmd", "package", *args)

    path = package("path", "--user", "0", APP)
    require(path == "package:/product/app/KoggHome/KoggHome.apk",
            "Expected the built-in KoggHome APK under /product/app/KoggHome/.")
    homes = package("query-activities", *HOME_INTENT).splitlines()
    require(HOME in homes, "KoggHome is unavailable as a Home activity.")
    require(any(h.startswith(STOCK + "/") for h in homes), "Launcher3 Home is unavailable.")
    print("PASS  KoggHome is built into /product and both Home choices are available.")

    settings_entries = package("query-activities", "--components", "--user", "0",
                               "-a", "com.android.settings.action.EXTRA_SETTINGS", "-p", APP)
    for action, component_name in (
        ("android.service.notification.action.SETTINGS_HOME", ".MainActivity"),
        (APP + ".NOTIFICATION_SETTINGS", ".MiniAlertSettings"),
    ):
        expected = APP + "/" + component_name
        require(expected in settings_entries.splitlines(), f"Missing Settings entry {component_name}.")
        resolved = package("resolve-activity", "--components", "--user", "0", "-a", action,
                           "-c", "android.intent.category.DEFAULT", "-p", APP)
        require(resolved == expected, f"{action} does not resolve to {component_name}.")
    print("PASS  The Display and Notifications entries and alert settings links resolve.")

    def resource(pkg, key):
        return shell("cmd", "overlay", "lookup", "--user", "0", pkg, f"{pkg}:string/{key}")

    for key in ("config_bodyFontFamily", "config_headlineFontFamily"):
        require(resource("android", key) == "kogg-nunito-expanded",
                f"The framework is missing the KOGG font for {key}.")
    for key in ("quick_settings_tiles_default", "quick_settings_tiles_new_default"):
        check_tiles(resource("com.android.systemui", key), allow_unset=False)
    print("PASS  The framework font names and both SystemUI tile layouts are configured.")

    component = shell("cmd", "overlay", "lookup", "--user", "0", "android",
                      "android:string/config_recentsComponentName")
    require(component == RECENTS, "Android does not point to Quickstep Recents.")
    services = package("query-services", "--components", "--user", "0",
                       "-a", "android.intent.action.QUICKSTEP_SERVICE", "-p", STOCK)
    require(STOCK + "/com.android.quickstep.TouchInteractionService" in services.splitlines(),
            "Launcher3's Quickstep service is unavailable.")
    print("PASS  Android still uses the stock Quickstep configuration and service.")
    check_tiles(shell("settings", "--user", "0", "get", "secure", "sysui_qs_tiles"))
    print(display_report(shell("cmd", "display", "get-displays")))

    def current_home():
        result = package("resolve-activity", *HOME_INTENT)
        require(re.fullmatch(r"[\w.]+/[\w.$]+", result), "Cannot resolve Home for user 0.")
        return result

    current = current_home()
    if select_home and current != HOME:
        # Check again in the same guest shell as the only write. A serial may be
        # reassigned between ADB calls. This string contains only fixed constants.
        guards = " && ".join(f'[ "$(getprop {k})" = "{v}" ]' for k, v in GUEST.items())
        result = shell(f"{guards} && cmd package set-home-activity --user 0 {HOME}")
        require(result == "Success", "Android did not confirm the Home change.")
        current = current_home()
        require(current == HOME, "Home selection could not be verified after the change.")
    print("INFO  User 0 Home resolves to " + current)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--serial", required=True, help="Cuttlefish ADB serial, e.g. localhost:6520")
    parser.add_argument("--adb", default="adb", help="Path to the ADB executable")
    parser.add_argument("--select-home", action="store_true",
                        help="After verification, select KoggHome for guest user 0")
    args = parser.parse_args(argv)
    try:
        verify(args.adb, args.serial, args.select_home)
    except CheckFailed as exc:
        print("FAIL  " + str(exc), file=sys.stderr)
        return 1
    except (OSError, subprocess.SubprocessError, UnicodeError):
        print("FAIL  ADB command failed. Check the guest, serial and ADB path.", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
