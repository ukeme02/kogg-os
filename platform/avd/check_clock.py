"""Exercise Clock Studio on the Android lab's disposable emulator only."""

import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APP = "dev.rearclock.play20c"


def shell(*args):
    return subprocess.run(
        ["adb", "-s", "emulator-5554", "shell", *args], check=True, timeout=30,
        capture_output=True, encoding="utf-8"
    ).stdout.strip()


def studio():
    path = "/data/local/tmp/kogg-clock.xml"
    # UIAutomator can exit successfully without a new dump while the guest
    # is settling after a cold boot. Repeat only the read, never a tap.
    for attempt in range(5):
        shell("rm", "-f", path)
        try:
            shell("uiautomator", "dump", "--compressed", path)
            tree = ET.fromstring(shell("cat", path))
            nodes = [n for n in tree.iter("node") if n.get("package") == APP]
            if not any(n.get("text") == "Clock Studio" for n in nodes):
                raise RuntimeError("Clock Studio is not in the foreground")
            break
        except (ET.ParseError, subprocess.CalledProcessError, subprocess.TimeoutExpired, RuntimeError) as err:
            print("Waiting for Clock Studio", attempt + 1, str(err), flush=True)
            if attempt == 4:
                raise
            time.sleep(2)
    for node in nodes:
        description = node.get("content-desc", "")
        if description.startswith("Rotate clock"):
            print(description, node.get("bounds"), flush=True)
    return nodes


def button(nodes, title):
    matches = [n for n in nodes if n.get("clickable") == "true"
               and n.get("enabled") == "true"
               and title in (n.get("text"), n.get("content-desc"))]
    if len(matches) != 1:
        raise RuntimeError(f"Expected one enabled {title} button, found {len(matches)}")
    return matches[0]


def select(nodes, title):
    bounds = button(nodes, title).get("bounds", "")
    x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", bounds))
    if not (0 <= x1 < x2 <= 720 and 0 <= y1 < y2 <= 1576):
        raise RuntimeError(f"Unexpected bounds for {title}")
    print("Clock Studio tap", title, bounds, flush=True)
    shell("input", "-d", "0", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    return studio()


def check(nodes, face):
    if button(nodes, face).get("selected") != "true":
        raise RuntimeError(f"{face} is not selected")
    if not any(n.get("text", "").startswith(face + " ") for n in nodes):
        raise RuntimeError(f"Missing {face} in the live preview summary")


if __name__ == "__main__":
    if (len(sys.argv) != 3 or sys.argv[1] != "emulator-5554"
            or sys.argv[2] not in ("select", "restored")
            or (shell("getprop", "ro.kernel.qemu") != "1"
                and shell("getprop", "ro.boot.qemu") != "1")):
        sys.exit("Use the Android lab emulator")
    shell("am", "start", "-W", "-a", APP + ".STUDIO", "-n", APP + "/.HomeActivity")
    layout = select(studio(), "Clock")
    check(layout, "Stacked")
    if sys.argv[2] == "select":
        layout = select(layout, "Analog")
        check(layout, "Analog")
        layout = select(layout, "Stacked")
        check(layout, "Stacked")
        # Stacked is also the factory default. A nondefault rotation helps
        # distinguish retained preferences from an empty preferences file.
        layout = select(layout, "Rotate clock by 90 degrees. Current setting 90 degrees")
        check(layout, "Stacked")
    # Preview size and labels change on the next layout pass. Read fresh
    # snapshots before concluding that a tap failed. Never tap Rotate twice.
    expected = "Rotate clock by 90 degrees. Current setting 180 degrees"
    for attempt in range(3):
        if any(n.get("content-desc") == expected for n in layout):
            break
        layout = studio()
    check(layout, "Stacked")
    button(layout, expected)
