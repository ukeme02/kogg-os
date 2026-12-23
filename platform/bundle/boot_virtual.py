#!/usr/bin/env python3
"""Run a verified local KOGG x86_64 guest with its own new AVD profile."""
import argparse
import os
from pathlib import Path
import platform
import shutil
import subprocess
from tempfile import TemporaryDirectory
import time
from zipfile import ZipFile

import assemble
import delta

NAME = "KoggVirtual16"
PORT = "5580"
APP = "dev.rearclock.play20c"


def setup_dual(adb, process, env):
    """Reproduce the test runner's first setup on the local virtual phone only."""
    def guest(*args):
        return subprocess.run([str(adb), "-s", "emulator-" + PORT, *args], env=env,
                              capture_output=True, text=True, check=True, timeout=12).stdout.strip()

    def shell(*args):
        return guest("shell", *args)

    deadline = time.monotonic() + 300
    while time.monotonic() < deadline and process.poll() is None:
        try:
            if shell("getprop", "sys.boot_completed") == "1":
                break
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            pass
        time.sleep(2)
    else:
        raise RuntimeError("KOGG emulator did not start on port " + PORT)
    delta.require(guest("emu", "avd", "name").splitlines()[:1] == [NAME], "Unexpected AVD")
    delta.require(shell("getprop", "ro.kernel.qemu") == "1" or shell("getprop", "ro.boot.qemu") == "1",
                  "Expected an emulator")
    delta.require(shell("getprop", "ro.product.model") == "KOGG-OS Virtual Phone"
                  and shell("getprop", "ro.product.cpu.abi") == "x86_64", "Unexpected virtual product")
    delta.require(shell("cat", "/product/etc/kogg-release").startswith("KOGG-OS 0.1-dev\n"),
                  "Missing development release record")
    delta.require(process.poll() is None, "Emulator closed")
    shell("cmd", "package", "set-home-activity", "--user", "0", APP + "/.HomeActivity")
    shell("settings", "put", "global", "overlay_display_devices", "296x240/213,secure,own_content_only")
    shell("am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")
    delta.require(shell("cmd", "role", "get-role-holders", "android.app.role.HOME") == APP,
                  "Choose KOGG-OS in the guest's default apps")
    print("Selected KOGG Home and requested the 296 × 240 virtual display.", flush=True)


def check_disk(system, manifest):
    for required in ("kernel-ranchu", "ramdisk.img", "vendor.img", "build.prop", "source.properties"):
        delta.regular(system / required)
    delta.require(delta.digest(system / "system.img") == manifest["target_sha256"],
                  "Unexpected virtual system disk")
    delta.require(delta.digest(system / delta.PARAMS) == manifest["params_sha256"],
                  "Unexpected boot parameters")


def boot(archive, bundle, home, sdk, extract_only, dual=False):
    meta = delta.read_manifest(bundle)
    system = home / "images" / "x86_64"
    if not system.is_dir():
        home.mkdir(exist_ok=True, parents=True)
        with ZipFile(archive) as z:
            assemble.check_archive(z, meta)
            needed = sum(i.file_size for i in z.infolist()) + 5 * (1024**3)
            delta.require(shutil.disk_usage(home).free > needed, "Use a disk with at least 8 GiB free")
            with TemporaryDirectory(dir=home) as temp:
                staging = Path(temp) / "images"
                z.extractall(staging)
                check_disk(staging / "x86_64", meta)
                staging.rename(home / "images")
    else:
        check_disk(system, meta)
    if extract_only:
        print("Verified emulator files in", system)
        return
    osname = platform.system()
    if platform.machine().lower() not in ("x86_64", "amd64"):
        raise SystemExit("Use an x86_64 computer with hardware virtualization")
    if not sdk:
        raise SystemExit("Set ANDROID_HOME to the Android SDK folder first.")
    sdk = Path(sdk).resolve()
    emulator = sdk / "emulator" / ("emulator.exe" if osname == "Windows" else "emulator")
    manager = sdk / "cmdline-tools/latest/bin" / ("avdmanager.bat" if osname == "Windows" else "avdmanager")
    if not all(f.is_file() for f in (manager, emulator)):
        raise SystemExit("Install the emulator and SDK command-line tools first.")
    # The AVD directory is separate from every existing Android virtual device.
    profiles = home / "profiles"
    profiles.mkdir(exist_ok=True)
    env = dict(os.environ, ANDROID_HOME=str(sdk), ANDROID_AVD_HOME=str(profiles))
    avd = profiles / (NAME + ".avd")
    config = avd / "config.ini"
    if not config.exists():
        subprocess.run([str(manager), "create", "avd", "--name", NAME, "--package", delta.SDK,
                        "--device", "pixel_5"], input="no\n", text=True, check=True, env=env)
        settings = {"image.sysdir.1": str(system) + os.sep, "hw.lcd.width": "720", "hw.lcd.height": "1576",
                    "hw.lcd.density": "272", "hw.ramSize": "3072", "showDeviceFrame": "no"}
        lines = [line for line in config.read_text().splitlines() if line.split("=")[0].strip() not in settings]
        lines.extend(f"{k}={v}" for k, v in settings.items())
        config.write_text("\n".join(lines) + "\n")
    args = [str(emulator), "-avd", NAME, "-sysdir", str(system), "-system", str(system / "system.img"),
            "-no-snapshot", "-no-metrics", "-gpu", "swiftshader", "-accel", "on", "-cores", "2",
            "-memory", "3072", "-camera-back", "none", "-camera-front", "none"]
    if not dual:
        subprocess.run(args, check=True, env=env)
        return
    adb = sdk / "platform-tools" / ("adb.exe" if osname == "Windows" else "adb")
    delta.require(adb.is_file(), "Install Android SDK platform-tools first")
    with subprocess.Popen(args + ["-port", PORT], env=env) as process:
        try:
            setup_dual(adb, process, env)
        except BaseException:
            if process.poll() is None:
                process.terminate()
            raise
        if process.wait():
            raise RuntimeError("Emulator exited with a failure")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path, help="Local KOGG development ZIP")
    parser.add_argument("bundle", type=Path, help="Matching build delta folder")
    parser.add_argument("home", type=Path, help="New local emulator work directory")
    parser.add_argument("--sdk", default=os.environ.get("ANDROID_HOME"))
    parser.add_argument("--extract-only", action="store_true")
    parser.add_argument("--setup-dual", action="store_true",
                        help="Select KOGG Home and enable a simulated rear display in the new virtual device")
    args = parser.parse_args()
    boot(args.archive, args.bundle, args.home.resolve(), args.sdk, args.extract_only, args.setup_dual)
