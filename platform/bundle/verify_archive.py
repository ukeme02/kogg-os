#!/usr/bin/env python3
"""Check a reassembled development ZIP against its reference SDK and CI record."""
import argparse
import hashlib
import json
from pathlib import Path
import sys
from zipfile import ZipFile

import assemble
import delta


def verify(original, directory, result):
    manifest = delta.read_manifest(directory)
    with ZipFile(original) as sdk, ZipFile(result) as new:
        for archive in (sdk, new):
            assemble.check_archive(archive, manifest)
        delta.require(sdk.namelist() == new.namelist(), "Unexpected emulator archive content")
        with sdk.open(assemble.SYSTEM) as f:
            delta.require(hashlib.file_digest(f, "sha256").hexdigest() == delta.BASE,
                          "Unexpected original SDK base disk SHA-256")
        for name in new.namelist():
            with new.open(name) as f:
                digest = hashlib.file_digest(f, "sha256").hexdigest()
            if name == assemble.PARAMS:
                reference = manifest["params_sha256"]
            elif name == assemble.SYSTEM:
                reference = manifest["target_sha256"]
            else:
                with sdk.open(name) as f:
                    reference = hashlib.file_digest(f, "sha256").hexdigest()
            delta.require(digest == reference, "Failed readback " + name)
        if "vendor_copy" in manifest:
            sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "image"))
            try:
                from split import read_layout
            finally:
                sys.path.pop(0)
            with new.open(assemble.SYSTEM) as f:
                partitions = {name: [start, length] for name, start, length in read_layout(f)}
            move = manifest["vendor_copy"]
            delta.require(partitions["vendor"] == [move["target"], move["length"]],
                          "Vendor extent differs from build record")
        return {
            "checked_entries": len(new.namelist()),
            "archive_sha256": delta.digest(result),
            "system_sha256": manifest["target_sha256"],
            "params_sha256": manifest["params_sha256"],
            "logical_partitions": partitions,
        }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ("original", "bundle", "result"):
        parser.add_argument(key, type=Path)
    args = parser.parse_args()
    print(json.dumps(verify(args.original, args.bundle, args.result), indent=2))
