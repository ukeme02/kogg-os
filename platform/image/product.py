"""Create the KOGG AOSP emulator product filesystem without mounting a disk."""
import hashlib
from pathlib import Path
import re
import subprocess
import sys

from split import MIB

ROOT = Path(__file__).resolve().parents[2]


def populate(work):
    original = work / "product.img"
    output = work / "product-fs.img"
    # Source is the verified 36 r02 emulator base. Use only its ext filesystem
    # as build input. A fresh AVB tree, FEC and signatures are built afterwards.
    with original.open("rb") as stream, output.open("xb") as image:
        for _ in range(379650048 // 4096):
            data = stream.read(4096)
            if len(data) != 4096:
                raise EOFError("Invalid product input")
            image.write(data)
    subprocess.run(["e2fsck", "-f", "-n", output], check=True)
    subprocess.run(["resize2fs", output, "374M"], check=True)
    if output.stat().st_size != 374*MIB:
        raise RuntimeError("Unexpected product filesystem size")

    def fs(cmd, write=False):
        res = subprocess.run(["debugfs", *(["-w"] if write else []), "-R", cmd, output],
                             check=True, capture_output=True, text=True)
        err = "\n".join(line for line in res.stderr.splitlines() if not line.startswith("debugfs "))
        if err and (write or "File not found" not in err):
            raise RuntimeError(f"{cmd}: {err}")
        return res.stdout

    def exists(path):
        return "Inode:" in fs("stat " + path)

    context = work / "product.context"
    context.write_bytes(b"u:object_r:system_file:s0\0")

    def label(path, mode):
        fs(f"set_inode_field {path} mode {mode}", True)
        fs(f"ea_set -f {context} {path} security.selinux", True)
        if "u:object_r:system_file:s0" not in fs("ea_list " + path):
            raise RuntimeError("SELinux label not written for " + path)

    def put(src, path, replace=False):
        if not src.is_file() or src.is_symlink():
            raise RuntimeError("Missing input " + str(src))
        for parent in reversed(Path(path).parents):
            if str(parent) != "/" and not exists(str(parent)):
                fs(f"mkdir {parent}", True)
                label(parent, "040755")
        if exists(path):
            if not replace:
                raise RuntimeError("Unexpected product path " + path)
            fs("rm " + path, True)
        fs(f"write {src} {path}", True)
        label(path, "0100644")
        copy = work / "readback"
        fs(f"dump {path} {copy}")
        if copy.read_bytes() != src.read_bytes():
            raise RuntimeError("Product readback failed for " + path)
        copy.unlink()
        print(f"Installed /product{path} sha256={hashlib.sha256(src.read_bytes()).hexdigest()}")

    props = fs("cat /etc/build.prop")
    for key, value in {"brand": "KOGG", "manufacturer": "KOGG",
                       "model": "KOGG-OS Virtual Phone", "name": "kogg_avd_x86_64"}.items():
        k = "ro.product.product." + key
        props, count = re.subn(r"(?m)^" + re.escape(k) + r"=.*$", k + "=" + value, props)
        if count != 1:
            raise RuntimeError("Unexpected AOSP product property " + k)
    props += "\n# KOGG development image, virtual hardware only\nro.product.kogg.version=0.1-dev\n"
    (work / "build.prop").write_text(props)
    put(work / "build.prop", "/etc/build.prop", replace=True)
    put(work / "KoggHome.apk", "/app/KoggHome/KoggHome.apk")
    put(work / "bootanimation.zip", "/media/bootanimation.zip", replace=True)
    put(ROOT / "app/assets/nunito_sans.ttf", "/fonts/NunitoSans-12ptExtraLight.ttf")
    put(ROOT / "app/assets/OFL.txt", "/etc/licenses/KoggNunitoSans-OFL.txt")
    put(ROOT / "platform/product/fonts_customization.xml", "/etc/fonts_customization.xml")
    for name in ["KoggFramework", "KoggSystemUI"]:
        put(work / f"{name}.apk", f"/overlay/{name}.apk")
    (work / "kogg-release").write_text("KOGG-OS 0.1-dev\nAOSP 16 emulator x86_64\n" + sys.argv[2] + "\n")
    put(work / "kogg-release", "/etc/kogg-release")
    subprocess.run(["e2fsck", "-f", "-n", output], check=True)


if __name__ == "__main__":
    populate(Path(sys.argv[1]))
