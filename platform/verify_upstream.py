#!/usr/bin/env python3
"""Validate against selected r4 inputs without checking out or executing Android."""

import base64
from concurrent.futures import ThreadPoolExecutor
import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.request import urlopen

import stage

# Tag-specific, reviewed source inputs. Files stay in the temporary directory.
INPUTS = {
    ".repo/manifests/default.xml":
        "19db4af44aa74ea4ed07bf602f5805476bab1c821d59ba818031022280ae055f",
    stage.BASE.as_posix():
        "d3cb6e7285bebc1048b94d717769efabe4d6dd9117b5eb810eed7f68c96ba2cd",
    (stage.SYSTEMUI / "config.xml").as_posix():
        "754eb97f0910330fdbe655418bee97dc1d80efc1dc045a9a996bf3999e7a5098",
    (stage.SYSTEMUI / "dimens.xml").as_posix():
        "cf3403d84e5bb30680a60018f10914bb9c047c62de1417435de0de88d58c427d",
    (stage.FRAMEWORK / "config.xml").as_posix():
        "1b6179eab2d84b4b2d9fa5bfca2772d24a424b34deaa0294107a3319ee166e82",
}


def get_source(path):
    if path.startswith(".repo/"):
        repo, key = "platform/manifest", "default.xml"
    elif path.startswith("device/"):
        repo = "device/google/cuttlefish"
        key = path.removeprefix(repo + "/")
    else:
        repo = "platform/frameworks/base"
        key = path.removeprefix("frameworks/base/")
    url = f"https://android.googlesource.com/{repo}/+/refs/tags/{stage.TAG}/{key}?format=TEXT"
    with urlopen(url, timeout=45) as request:
        return base64.b64decode(request.read(2_000_000), validate=True)


def copy_inputs(root, source_root=None):
    """Prepare the same five pinned files from Gitiles or a read-only local tree."""
    def load(path):
        return (source_root / path).read_bytes() if source_root else get_source(path)

    with ThreadPoolExecutor(max_workers=4) as pool:
        for path, data in zip(INPUTS, pool.map(load, INPUTS)):
            if hashlib.sha256(data).hexdigest() != INPUTS[path]:
                raise ValueError(f"Unexpected upstream input: {path}")
            target = root / path
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)


def main():
    with TemporaryDirectory() as tmp:
        root = Path(tmp)
        copy_inputs(root)
        total, created = stage.stage(root, apply=True)
        if created != total or stage.stage(root, apply=True) != (total, 0):
            raise RuntimeError("Repeated staging changed the tree")
        print(f"Verified {len(INPUTS)} upstream files and staged {total} KOGG files twice.")
        print("Partial source validation only. No image built or device accessed.")


if __name__ == "__main__":
    main()
