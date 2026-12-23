#!/usr/bin/env python3
"""Run a verified local KOGG x86_64 guest with its own new AVD profile."""
import argparse
import os
from pathlib import Path
import platform
import shutil
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile

import assemble
import delta

NAME = "KoggVirtual16"


def check_disk(system, manifest):
    for required in ("kernel-ranchu", "ramdisk.img", "vendor.img", "build.prop", "source.properties"):
        delta.regular(system / required)
    delta.require(delta.digest(system / "system.img") == manifest["target_sha256"],
                  "Unexpected virtual system disk")
    delta.require(delta.digest(system / delta.PARAMS) == manifest["params_sha256"],
                  "Unexpected boot parameters")


def boot(archive, bundle, home, sdk, extract_only):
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
    subprocess.run(args, check=True, env=env)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path, help="Local KOGG development ZIP")
    parser.add_argument("bundle", type=Path, help="Matching build delta folder")
    parser.add_argument("home", type=Path, help="New local emulator work directory")
    parser.add_argument("--sdk", default=os.environ.get("ANDROID_HOME"))
    parser.add_argument("--extract-only", action="store_true")
    args = parser.parse_args()
    boot(args.archive, args.bundle, args.home.resolve(), args.sdk, args.extract_only)
