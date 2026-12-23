"""Compare a merged device manifest with one level of a GSI framework matrix.

Use local, trusted VINTF XML files. Only aggregate counts leave the parser.
Exit 0 means compared without a detected loss. Exit 1 indicates one or more
previous matches were lost. Exit 2 indicates an input could not be compared.
No result certifies a phone image or replaces Android checkvintf.
"""

import argparse
import json
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET


LIMITS = ("This compares named HIDL and AIDL instances at a single FCM level. "
          "Unmatched instances can be vendor extensions or covered by other files. "
          "It does not run checkvintf, resolve version inheritance, validate kernels, "
          "signatures or drivers, or establish that the image can boot.")


def read(path, root_tag, kind):
    if not path.is_file():
        raise ValueError(f"Missing {kind} {root_tag} file")
    root = ET.parse(path).getroot()
    if root.tag != root_tag or root.get("type") != kind:
        raise ValueError(f"Expected a {kind} {root_tag}")
    return root


def text(node):
    value = (node.text or "").strip() if node is not None else ""
    if not value:
        raise ValueError("Missing HAL name, version or instance")
    return value


def versions(hal, fmt, matrix):
    values = [text(v) for v in hal.findall("version")]
    if not values and fmt == "aidl":
        return ["1"]
    if not values:
        raise ValueError("Missing HIDL version")
    result = []
    for value in values:
        base, sep, end = value.partition("-")
        pattern = r"[0-9]+\.[0-9]+" if fmt == "hidl" else r"[1-9][0-9]*"
        if not re.fullmatch(pattern, base) or (sep and (not matrix or not re.fullmatch(r"[0-9]+", end))):
            raise ValueError("Invalid HAL version or range")
        major, dot, minor = base.rpartition(".")
        lo, hi = int(minor), int(end or minor)
        if hi < lo or hi - lo > 1024:
            raise ValueError("Invalid or oversized HAL version range")
        result.extend(f"{major}{dot}{i}" for i in range(lo, hi + 1))
    return result


def declarations(root, matrix=False):
    rows = set()
    skipped = 0
    for hal in root.findall("hal"):
        fmt = hal.get("format", "hidl")
        if fmt not in {"hidl", "aidl"} or hal.get("exclusive-to") == "virtual-machine":
            skipped += 1
            continue
        name = text(hal.find("name"))
        entries = set()
        for fq in hal.findall("fqname"):
            qualified = text(fq)
            if fmt == "hidl":
                match = re.fullmatch(r"@([0-9]+\.[0-9]+)::([^/]+)/(.+)", qualified)
                if not match:
                    raise ValueError("Malformed HIDL fqname")
                version, iface, instance = match.groups()
                declared = [version]
            else:
                iface, _, instance = qualified.partition("/")
                if not iface or not instance:
                    raise ValueError("Malformed AIDL fqname")
                declared = versions(hal, fmt, matrix)
            for version in declared:
                entries.add((fmt, name, version, iface, "instance", instance))
        for interface in hal.findall("interface"):
            iface = text(interface.find("name"))
            for node in interface:
                if node.tag not in ("instance", "regex-instance"):
                    continue
                instance = text(node)
                if node.tag == "regex-instance":
                    if not matrix:
                        raise ValueError("Device instances must be literal")
                    re.compile(instance)
                for version in versions(hal, fmt, matrix):
                    entries.add((fmt, name, version, iface, node.tag, instance))
        if not entries:
            skipped += 1
        rows.update(entries)
    if not rows:
        raise ValueError("No named AIDL or HIDL instances to compare")
    return rows, skipped


def framework(path, level):
    if path.is_dir():
        path = path / f"compatibility_matrix.{level}.xml"
    if not path.is_file():
        raise ValueError(f"Missing framework matrix for device FCM level {level}")
    root = read(path, "compatibility-matrix", "framework")
    if root.get("level") != level:
        raise ValueError(f"Framework matrix must match device FCM level {level}")
    return declarations(root, matrix=True)


def covered(device, rules):
    return {d for d in device if any(
        d[:4] == r[:4] and (d[-1] == r[-1] if r[-2] == "instance"
                            else re.fullmatch(r[-1], d[-1]))
        for r in rules
    )}


def compare(device_path, matrix_path, baseline_path=None):
    manifest = read(device_path, "manifest", "device")
    level = manifest.get("target-level", "")
    if not re.fullmatch(r"[1-9][0-9]*", level):
        raise ValueError("Provide a merged device manifest with a numeric target-level")
    device, ignored = declarations(manifest)
    rules, omitted = framework(matrix_path, level)
    matches = covered(device, rules)
    unmatched = device - matches
    android = sum(d[1].startswith("android.") for d in unmatched)
    report = dict(fcm_level=int(level), device_instances=len(device),
                  skipped_device_blocks=ignored, matrix_declarations=len(rules),
                  skipped_matrix_blocks=omitted, matched_instances=len(matches),
                  unmatched_android_instances=android,
                  unmatched_other_instances=len(unmatched) - android)
    if baseline_path is not None:
        baseline, _ = framework(baseline_path, level)
        previous = covered(device, baseline)
        report.update(baseline_declarations=len(baseline), baseline_matches=len(previous),
                      lost_matches=len(previous - matches), gained_matches=len(matches - previous))
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", type=Path, required=True, help="Merged device manifest XML")
    parser.add_argument("--matrix", type=Path, required=True, help="GSI matrix XML or its VINTF directory")
    parser.add_argument("--baseline", type=Path, help="Stock matrix XML or its VINTF directory")
    parser.add_argument("--json", action="store_true", help="Print a JSON report")
    args = parser.parse_args(argv)
    try:
        result = compare(args.device, args.matrix, args.baseline)
    except (ET.ParseError, UnicodeError, OSError, ValueError, re.error) as exc:
        reason = str(exc) if type(exc) is ValueError else "Unreadable or invalid XML or instance expression"
        print(json.dumps({"error": reason}) if args.json else reason, file=sys.stderr)
        return 2
    lost = result.get("lost_matches", 0)
    if args.json:
        print(json.dumps({**result, "limits": LIMITS}, indent=2))
    else:
        for key, value in result.items():
            print(key.replace("_", " ").capitalize(), value)
        if lost:
            print("Review the loss of previously matched device declarations before further testing.")
        if not args.baseline:
            print("No stock baseline supplied. Regressions were not evaluated.")
        print(LIMITS)
    return 1 if lost else 0


if __name__ == "__main__":
    sys.exit(main())
