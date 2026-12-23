#!/usr/bin/env python3
"""Pack a signed virtual development image as an offline delta against AOSP API 36 r02."""

import argparse
import hashlib
import json
from pathlib import Path
import sys
from tempfile import TemporaryDirectory

import delta


def vendor_move(base, built, size):
    # Use the same strict AOSP logical partition reader as the disk builder.
    sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "image"))
    try:
        from split import read_layout
    finally:
        sys.path.pop(0)
    with base.open("rb") as old, built.open("rb") as new:
        layouts = [dict((label, (start, length)) for label, start, length in read_layout(stream))
                   for stream in (old, new)]
    source, length = layouts[0]["vendor"]
    target, target_length = layouts[1]["vendor"]
    delta.require(length == target_length, "Unexpected vendor partition length")
    move = {"source": source, "target": target, "length": length}
    delta.check_move(move, size)
    return move


def pack(base, built, boot_params, output):
    size = delta.regular(base)
    delta.require(size > 0 and size == delta.regular(built) and size % delta.BLOCK == 0,
                  "Use equal, nonempty 4096-byte aligned system.img files")
    params = delta.params(boot_params)
    move = vendor_move(base, built, size)
    output.mkdir(parents=True, exist_ok=True)
    delta.require(not output.is_symlink() and not any(output.iterdir()), "Output folder must be empty")
    # Keep unfinished records outside the artifact directory until the pinned
    # base digest and target size have both been checked.
    with TemporaryDirectory(dir=output.parent) as tmp:
        work = Path(tmp)
        patch = work / delta.PATCH
        with base.open("rb") as old, built.open("rb") as new, patch.open("xb") as stream:
            changed, target = delta.write_delta(old, new, stream, size, move)
        meta = {
            "format": delta.FORMAT, "sdk": delta.SDK, "revision": 2,
            "vendor_copy": move,
            "block_size": delta.BLOCK, "system_size": size, "changed_blocks": changed,
            "base_sha256": delta.BASE, "target_sha256": target,
            "params_sha256": hashlib.sha256(params).hexdigest(),
            "patch_sha256": delta.digest(patch),
        }
        (work / delta.PARAMS).write_bytes(params)
        (work / delta.MANIFEST).write_bytes(
            (json.dumps(meta, sort_keys=True, indent=2) + "\n").encode("ascii"))
        for name in (delta.PATCH, delta.PARAMS, delta.MANIFEST):
            (work / name).rename(output / name)
    print(f"Changed {changed} of {size // delta.BLOCK} blocks, {(output / delta.PATCH).stat().st_size} bytes compressed")
    print(f"Vendor copied from SDK at {move['source']} to {move['target']}, {move['length']} bytes excluded")
    print(f"KOGG x86_64 system.img SHA-256 {target}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("base_system", "built_system", "verified_boot_params", "delta_dir"):
        parser.add_argument(name, type=Path)
    args = parser.parse_args()
    pack(args.base_system, args.built_system, args.verified_boot_params, args.delta_dir)
