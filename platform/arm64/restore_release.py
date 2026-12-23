#!/usr/bin/env python3
"""Reconstruct an offline KOGG OS development image. No phone or firmware access."""
import argparse
from contextlib import closing
import hashlib
import json
from pathlib import Path
import shutil
import tempfile
from urllib.request import HTTPRedirectHandler, Request, build_opener

import delta
import verify_download

URL = ("https://downloads.sourceforge.net/project/andyyan-gsi/aosp-pure-userdebug/"
       "CP4A.261205.010-gsi_arm64-cp4a-userdebug.img.gz")
COMPRESSED = "98fd6fea3a357da0249673ba230c17e6afa27cb733780466062fc7608ab848b9"
RAW = "b030b1690e889ff3423c938ad909da029d5596b4334839c3cc86a889620a9019"
LENGTH = 1170355969
TARGET_SIZE = 2080374784


class SecureRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        delta.require(newurl.startswith("https://"), "Refusing a non-HTTPS mirror")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def cache_source(source, destination):
    sha = hashlib.sha256()
    total = 0
    with destination.open("xb") as out:
        while chunk := source.read(1024**2):
            total += len(chunk)
            delta.require(total <= LENGTH, "Upstream file too large")
            sha.update(chunk)
            out.write(chunk)
    delta.require(total == LENGTH and sha.hexdigest() == COMPRESSED, "Wrong upstream GSI archive")


def restore(bundle, output, base, download):
    delta.require(not output.exists() and not output.is_symlink(), "Provide a new output path")
    delta.require(output.name.endswith((".img.gz", ".img.xz")), "Use a .img.gz or .img.xz output")
    meta = delta.manifest(bundle)
    delta.require(meta["base_sha256"] == RAW and meta["target_size"] == TARGET_SIZE,
                  "Expected the December Android 17 build")
    extra = LENGTH if download else 0
    delta.require(shutil.disk_usage(output.parent).free >= meta["target_size"] + extra + 256*1024**2,
                  "Choose an existing output directory on a drive with more free space")
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        if download:
            base = Path(temp) / "base.img.gz"
            req = Request(URL, headers={"User-Agent": "KOGG-builder/0.3", "Accept-Encoding": "identity"})
            with closing(build_opener(SecureRedirect()).open(req, timeout=120)) as response:
                cache_source(response, base)
        else:
            with base.open("rb") as src:
                delta.require(hashlib.file_digest(src, "sha256").hexdigest() == COMPRESSED,
                              "Wrong upstream GSI archive")
        delta.apply(base, bundle, output)
    return verify_download.verify(output, meta["target_sha256"], meta["target_size"])


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("bundle", type=Path, help="Directory with manifest.json and system.delta.gz")
    p.add_argument("output", type=Path, help="New .img.gz or .img.xz file in an existing directory")
    source = p.add_mutually_exclusive_group(required=True)
    source.add_argument("--base", type=Path, help="Original CP4A.261205.010 ARM64 gzip archive")
    source.add_argument("--download-base", action="store_true", help="Download and verify the 1.17 GB upstream GSI")
    args = p.parse_args()
    try:
        print(json.dumps(restore(args.bundle, args.output, args.base, args.download_base), indent=2))
    except (ValueError, OSError, EOFError) as exc:
        p.exit(1, f"Image reconstruction stopped: {exc}\n")
    print("Offline development image only. Do not install on a phone.")


if __name__ == "__main__":
    main()
