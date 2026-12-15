#!/usr/bin/env python3
"""Prepare a KOGG virtual phone in a separate, pinned AOSP checkout."""

import argparse
from pathlib import Path
import re
import sys
from xml.etree import ElementTree as ET

HERE = Path(__file__).resolve().parent
APP = HERE.parent / "app"
TAG = "android-16.0.0_r4"
BASE = Path("device/google/cuttlefish/vsoc_x86_64_only/phone/aosp_cf.mk")
PRODUCT = Path("device/kogg/cuttlefish")
HOME = Path("packages/apps/KoggHome")
SYSTEMUI = Path("frameworks/base/packages/SystemUI/res/values")
FRAMEWORK = Path("frameworks/base/core/res/res/values")
TILES = ("quick_settings_tiles_default", "quick_settings_tiles_new_default")
PACKAGE = "dev.rearclock.play20c"
CUSTOM = [f"custom({PACKAGE}/.{name})" for name in ("PanelTile", "RearTile")]


def check(condition, reason):
    if not condition:
        raise ValueError(reason)


def get_resources(xml):
    return {(node.tag, node.get("name")): node.text for node in ET.parse(xml).getroot()}


def tiles_xml(config):
    """Insert two TileServices after connectivity, preserving all other AOSP specs."""
    resources = get_resources(config)
    root = ET.Element("resources")
    for key in TILES:
        text = resources.get(("string", key))
        check(text, f"Missing {key} in {config}")
        items = [s.strip() for s in text.split(",")]
        check(items[:2] == ["internet", "bt"] and all(items), f"Review upstream {key}")
        check(not set(CUSTOM).intersection(items), f"Custom tile already present in {key}")
        items[2:2] = CUSTOM
        row = ET.SubElement(root, "string", name=key, translatable="false")
        row.text = ",".join(items)
    ET.indent(root)
    return ET.tostring(root, encoding="utf-8", xml_declaration=True) + b"\n"


def validate_checkout(aosp):
    revision = ET.parse(aosp / ".repo/manifests/default.xml").find("default")
    check(revision is not None and revision.get("revision") == "refs/tags/" + TAG,
          f"Use a dedicated AOSP checkout of {TAG}")
    base = (aosp / BASE).read_text(encoding="utf-8")
    for field, value in [("PRODUCT_DEVICE", "vsoc_x86_64_only"),
                         ("PRODUCT_NAME", "aosp_cf_x86_64_only_phone")]:
        check(re.search(rf"(?m)^{field}[ \t]*:=[ \t]*{value}[ \t]*$", base),
              f"Unexpected Cuttlefish {field}")
    for directory, config in ((SYSTEMUI, "dimens.xml"), (FRAMEWORK, "config.xml")):
        upstream = get_resources(aosp / directory / config)
        overlay = get_resources(HERE / "product/overlay" / directory / "kogg.xml")
        missing = sorted(set(overlay).difference(upstream))
        check(not missing, f"Missing upstream resources in {directory}: {missing}")


def plan(aosp):
    validate_checkout(aosp)
    result = {}
    # Copy only app inputs, never Gradle state, build outputs or signing material.
    for name in ["AndroidManifest.xml", "assets/nunito_sans.ttf", "assets/OFL.txt"]:
        result[HOME / name] = APP / name
    for folder, allowed in (("src", {".java"}), ("res", {".png", ".xml"})):
        for src in sorted((APP / folder).rglob("*")):
            if src.suffix in allowed and src.is_file():
                result[HOME / src.relative_to(APP)] = src
    result[HOME / "Android.bp"] = HERE / "KoggHome/Android.bp"
    result[HOME / "SettingsManifest.xml"] = HERE / "settings/SettingsManifest.xml"
    for src in sorted((HERE / "product").rglob("*")):
        if src.is_file() and src.suffix in (".xml", ".mk"):
            result[PRODUCT / src.relative_to(HERE / "product")] = src
    for src in result.values():
        check(not src.is_symlink() and src.resolve().is_relative_to(HERE.parent),
              f"Unexpected input outside KOGG sources: {src.name}")
    files = {path: src.read_bytes() for path, src in result.items()}
    files[PRODUCT / "overlay" / SYSTEMUI / "kogg_tiles.xml"] = tiles_xml(
        aosp / SYSTEMUI / "config.xml")
    return files


def stage(aosp, apply=False):
    aosp = Path(aosp).resolve(strict=True)
    files = plan(aosp)
    pending = {}
    for directory in (PRODUCT, HOME):
        dest = aosp / directory
        for part in (dest, *dest.parents):
            if part == aosp:
                break
            check(not part.is_symlink(), f"Refusing symlink in {dest}")
        if dest.exists():
            check(dest.is_dir(), f"Not a directory: {dest}")
            for entry in dest.rglob("*"):
                check(not entry.is_symlink(), f"Refusing symlink: {entry}")
                if entry.is_file():
                    check(entry.relative_to(aosp) in files, f"Unexpected file: {entry}")
    for relative, data in files.items():
        target = aosp / relative
        if target.exists():
            check(target.is_file() and target.read_bytes() == data,
                  f"Refusing to overwrite {target}. Review changes in a fresh checkout.")
        else:
            pending[target] = data
    if apply:
        for target, data in pending.items():
            target.parent.mkdir(exist_ok=True, parents=True)
            with target.open("xb") as out:
                out.write(data)
    return len(files), len(pending)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("aosp", type=Path, help="Path to a synchronized Android 16 r4 source tree")
    parser.add_argument("--apply", action="store_true", help="Write new KOGG files only")
    args = parser.parse_args()
    try:
        total, pending = stage(args.aosp, args.apply)
    except (ValueError, OSError, ET.ParseError) as error:
        sys.exit(f"Stopped: {error}")
    action = "added" if args.apply else "would add"
    print(f"{TAG} virtual target checked. {total} KOGG files, {action} {pending}.")


if __name__ == "__main__":
    main()
