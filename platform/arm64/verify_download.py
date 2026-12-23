#!/usr/bin/env python3
"""Check one local KOGG ARM64 disk against its published uncompressed size and SHA-256.

Reads raw, gzip, or XZ data without extracting it. This is an integrity and format
check only. It cannot establish signer trust, CPU type or hardware compatibility.
"""

import argparse
import gzip
import hashlib
import json
import lzma
from pathlib import Path
import re
import struct
import sys
import zlib


BLOCK = 4096
CHUNK = 1024 * 1024
FOOTER = struct.Struct(">4sIIQQQ28s")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def check_filesystem(first):
    # ext4's primary superblock starts at byte 1024. s_log_block_size
    # encodes a power-of-two multiplier of 1024 bytes.
    magic = struct.unpack_from("<H", first, 1024 + 0x38)[0]
    log_size = struct.unpack_from("<I", first, 1024 + 0x18)[0]
    require(magic == 0xEF53, "Missing ext4 superblock magic")
    require(log_size == 2, "Expected 4096-byte ext4 blocks")


def check_footer(data, size, headers):
    magic, major, minor, original, offset, length, reserved = FOOTER.unpack(data)
    require(magic == b"AVBf" and (major, minor) == (1, 0) and not any(reserved),
            "Invalid AVB 1.0 footer")
    require(BLOCK <= original <= offset and offset % BLOCK == 0
            and length >= 256 and offset + length <= size - FOOTER.size,
            "Invalid AVB image or metadata bounds")
    require(headers[offset // BLOCK], "Missing AVB0 header at the declared vbmeta offset")
    return {"version": "1.0", "original_image_size": original,
            "vbmeta_offset": offset, "vbmeta_size": length}


def inspect_stream(stream, sha256, size):
    digest = hashlib.sha256()
    # A one-byte marker for each 4 KiB block allows a single forward-only
    # pass even if the footer points far back into a compressed partition.
    headers = bytearray()
    count = 0
    while count < size:
        wanted = min(CHUNK, size - count)
        chunk = stream.read(wanted)
        require(len(chunk) == wanted, "Image shorter than expected raw size")
        if not count:
            check_filesystem(chunk)
        digest.update(chunk)
        headers.extend(bytes(wanted // BLOCK))
        pos = chunk.find(b"AVB0")
        while pos != -1:
            if pos % BLOCK == 0:
                headers[(count + pos) // BLOCK] = 1
            pos = chunk.find(b"AVB0", pos + 4)
        count += len(chunk)
    # Consume EOF to check stream trailers and detect any additional output.
    require(not stream.read(1), "Image longer than expected raw size")
    footer = check_footer(chunk[-FOOTER.size:], count, headers)
    actual = digest.hexdigest()
    require(actual == sha256.lower(), f"Uncompressed SHA-256 mismatch, got {actual}")
    return {"ok": True, "size": count, "sha256": actual, "filesystem": "ext4",
            "block_size": BLOCK, "avb_footer": footer, "signature_checked": False}


def verify(path, sha256, size):
    require(re.fullmatch(r"[0-9A-Fa-f]{64}", sha256), "Expected a 64-character SHA-256")
    require(size > 0 and size % BLOCK == 0, "Expected a positive 4096-byte aligned raw size")
    require(path.is_file() and not path.is_symlink(), "Supply a regular disk image file")
    with path.open("rb") as raw:
        magic = raw.peek(6)[:6]
        if magic == b"\xfd7zXZ\x00":
            compression = "xz"
            with lzma.LZMAFile(raw, mode="rb", format=lzma.FORMAT_XZ) as stream:
                result = inspect_stream(stream, sha256, size)
        elif magic.startswith(b"\x1f\x8b"):
            compression = "gzip"
            with gzip.GzipFile(fileobj=raw, mode="rb") as stream:
                result = inspect_stream(stream, sha256, size)
        else:
            compression = "none"
            result = inspect_stream(raw, sha256, size)
    result["compression"] = compression
    return result


class Parser(argparse.ArgumentParser):
    def error(self, message):
        raise ValueError(message)


def main(argv=None):
    parser = Parser(description=__doc__)
    parser.add_argument("image", type=Path, help="Local raw, gzip, or XZ system image")
    parser.add_argument("--sha256", required=True, help="Expected SHA-256 of the raw image")
    parser.add_argument("--size", required=True, type=int, help="Expected raw image length in bytes")
    try:
        args = parser.parse_args(argv)
        result = verify(args.image, args.sha256, args.size)
    except (ValueError, OSError, EOFError, zlib.error, lzma.LZMAError) as exc:
        print(json.dumps({"ok": False, "error": str(exc)}, sort_keys=True))
        return 1
    print(json.dumps(result, indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
