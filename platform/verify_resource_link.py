#!/usr/bin/env python3
"""Link KOGG overlays over a minimal set of pinned Android 16 resource definitions."""

import argparse
from decimal import Decimal
import json
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory
from xml.etree import ElementTree as ET

import stage
from verify_upstream import copy_inputs


REQUIRED = {
    stage.FRAMEWORK: {
        f"string/config_{role}FontFamily{weight}"
        for role in ("body", "headline") for weight in ("", "Medium")
    },
    stage.SYSTEMUI: {
        "dimen/notification_side_paddings", "dimen/notification_corner_radius",
        "dimen/notification_corner_radius_small", "dimen/qs_corner_radius",
        "dimen/qs_tile_margin_horizontal", "dimen/qs_footer_action_corner_radius",
        *("string/" + name for name in stage.TILES),
    },
}


def select_base(directory, target):
    # Keep the original attributes and values, including unresolved framework
    # references. AAPT2 must replace them before resolving the final table.
    base = ET.Element("resources")
    for source in sorted(directory.glob("*.xml")):
        for node in ET.parse(source).getroot():
            if f"{node.tag}/{node.get('name')}" in REQUIRED[target]:
                base.append(node)
    return base


def check_linked(dump, expected):
    rows = re.findall(r"(?m)^\s*resource 0x[\da-fA-F]+ (\w+/\w+)\s*\n\s*\(\) (.+)$", dump)
    entries = dict(rows)
    stage.check(len(entries) == len(rows), "Duplicate default resource in AAPT2 table")
    stage.check(entries.keys() == expected.keys(),
                f"Unexpected resource set: {sorted(entries.keys() ^ expected.keys())}")
    for name, text in entries.items():
        wanted = expected[name]
        if name.startswith("string/"):
            valid = json.loads(text) == wanted
        else:
            # AAPT2 renders 22dp as 22.000000dp.
            valid = (text.endswith("dp") and wanted.endswith("dp")
                     and Decimal(text[:-2]) == Decimal(wanted[:-2]))
        stage.check(valid, f"Linked {name} is {text}, expected {wanted}")


def verify_target(root, target, aapt2):
    overlay = root / stage.PRODUCT / "overlay" / target
    expected = {f"{kind}/{name}": value
                for xml in overlay.glob("*.xml")
                for (kind, name), value in stage.get_resources(xml).items()}
    stage.check(expected.keys() == REQUIRED[target],
                f"Review changed overlay keys: {sorted(expected.keys() ^ REQUIRED[target])}")
    base = select_base(root / target, target)
    for node in base:
        name = node.get("name")
        if name in stage.TILES:
            original = [s.strip() for s in node.text.split(",")]
            expected["string/" + name] = ",".join(original[:2] + stage.CUSTOM + original[2:])

    with TemporaryDirectory(dir=root) as temp:
        work = Path(temp)
        values = work / "res/values"
        values.mkdir(parents=True)
        ET.ElementTree(base).write(values / "upstream.xml", encoding="utf-8")
        (work / "AndroidManifest.xml").write_text(
            '<manifest package="dev.kogg.resourcecheck"/>', encoding="utf-8")

        def run(*args):
            return subprocess.run([aapt2, *args], cwd=work, check=True, timeout=60,
                                  stdout=subprocess.PIPE, encoding="utf-8").stdout

        run("compile", "--dir", "res", "-o", "base.zip")
        run("compile", "--dir", overlay.parent, "-o", "overlay.zip")
        # Strict overlay semantics. Every replacement needs a matching upstream type and name.
        run("link", "--manifest", "AndroidManifest.xml", "-o", "linked.apk",
            "base.zip", "-R", "overlay.zip")
        check_linked(run("dump", "resources", "linked.apk"), expected)
    return len(expected)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--aapt2", required=True, type=Path, help="SDK build-tools AAPT2 executable")
    parser.add_argument("--source-root", type=Path, help="Read pinned inputs locally instead of downloading")
    args = parser.parse_args()
    aapt2 = args.aapt2.resolve(strict=True)
    with TemporaryDirectory() as temp:
        root = Path(temp)
        copy_inputs(root, args.source_root)
        stage.stage(root, apply=True)
        for label, target in (("framework", stage.FRAMEWORK), ("SystemUI", stage.SYSTEMUI)):
            count = verify_target(root, target, aapt2)
            print(f"PASS  {label} linked {count} overrides against {stage.TAG}.")
        print("Resource table checks only. Full OS build and runtime checks remain separate.")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, ET.ParseError, ArithmeticError, subprocess.SubprocessError) as exc:
        sys.exit(f"Resource verification failed: {exc}")
