"""Read the exact AOSP API 36 r02 AVD layout. Never accept block devices."""
import hashlib
from pathlib import Path
import shutil
import struct
import sys

BASE = "e4a0d85f11c5996ff3eded87800ac55a441829fb193502841ea128af82027d86"
MIB = 1024 * 1024
SUPER = 2 * MIB
PARTITIONS = ("system", "system_dlkm", "system_ext", "product", "vendor")


def read_layout(stream):
    stream.seek(SUPER + 12288)
    data = stream.read(65536)
    magic, major, minor, size = struct.unpack_from("<IHHI", data)
    if (magic, major, minor, size) != (0x414C5030, 10, 0, 128):
        raise ValueError("Unexpected Android logical partition format")
    part, count, psize, ext, n, esize = struct.unpack_from("<6I", data, 80)
    if (count, psize, n, esize) != (5, 52, 5, 24):
        raise ValueError("Expected five linear partitions")
    for i, expected in enumerate(PARTITIONS):
        label, attr, first, total, group = struct.unpack_from("<36s4I", data, size + part + i*psize)
        sectors, kind, start, device = struct.unpack_from("<QIQI", data, size + ext + i*esize)
        if (label.rstrip(b"\0").decode(), attr, first, total, group, kind, device) != (
                expected, 1, i, 1, 1, 0, 0):
            raise ValueError("Unexpected layout for " + expected)
        yield expected, SUPER + start*512, sectors*512


def split(source, out):
    if not source.is_file() or not out.is_dir():
        raise ValueError("Use an AVD disk file and an existing work directory")
    with source.open('rb') as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != BASE:
            raise ValueError("This builder requires the pinned API 36 r02 AOSP emulator disk")
        partitions = [("vbmeta", MIB, MIB), *read_layout(stream)]
        for name, start, length in partitions:
            stream.seek(start)
            print(name, start, length)
            with (out / (name + ".img")).open("xb") as dest:
                while length:
                    chunk = stream.read(min(length, MIB))
                    if not chunk:
                        raise EOFError(name)
                    dest.write(chunk)
                    length -= len(chunk)


if __name__ == "__main__":
    split(Path(sys.argv[1]), Path(sys.argv[2]))
