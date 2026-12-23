"""Offline, block-aligned image deltas. Supply a trusted manifest and patch.

Hashes check byte integrity only. The output has no implied signature, device
compatibility or authorization to boot. No image is mounted or executed.
"""

import argparse
from contextlib import contextmanager, nullcontext
import gzip
import hashlib
import json
import lzma
import os
from pathlib import Path
import re
import struct
import sys
import tempfile
import zlib


BLOCK = 4096
CHUNK = 1024 * 1024
LIMIT = 16 * 1024**3
MAGIC = b"KOGG-DELTA-1\n"
PATCH = "system.delta.gz"
INDEX = struct.Struct("<I")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def image_size(size):
    require(type(size) is int and BLOCK <= size <= LIMIT and size % BLOCK == 0,
            "Expected a positive, 4096-aligned image of at most 16 GiB")
    return size


def exact(stream, size):
    data = stream.read(size)
    require(len(data) == size, "Truncated input")
    return data


def chunks(base, base_size, target_size, digest):
    """Hash all original bytes, then project the base onto the target size."""
    for start in range(0, max(base_size, target_size), CHUNK):
        raw = exact(base, min(CHUNK, max(0, base_size - start)))
        digest.update(raw)
        if start < target_size:
            size = min(CHUNK, target_size - start)
            yield start // BLOCK, raw[:size].ljust(size, b"\0")
    require(not base.read(1), "Base image exceeds declared size")


def pack(base, target, directory):
    base_size, target_size = (image_size(p.stat().st_size) for p in (base, target))
    directory.mkdir(parents=True, exist_ok=True)
    require(not any(directory.iterdir()), "Delta directory must be new or empty")
    before, after = hashlib.sha256(), hashlib.sha256()
    patch = directory / PATCH
    changed = 0
    with base.open("rb") as old, target.open("rb") as new, patch.open("xb") as out:
        with gzip.GzipFile(filename="", mode="wb", fileobj=out, mtime=0, compresslevel=4) as gz:
            gz.write(MAGIC)
            for first, data in chunks(old, base_size, target_size, before):
                updated = exact(new, len(data))
                after.update(updated)
                if data == updated:
                    continue
                for i in range(0, len(data), BLOCK):
                    page = updated[i:i + BLOCK]
                    if page != data[i:i + BLOCK]:
                        gz.write(INDEX.pack(first + i // BLOCK) + page)
                        changed += 1
            require(not new.read(1), "Target changed during packing")
    with patch.open("rb") as stream:
        checksum = hashlib.file_digest(stream, "sha256").hexdigest()
    meta = dict(version=1, block_size=BLOCK, changed_blocks=changed,
                base_size=base_size, target_size=target_size, patch_sha256=checksum,
                base_sha256=before.hexdigest(), target_sha256=after.hexdigest())
    with (directory / "manifest.json").open("x", encoding="utf-8") as manifest:
        print(json.dumps(meta, indent=2, sort_keys=True), file=manifest)
    return meta


def manifest(directory):
    with (directory / "manifest.json").open("rb") as stream:
        raw = stream.read(4097)
    require(len(raw) <= 4096, "Manifest is too large")
    meta = json.loads(raw)
    require(isinstance(meta, dict) and meta.get("version") == 1 and meta.get("block_size") == BLOCK,
            "Unknown delta format")
    image_size(meta.get("base_size"))
    size = image_size(meta.get("target_size"))
    count = meta.get("changed_blocks")
    require(type(count) is int and 0 <= count <= size // BLOCK, "Invalid block count")
    for key in ("base_sha256", "target_sha256", "patch_sha256"):
        require(isinstance(meta.get(key), str) and re.fullmatch("[0-9a-f]{64}", meta[key]),
                f"Invalid {key}")
    return meta


def records(gz, meta):
    require(exact(gz, len(MAGIC)) == MAGIC, "Unknown patch header")
    previous = -1
    for _ in range(meta["changed_blocks"]):
        index, = INDEX.unpack(exact(gz, INDEX.size))
        require(previous < index < meta["target_size"] // BLOCK, "Invalid block order or index")
        yield index, exact(gz, BLOCK)
        previous = index
    require(not gz.read(1), "Excess patch data")


def rebuild(old, new, gz, meta):
    before, after = hashlib.sha256(), hashlib.sha256()
    changes = records(gz, meta)
    change = next(changes, None)
    for first, data in chunks(old, meta["base_size"], meta["target_size"], before):
        end = first + len(data) // BLOCK
        if change and change[0] < end:
            data = bytearray(data)
            while change and change[0] < end:
                pos = (change[0] - first) * BLOCK
                require(data[pos:pos + BLOCK] != change[1], "Redundant block or wrong base")
                data[pos:pos + BLOCK] = change[1]
                change = next(changes, None)
        after.update(data)
        new.write(data)
    require(change is None, "Unconsumed patch block")
    require(before.hexdigest() == meta["base_sha256"], "Base SHA-256 mismatch")
    require(after.hexdigest() == meta["target_sha256"], "Target SHA-256 mismatch")


class PrefixedStream:
    """Replay the signature bytes without seeking on a pipe."""

    def __init__(self, prefix, stream):
        self.prefix = prefix
        self.stream = stream

    def read(self, size=-1):
        if not self.prefix:
            return self.stream.read(size)
        count = len(self.prefix) if size < 0 else min(size, len(self.prefix))
        head, self.prefix = self.prefix[:count], self.prefix[count:]
        return head + self.stream.read(-1 if size < 0 else size - count)


@contextmanager
def open_base(source):
    source_context = nullcontext(source) if hasattr(source, "read") else open(source, "rb")
    with source_context as stream:
        header = b""
        while len(header) < 6:
            part = stream.read(6 - len(header))
            require(part, "Truncated compressed base header")
            header += part
        data = PrefixedStream(header, stream)
        if header.startswith(b"\x1f\x8b"):
            reader = gzip.GzipFile(fileobj=data, mode="rb")
        elif header == b"\xfd7zXZ\x00":
            reader = lzma.open(data, "rb", format=lzma.FORMAT_XZ)
        else:
            raise ValueError("Expected a gzip or XZ base image")
        with reader:
            yield reader


def open_target(stream, output):
    if output.suffix.lower() == ".gz":
        return gzip.GzipFile(filename="", fileobj=stream, mode="wb", mtime=0, compresslevel=1)
    return lzma.open(stream, "wb", format=lzma.FORMAT_XZ, preset=1)


def apply(source, directory, output):
    require(not os.path.lexists(output), "Output already exists")
    meta = manifest(directory)
    with (directory / PATCH).open("rb") as patch:
        require(hashlib.file_digest(patch, "sha256").hexdigest() == meta["patch_sha256"],
                "Patch SHA-256 mismatch")
        patch.seek(0)
        # Keep only the compressed result on disk. Publish without replacing
        # another file, even if the requested path appears during the stream.
        temp = tempfile.NamedTemporaryFile(dir=output.parent, delete=False)
        try:
            with (temp, gzip.GzipFile(fileobj=patch, mode="rb") as gz,
                  open_base(source) as old, open_target(temp, output) as new):
                rebuild(old, new, gz, meta)
            os.link(temp.name, output)
        finally:
            Path(temp.name).unlink(missing_ok=True)
    return meta


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="cmd", required=True)
    create = commands.add_parser("pack", help="Compare two raw images")
    create.add_argument("base", type=Path)
    create.add_argument("target", type=Path)
    create.add_argument("directory", type=Path)
    restore = commands.add_parser("apply", help="Reconstruct a compressed image from a gzip or XZ base")
    restore.add_argument("base", help="Local gzip or XZ path or - for stdin, detected by signature")
    restore.add_argument("directory", type=Path)
    restore.add_argument("output", type=Path, help="New output path, gzip for .gz and XZ otherwise")
    args = parser.parse_args()
    try:
        if args.cmd == "pack":
            result = pack(args.base, args.target, args.directory)
        else:
            source = sys.stdin.buffer if args.base == "-" else Path(args.base)
            result = apply(source, args.directory, args.output)
    except (OSError, EOFError, lzma.LZMAError, zlib.error, ValueError) as error:
        parser.exit(1, f"Delta error: {error}\n")
    print(json.dumps(result, sort_keys=True))


if __name__ == "__main__":
    main()
