"""Assemble a new development AVD disk from verified logical images with AOSP lpmake."""
import base64
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from urllib.request import urlopen

from split import MIB, PARTITIONS, SUPER, BASE, read_layout

TOOLS = "https://android.googlesource.com/kernel/prebuilts/build-tools/+/010d8a83d84ced4beef7779453766350db8c08cd/linux-x86/"
FILES = {
    "bin/lpmake": "8997d82cb464e77323da92b84357c8661652b5f4bdd74750b621df626855d9cf",
    "lib64/libc++.so": "7b91de1cba2ad902aad871b77e58af40ec339aac6d514452f71475e895e1fba6",
    "lib64/libbase.so": "eac31f380d74987cc2d8a29b48b8c92d0a843efa44f1b26e1662528a4858560f",
    "lib64/liblog.so": "ea0f994520f853af3d3447ad76d66c26f4eb97d33968c14bf6aa1ab0172a175d",
    "lib64/liblp.so": "cc69d4f8b7cd7cc425baf6f0c30fae5f5defc2b653db3de0bd0aa89ea99826ad",
    "lib64/libz-host.so": "dc07f70f554bb876e0ac56a647b37eb4415d5edb4125bcf654c6b9eec68d2dea",
    "lib64/libsparse-host.so": "3d8c7a4fe62604896bfb1646b14c69e484cd019167ad52312088eb04f33ae7fa",
    "lib64/libcrypto-host.so": "2eef790dfa06cb7bfbfe941959678894113e0fa58bc1589be6d200d2945bc135",
    "lib64/libcrypto_utils.so": "d7b1c7d3b501d0accba65948365d451d29c4aa2e3d9c37a9bc6aab4d2b3ee68d",
    "lib64/libext4_utils.so": "9675acbe19bc3a7a345d4daafd8d709bd419befdad1eaec974856856e6e32200",
}


def require(test, why):
    if not test:
        raise ValueError(why)


def tools(root):
    def fetch(name):
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        for attempt in range(4):
            try:
                with urlopen(TOOLS + name + "?format=TEXT", timeout=45) as response:
                    data = base64.b64decode(response.read())
                break
            except OSError:
                if attempt == 3:
                    raise
                time.sleep(2**attempt)
        require(hashlib.sha256(data).hexdigest() == FILES[name], "AOSP checksum mismatch " + name)
        with path.open("xb") as target:
            target.write(data)
    with ThreadPoolExecutor(4) as workers:
        list(workers.map(fetch, FILES))
    (root / "bin/lpmake").chmod(0o755)


def assemble(base, work):
    root = work / "partition-tools"
    tools(root)
    disk = work / "kogg-system.img"
    new_super = work / "super.img"
    group = "emulator_dynamic_partitions"
    args = [root / "bin/lpmake", "--metadata-size", "65536", "--metadata-slots", "2",
            "--super-name", "super", "--device", "super:1895825408",
            "--group", group + ":1887436800", "--output", new_super]
    for label in PARTITIONS:
        src = work / (label + ".img")
        require(src.is_file() and not src.is_symlink(), "Missing image " + label)
        args += ["--partition", f"{label}:readonly:{src.stat().st_size}:{group}",
                 "--image", f"{label}={src}"]
    subprocess.run(args, check=True, env={**os.environ, "LD_LIBRARY_PATH": str(root / "lib64")})
    require(new_super.stat().st_size == 1895825408, "Wrong virtual super size")
    vbmeta = (work / "vbmeta.img").read_bytes()
    require(vbmeta.startswith(b"AVB0") and len(vbmeta) <= MIB, "Missing boot metadata")
    with base.open("rb") as original, disk.open("xb") as output:
        require(hashlib.file_digest(original, "sha256").hexdigest() == BASE, "Unexpected base")
        original.seek(0)
        output.write(original.read(MIB))
        output.write(vbmeta.ljust(MIB, b"\0"))
        with new_super.open("rb") as image:
            shutil.copyfileobj(image, output, MIB)
        original.seek(SUPER + new_super.stat().st_size)
        shutil.copyfileobj(original, output)
    require(disk.stat().st_size == base.stat().st_size, "Disk geometry changed")
    # Read all five partitions back at their new physical offsets.
    with disk.open("rb") as result:
        layout = list(read_layout(result))
        for label, start, length in layout:
            result.seek(start)
            with (work / (label + ".img")).open("rb") as src:
                require(os.fstat(src.fileno()).st_size == length, "Logical size mismatch")
                while length:
                    block = src.read(min(MIB, length))
                    require(block and result.read(len(block)) == block, "Disk mismatch " + label)
                    length -= len(block)
            print("Verified assembled logical image", label)


if __name__ == "__main__":
    assemble(Path(sys.argv[1]), Path(sys.argv[2]))
