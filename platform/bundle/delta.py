"""Offline, byte-exact KOGG emulator disk delta format. Python 3.11+."""

import gzip
import hashlib
import json
import re
import struct


BASE = "e4a0d85f11c5996ff3eded87800ac55a441829fb193502841ea128af82027d86"
FORMAT = "kogg-avd-delta-2"
SDK = "system-images;android-36;default;x86_64"
BLOCK = 4096
CHUNK = 1024 * 1024
INDEX = struct.Struct("<I")
PATCH = "system.delta.gz"
PARAMS = "VerifiedBootParams.textproto"
MANIFEST = "manifest.json"
MASK = bytes([0]) + bytes([255]) * 255
VENDOR_OFFSET = 2 * 1024 * 1024 + 3065856 * 512
VENDOR_SIZE = 101257216


def require(condition, message):
    if not condition:
        raise ValueError(message)


def regular(path):
    require(path.is_file() and not path.is_symlink(), f"Expected regular file: {path}")
    return path.stat().st_size


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def params(path):
    require(0 < regular(path) <= CHUNK, "Unexpected boot parameters size")
    data = path.read_bytes()
    text = data.decode("utf-8")
    require(text.strip() and "\0" not in text and "PRIVATE KEY" not in text,
            "Expected public emulator boot parameters")
    return data


def check_move(move, size):
    require(isinstance(move, dict) and move.get("source") == VENDOR_OFFSET
            and move.get("length") == VENDOR_SIZE
            and type(move.get("target")) is int and move["target"] % BLOCK == 0
            and VENDOR_OFFSET <= move["target"] <= size - VENDOR_SIZE,
            "Invalid emulator vendor relocation")


def relocated(old, size, move, base_hash):
    """Read the original disk once. Relocate vendor before differencing.

    Preserve input bytes before clearing the source extent, since it overlaps
    the destination and the ZIP reader only moves forward. Neither the source
    nor the destination is assumed to end at a chunk boundary.
    """
    check_move(move, size)
    dest = move["target"]
    vendor = bytearray(VENDOR_SIZE)
    for pos in range(0, size, CHUNK):
        end = min(pos + CHUNK, size)
        data = bytearray(old.read(end - pos))
        require(len(data) == end - pos, "Short system.img read")
        base_hash.update(data)
        a, b = max(pos, VENDOR_OFFSET), min(end, VENDOR_OFFSET + VENDOR_SIZE)
        if a < b:
            vendor[a - VENDOR_OFFSET:b - VENDOR_OFFSET] = data[a - pos:b - pos]
            data[a - pos:b - pos] = bytes(b - a)
        a, b = max(pos, dest), min(end, dest + VENDOR_SIZE)
        if a < b:
            data[a - pos:b - pos] = vendor[a - dest:b - dest]
        yield pos, data
    require(not old.read(1), "Unexpected bytes after system.img")


def check_writable(offset, move):
    require(not move["target"] <= offset < move["target"] + VENDOR_SIZE,
            "The vendor partition must be copied unchanged from the SDK")


def read_manifest(folder):
    src = folder / MANIFEST
    require(regular(src) <= 8192, "Invalid manifest size")
    meta = json.loads(src.read_text(encoding="utf-8"))
    require(isinstance(meta, dict) and meta.get("format") == FORMAT
            and meta.get("sdk") == SDK and meta.get("revision") == 2
            and meta.get("block_size") == BLOCK and meta.get("base_sha256") == BASE,
            "Requires the pinned API 36 r02 AOSP x86_64 delta")
    for key in ("target_sha256", "params_sha256", "patch_sha256"):
        require(isinstance(meta.get(key), str) and re.fullmatch("[a-f0-9]{64}", meta[key]),
                f"Invalid {key}")
    length, changed = meta.get("system_size"), meta.get("changed_blocks")
    require(type(length) is int and length > 0 and length % BLOCK == 0
            and type(changed) is int and 0 <= changed < length // BLOCK,
            "Invalid image length or changed block count")
    check_move(meta.get("vendor_copy"), length)
    return meta


def replacements(before, after):
    """Encode a 4 KiB page as a byte mask followed by *only* changed target bytes.

    Unmodified positions carry zeros in both arrays. No original page or old
    bytes for erased sectors are needed. Integer operations avoid Python loops
    over individual bytes, and gzip compresses the long runs in each mask.
    """
    new = int.from_bytes(after, "little")
    mask = (new ^ int.from_bytes(before, "little")).to_bytes(BLOCK, "little").translate(MASK)
    values = (new & int.from_bytes(mask, "little")).to_bytes(BLOCK, "little")
    return mask + values


def write_delta(old, new, patch, size, move):
    base_hash, target_hash = hashlib.sha256(), hashlib.sha256()
    changed = 0
    with gzip.GzipFile(filename="", mode="wb", fileobj=patch, mtime=0) as records:
        for pos, src in relocated(old, size, move, base_hash):
            count = len(src)
            dst = new.read(count)
            require(len(dst) == count, "Short target read")
            target_hash.update(dst)
            if src == dst:
                continue
            for start in range(0, count, BLOCK):
                a, b = src[start:start + BLOCK], dst[start:start + BLOCK]
                if a != b:
                    check_writable(pos + start, move)
                    records.write(INDEX.pack((pos + start) // BLOCK))
                    records.write(replacements(a, b))
                    changed += 1
        require(not new.read(1), "Image changed during packing")
    require(base_hash.hexdigest() == BASE, "Incorrect AOSP API 36 r02 base disk SHA-256")
    require(changed < size // BLOCK, "Refusing to package a whole-disk replacement")
    return changed, target_hash.hexdigest()


def apply_delta(old, dst, patch, meta):
    """Process the disk once, buffering the original vendor partition in RAM."""
    base_hash, target_hash = hashlib.sha256(), hashlib.sha256()
    remaining = meta["changed_blocks"]
    size = meta["system_size"]
    move = meta["vendor_copy"]

    def next_offset(previous):
        nonlocal remaining
        if not remaining:
            require(not records.read(1), "Unexpected trailing delta data")
            return size
        remaining -= 1
        index = records.read(INDEX.size)
        require(len(index) == INDEX.size, "Truncated delta block index")
        offset = INDEX.unpack(index)[0] * BLOCK
        require(previous < offset < size, "Out-of-order or out-of-range block")
        check_writable(offset, move)
        return offset

    with gzip.GzipFile(fileobj=patch, mode="rb") as records:
        offset = next_offset(-1)
        for pos, data in relocated(old, size, move, base_hash):
            while offset < pos + len(data):
                start = offset - pos
                before = data[start:start + BLOCK]
                record = records.read(2 * BLOCK)
                require(len(record) == 2 * BLOCK, "Truncated delta record")
                mask = int.from_bytes(record[:BLOCK], "little")
                values = int.from_bytes(record[BLOCK:], "little")
                after = ((int.from_bytes(before, "little") & ~mask) | values).to_bytes(BLOCK, "little")
                require(before != after and replacements(before, after) == record,
                        "Invalid delta record or wrong base image")
                data[start:start + BLOCK] = after
                offset = next_offset(offset)
            dst.write(data)
            target_hash.update(data)
    require(base_hash.hexdigest() == BASE, "Incorrect AOSP API 36 r02 base disk SHA-256")
    require(target_hash.hexdigest() == meta["target_sha256"], "Rebuilt system.img SHA-256 mismatch")
