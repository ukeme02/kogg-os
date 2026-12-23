#!/usr/bin/env python3
"""Rebuild a local-only KOGG x86_64 emulator SDK ZIP in one pass without extracting it."""

import argparse
import hashlib
from pathlib import Path
import shutil
import stat
from zipfile import ZIP_DEFLATED, ZipFile

import delta


SYSTEM = "x86_64/system.img"
PARAMS = "x86_64/" + delta.PARAMS


def check_archive(archive, meta):
    names = set()
    for entry in archive.infolist():
        name = entry.filename
        key = name.removesuffix("/").casefold()
        delta.require(name.startswith("x86_64/") and key not in names
                      and not any(c in name for c in ("\\", ":"))
                      and not any(p in ("", ".", "..") for p in key.split("/"))
                      and not stat.S_ISLNK(entry.external_attr >> 16), "Unexpected SDK ZIP entry")
        names.add(key)
    delta.require({SYSTEM, PARAMS} <= set(archive.namelist()), "Missing system.img or boot parameters")
    delta.require(archive.getinfo(SYSTEM).file_size == meta["system_size"], "Wrong system.img size")
    delta.require(0 < archive.getinfo(PARAMS).file_size <= delta.CHUNK, "Wrong boot parameters size")


def copy_members(sdk, target, patch, params, meta):
    for entry in sdk.infolist():
        name = entry.filename
        # Passing a filename makes ZipFile use the requested compression level.
        with target.open(name, "w", force_zip64=entry.file_size >= 2**31 - 1) as dest:
            if name == PARAMS:
                dest.write(params)
            else:
                with sdk.open(entry) as source:
                    if name == SYSTEM:
                        delta.apply_delta(source, dest, patch, meta)
                    else:
                        shutil.copyfileobj(source, dest, length=delta.CHUNK)
        info = target.getinfo(name)
        info.create_system = entry.create_system
        info.external_attr = entry.external_attr


def assemble(original, directory, output):
    delta.regular(original)
    meta = delta.read_manifest(directory)
    patch = directory / delta.PATCH
    params = delta.params(directory / delta.PARAMS)
    delta.require(hashlib.sha256(params).hexdigest() == meta["params_sha256"],
                  "VerifiedBootParams.textproto SHA-256 mismatch")
    delta.require(delta.regular(patch) and delta.digest(patch) == meta["patch_sha256"],
                  "Compressed patch SHA-256 mismatch")
    with ZipFile(original) as sdk, patch.open("rb") as stream:
        check_archive(sdk, meta)
        # Exclusive creation must precede the cleanup handler. If a file already
        # exists, even a broken symlink, leave it entirely untouched.
        handle = output.open("xb")
        try:
            with handle, ZipFile(handle, "w", compression=ZIP_DEFLATED, compresslevel=1) as result:
                copy_members(sdk, result, stream, params, meta)
        except BaseException:
            output.unlink(missing_ok=True)
            raise
    print(f"Verified KOGG system.img SHA-256 {meta['target_sha256']}")
    print(f"Reused {meta['vendor_copy']['length']} unchanged vendor bytes from the original SDK")
    print(f"Local x86_64 emulator ZIP saved to {output}. Do not flash to a phone or redistribute.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("original_sdk_zip", "delta_dir", "new_zip"):
        parser.add_argument(name, type=Path)
    args = parser.parse_args()
    assemble(args.original_sdk_zip, args.delta_dir, args.new_zip)
