"""Read two emulator snapshots and check which display owns KOGG's presentation."""

import argparse
from pathlib import Path
import re
import sys


EXPECTED = ("296x240", "240x296", "800x600", "off")
DISPLAY = re.compile(r"(?m)^[ \t]*Display id (\d+):[ \t]*(.*)$")
WINDOW = re.compile(r"(?m)^[ \t]*Window #\d+ Window\{")
OWNER = re.compile(r"^[^}\r\n]*\sdev\.rearclock\.play20c(?=[/}\s])")
PRESENTATION = re.compile(r"\b(?:ty|type)=(?:PRESENTATION|2037)\b")


def active_size(info):
    """Use the current physical mode when a list of supported modes is present."""
    active = re.search(r"\bmode\s+(\d+)\b", info)
    modes = re.findall(r"\{id=(\d+),[^{}]*?\bwidth=(\d+),\s*height=(\d+)\b", info)
    if active and modes:
        for number, width, height in modes:
            if number == active[1]:
                return f"{width}x{height}"
        raise ValueError("current display mode absent from mode list")
    real = re.search(r"\breal\s+(\d+)\s*x\s*(\d+)\b", info)
    if not real:
        raise ValueError("missing current display dimensions")
    return f"{real[1]}x{real[2]}"


def check(expected, displays, windows):
    rows = DISPLAY.findall(displays)
    blocks = WINDOW.split(windows)[1:]
    if not rows or not blocks:
        raise ValueError("empty or unrecognized display or window dump")

    screens = [(number, info) for number, info in rows
               if number != "0" and "FLAG_PRESENTATION" in info]
    panels = [block for block in blocks if OWNER.match(block) and PRESENTATION.search(block)]
    if expected == "off":
        if screens or panels:
            raise ValueError("presentation display or KOGG window still present")
        return "Overlay removed, no KOGG presentation"

    if len(screens) != 1:
        raise ValueError(f"expected one secondary presentation display, found {len(screens)}")
    number, info = screens[0]
    if "FLAG_PRIVATE" in info or active_size(info) != expected:
        raise ValueError(f"expected a public {expected} display")
    if expected == "800x600":
        if panels:
            raise ValueError("KOGG presentation on unrelated display")
        return f"Display {number} at 800x600 has no KOGG presentation"

    if len(panels) != 1:
        raise ValueError(f"expected one KOGG presentation, found {len(panels)}")
    panel = panels[0]
    for field in (f"mDisplayId={number}", "mHasSurface=true", "mDrawState=HAS_DRAWN"):
        if not re.search(rf"\b{field}\b", panel):
            raise ValueError(f"missing {field} on KOGG presentation")
    return f"One drawn KOGG presentation on display {number} at {expected}"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("expected", choices=EXPECTED)
    parser.add_argument("displays", type=Path)
    parser.add_argument("windows", type=Path)
    args = parser.parse_args()
    try:
        print(check(args.expected, args.displays.read_text(encoding="utf-8"),
                    args.windows.read_text(encoding="utf-8")))
    except (OSError, ValueError) as error:
        print(f"Rear check {args.expected} failed: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
