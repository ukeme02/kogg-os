#!/usr/bin/env python3
"""Exercise ARM64 staging on nine small AOSP inputs, without a full sync."""
import base64
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.request import urlopen
from zipfile import ZipFile
import prepare as arm


def fetch(path):
    if not path.startswith("build/"):
        return arm.verify_upstream.get_source(path)
    if path.startswith("build/release/"):
        repo, prefix = "platform/build/release", "build/release/"
    else:
        repo, prefix = "platform/build", "build/make/"
    url = f"https://android.googlesource.com/{repo}/+/refs/tags/{arm.TAG}/"
    with urlopen(url + path.removeprefix(prefix) + "?format=TEXT", timeout=40) as response:
        return base64.b64decode(response.read(100000), validate=True)


def verify(root):
    with ThreadPoolExecutor(max_workers=5) as pool:
        for name, data in zip(arm.PINS, pool.map(fetch, arm.PINS)):
            path = root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
    total, added = arm.prepare(root)
    check = arm.stage.check
    check(total == added and not (root / arm.HOME).exists(), "Dry run wrote files")
    source = root / "build/make/target/product/aosp_arm64.mk"
    original = source.read_bytes()
    source.write_bytes(original + b"# edited\n")
    try:
        arm.prepare(root, True)
    except ValueError as error:
        check("Expected clean" in str(error), str(error))
    else:
        raise RuntimeError("Accepted a changed AOSP product")
    source.write_bytes(original)
    check(arm.prepare(root, True) == (total, total), "Incomplete staging")
    with ZipFile(root / arm.PRODUCT / "bootanimation.zip") as animation:
        check(len(animation.namelist()) == 100 and animation.testzip() is None, "Invalid boot artwork")
    check((root / arm.PRODUCT / "kogg-profile.c").read_bytes() ==
          (arm.HERE.parent / "arm64/kogg-profile.c").read_bytes(), "Changed hardware check")
    check(arm.prepare(root, True) == (total, 0), "Repeat changed files")
    check(source.read_bytes() == original, "Modified the original product")
    target = root / arm.PRODUCT / "kogg_arm64.mk"
    target.write_bytes(b"# existing local change")
    try:
        arm.prepare(root, True)
    except ValueError as error:
        check("Conflict at" in str(error), str(error))
    else:
        raise RuntimeError("Accepted a changed KOGG file")
    check(target.read_bytes() == b"# existing local change", "Clobbered a local change")
    print(f"Checked {len(arm.PINS)} AOSP inputs and staged {total} files in a temporary tree.")
    print("Dry run, repeated application, modified source and local conflict checks passed.")


if __name__ == "__main__":
    with TemporaryDirectory() as tmp:
        verify(Path(tmp))
