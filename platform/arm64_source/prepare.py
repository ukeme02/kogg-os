#!/usr/bin/env python3
"""Stage a separate generic ARM64 GSI product in a dedicated Android 16 r4 tree."""
import argparse
from functools import lru_cache
import hashlib
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
from xml.etree import ElementTree as ET

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import stage
import verify_upstream
from image_art import boot_animation

PRODUCT = Path("device/kogg/arm64")
HOME = stage.HOME
TAG = "android-16.0.0_r4"
PINS = {
    key: digest for key, digest in verify_upstream.INPUTS.items()
    if key.startswith((".repo/", "frameworks/"))
}
PINS.update({
    "build/make/target/product/aosp_arm64.mk":
        "1ff2a8df492a8806a773b2ffc307a2d2ace3f18105070527db0b09717b6ad073",
    "build/make/target/product/gsi_release.mk":
        "a5e9d856d40b2f8d2d03d615f1e429cc3deec2c380934dfd8f0456c7093bf9cf",
    "build/make/target/board/generic_arm64/BoardConfig.mk":
        "048fc130a3e56913a3a7b2bb00da68dbac675860fd977022469a00e53762693e",
    "build/make/target/board/BoardConfigGsiCommon.mk":
        "8c15b36a409647a5fa7b26553588e6028226e4ed8f9b04c5c3a3dffed7a8cd2f",
    "build/release/release_config_map.textproto":
        "9698b58890e07de5dcd13b2f881b2b569d13b2ccbc62552d3553ef4105438773",
})


@lru_cache(maxsize=1)
def boot_art():
    with TemporaryDirectory() as directory:
        target = Path(directory) / "bootanimation.zip"
        boot_animation.build(target)
        return target.read_bytes()


def inputs(root):
    stage.check(stage.TAG == TAG and len(PINS) == 9, "Review shared platform source pins")
    for path, digest in PINS.items():
        actual = hashlib.sha256((root / path).read_bytes()).hexdigest()
        stage.check(actual == digest, f"Expected clean {TAG} source for {path}")

    sources = {
        PRODUCT / "Android.bp": HERE / "Android.bp",
        PRODUCT / "kogg-profile.c": stage.HERE / "arm64/kogg-profile.c",
        PRODUCT / "kogg_arm64.mk": HERE / "kogg_arm64.mk",
        PRODUCT / "fonts_customization.xml": stage.HERE / "product/fonts_customization.xml",
        HOME / "Android.bp": stage.HERE / "KoggHome/Android.bp",
        HOME / "SettingsManifest.xml": stage.HERE / "settings/SettingsManifest.xml",
    }
    for folder, config in ((stage.SYSTEMUI, "dimens.xml"), (stage.FRAMEWORK, "config.xml")):
        overlay = Path("overlay") / folder / "kogg.xml"
        src = stage.HERE / "product" / overlay
        missing = stage.get_resources(src).keys() - stage.get_resources(root / folder / config).keys()
        stage.check(not missing, f"Unsupported overlay resources: {missing}")
        sources[PRODUCT / overlay] = src
    for name in ("AndroidManifest.xml", "assets/nunito_sans.ttf", "assets/OFL.txt"):
        sources[HOME / name] = stage.APP / name
    for folder, suffixes in (("src", {".java"}), ("res", {".png", ".xml"})):
        for src in sorted((stage.APP / folder).rglob("*")):
            if src.is_file() and src.suffix in suffixes:
                sources[HOME / src.relative_to(stage.APP)] = src
    for src in sources.values():
        stage.check(not src.is_symlink() and src.resolve().is_relative_to(stage.HERE.parent),
                    f"Unexpected KOGG source {src}")
    files = {out: src.read_bytes() for out, src in sources.items()}
    files[PRODUCT / "bootanimation.zip"] = boot_art()
    files[PRODUCT / "AndroidProducts.mk"] = b"PRODUCT_MAKEFILES := $(LOCAL_DIR)/kogg_arm64.mk\n"
    files[PRODUCT / "overlay" / stage.SYSTEMUI / "kogg_tiles.xml"] = stage.tiles_xml(
        root / stage.SYSTEMUI / "config.xml")
    return files


def prepare(root, apply=False):
    root = root.resolve(strict=True)
    files = inputs(root)
    for directory in (HOME, PRODUCT):
        dest = root / directory
        for parent in (dest, *dest.parents):
            if parent == root:
                break
            stage.check(not parent.is_symlink() and (not parent.exists() or parent.is_dir()),
                        f"Unsafe destination {parent}")
        for path in dest.rglob("*"):
            stage.check(not path.is_symlink(), f"Symlink at {path}")
            if not path.is_dir():
                stage.check(path.relative_to(root) in files, f"Unexpected file {path}")
    pending = {}
    for rel, data in files.items():
        path = root / rel
        if path.exists():
            stage.check(path.is_file() and path.read_bytes() == data, f"Conflict at {path}")
        else:
            pending[path] = data
    if apply:
        for path, data in pending.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            with path.open("xb") as f:
                f.write(data)
    return len(files), len(pending)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("checkout", type=Path)
    parser.add_argument("--apply", action="store_true", help="Create new KOGG files")
    args = parser.parse_args()
    try:
        total, new = prepare(args.checkout, args.apply)
    except (ValueError, OSError, ET.ParseError) as exc:
        sys.exit(f"Stopped: {exc}")
    print(f"{TAG} kogg_arm64 checked, {total} files, {new} "
          f"{'created' if args.apply else 'pending'}. No image built.")
