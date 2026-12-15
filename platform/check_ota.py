#!/usr/bin/env python3
"""Structural checks for a freshly built local Cuttlefish OTA. Never installs it."""

from pathlib import Path
from zipfile import ZipFile, BadZipFile
import argparse
import base64
import hashlib
import sys

DEVICE = "vsoc_x86_64_only"
PRODUCT = "kogg_cf_x86_64_only_phone"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def properties(archive, name):
    info = archive.getinfo(name)
    require(0 < info.file_size < 1024 * 1024, "Unexpected metadata length")
    result = {}
    for line in archive.read(info).decode("utf-8").splitlines():
        if not line:
            continue
        key, sep, value = line.partition("=")
        require(key and sep and key not in result, "Unexpected metadata format")
        result[key] = value
    return result


def check(path):
    with ZipFile(path) as ota:
        require(len(set(ota.namelist())) == len(ota.namelist()), "Duplicate ZIP paths")
        meta = properties(ota, "META-INF/com/android/metadata")
        require(meta.get("pre-device") == DEVICE, "Unexpected target device")
        require(meta.get("ota-type") == "AB", "Expected an A/B package")
        name, _, version = meta.get("post-build", "").partition(":")
        require("|" not in version and version and name == f"KOGG/{PRODUCT}/{DEVICE}",
                "Expected a single KOGG virtual product fingerprint")
        require("ota-wipe" not in meta and "ota-downgrade" not in meta,
                "Unexpected wipe or downgrade flag")
        props = properties(ota, "payload_properties.txt")
        info = ota.getinfo("payload.bin")
        require(info.file_size > 4 and str(info.file_size) == props.get("FILE_SIZE"),
                "Payload size mismatch")
        with ota.open(info) as stream:
            magic = stream.read(4)
            require(magic == b"CrAU", "Missing update payload header")
            digest = hashlib.sha256(magic)
            for data in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(data)
        require(base64.b64encode(digest.digest()).decode("ascii") == props.get("FILE_HASH"),
                "Payload hash mismatch")
        return digest.hexdigest()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("package", type=Path)
    try:
        digest = check(parser.parse_args().package)
    except (OSError, KeyError, BadZipFile, ValueError) as exc:
        sys.exit(f"OTA check failed: {exc}")
    print(f"KOGG virtual target and payload digest match. SHA-256 {digest}")
    print("No signing key trust, boot, rollback or update behavior has been verified.")
