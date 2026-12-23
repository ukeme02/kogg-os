"""Build a development-only ARM64 Android system.img without mounting or running it."""
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "platform/sign_virtual"))
from sign import tools, require, signed_metadata

BASE_SHA = "b030b1690e889ff3423c938ad909da029d5596b4334839c3cc86a889620a9019"
INPUT_SIZE = 1996521472
FILESYSTEM_SIZE = 1936 * (1 << 20)
PARTITION_SIZE = 1984 * (1 << 20)
SPL = "2026-12-05"
BUILD_ID = "CP4A.261205.010"
PRODUCT = "/system/product"


def digest(src):
    with src.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def check_release(prop_file):
    props = prop_file.splitlines()
    for key, value in {"ro.build.id": BUILD_ID, "ro.build.version.sdk": "37",
                       "ro.build.version.release": "17",
                       "ro.build.version.security_patch": SPL}.items():
        matches = [line for line in props if line.startswith(key + "=")]
        require(matches == [key + "=" + value], "Unexpected source property " + key)


def check_descriptors(avb, descriptors):
    props = [(d.key, d.value.decode()) for d in descriptors if isinstance(d, avb.AvbPropertyDescriptor)]
    for key, value in {"com.android.build.system.os_version": "17",
                       "com.android.build.system.security_patch": SPL}.items():
        require([v for k, v in props if k == key] == [value], "Unexpected AVB property " + key)
    require(any(k == "com.android.build.system.fingerprint" and BUILD_ID in v for k, v in props),
            "Missing original build fingerprint")
    return sorted(props)


def customize(work, image, commit):
    def fs(op, write=False):
        p = subprocess.run(["debugfs", *(["-w"] if write else []), "-R", op, image],
                           check=True, text=True, capture_output=True)
        err = "\n".join(line for line in p.stderr.splitlines() if not line.startswith("debugfs "))
        if err and (write or "File not found" not in err):
            raise RuntimeError(f"{op}: {err}")
        return p.stdout

    def exists(path):
        return "Inode:" in fs(f"stat {path}")

    context = work / "product-context"
    context.write_bytes(b"u:object_r:system_file:s0\0")

    def label(path, mode):
        fs(f"set_inode_field {path} mode {mode}", True)
        fs(f"ea_set -f {context} {path} security.selinux", True)
        require("u:object_r:system_file:s0" in fs(f"ea_list {path}"), "Missing context " + str(path))

    def install(src, relative, *, replace=False):
        require(src.is_file() and not src.is_symlink(), "Missing input " + str(src))
        path = PRODUCT + "/" + relative
        for parent in reversed(Path(path).parents):
            if str(parent) != "/" and not exists(parent):
                fs(f"mkdir {parent}", True)
                label(parent, "040755")
        if exists(path):
            require(replace, "Conflicting product file " + path)
            fs(f"rm {path}", True)
        fs(f"write {src} {path}", True)
        label(path, "0100600" if relative == "etc/build.prop" else "0100644")
        copy = work / "checkfile"
        fs(f"dump {path} {copy}")
        require(digest(copy) == digest(src), "Content differs " + path)
        print(digest(copy), path)
        copy.unlink()

    sysprops = fs("cat /system/build.prop")
    check_release(sysprops)
    require("ro.system.product.cpu.abilist64=arm64-v8a" in sysprops.splitlines(), "Unexpected ABI")
    require(exists("/system/system_ext/apex/com.android.vndk.v33.apex")
            or exists("/system/apex/com.android.vndk.v33.apex"), "Missing VNDK 33")
    for folder in ["/system/apex", "/system/system_ext/apex", "/system/product/apex",
                   "/system/lib64", "/system/product/overlay/config"]:
        matches = [s for s in fs("ls -p " + folder).splitlines() if "vndk" in s or "config.xml" in s]
        print(folder, "VNDK/config inventory:", matches)
    # The upstream userdebug build includes a development-only su program.
    # Do not include it in this product. This does not harden the rest of userdebug.
    for binary in ("/system/xbin/su", "/system/bin/su"):
        if exists(binary):
            fs("rm " + binary, True)
        require(not exists(binary), "Unexpected su program")
    print("No su executable at either standard system path")
    props = fs("cat /system/product/etc/build.prop")
    for k, v in {"brand": "KOGG", "model": "KOGG-OS ARM64 Development",
                 "manufacturer": "KOGG", "name": "kogg_arm64_dev"}.items():
        prop = "ro.product.product." + k
        props, count = re.subn(r"(?m)^" + re.escape(prop) + r"=.*$", prop + "=" + v, props)
        require(count == 1, "Missing product property " + prop)
    props += "\nro.product.kogg.version=0.3-dev\n"
    (work / "build.prop").write_text(props)
    install(work / "build.prop", "etc/build.prop", replace=True)
    install(work / "KoggHome.apk", "app/KoggHome/KoggHome.apk")
    install(work / "bootanimation.zip", "media/bootanimation.zip")
    install(ROOT / "app/assets/nunito_sans.ttf", "fonts/NunitoSans-12ptExtraLight.ttf")
    install(ROOT / "app/assets/OFL.txt", "etc/licenses/KoggNunitoSans-OFL.txt")
    install(ROOT / "platform/product/fonts_customization.xml", "etc/fonts_customization.xml")
    for name in ("KoggFramework", "KoggSystemUI"):
        install(work / (name + ".apk"), f"overlay/{name}.apk")
    # kogg-profile checks the original Android 16 host. Keep it separate from API 37.
    release = ("KOGG-OS 0.3-dev\nARM64 Android 17 development system only\n" + commit +
               f"\nAOSP android-17.0.0_r2 {BUILD_ID}\nPatch level {SPL}\nNo approved handset deployment\n")
    (work / "kogg-release").write_text(release)
    install(work / "kogg-release", "etc/kogg-release")
    require(sysprops == fs("cat /system/build.prop"), "Original platform properties changed")
    print("Unchanged Android 17 system build properties", BUILD_ID, SPL)
    fs("dump /system/etc/vintf/compatibility_matrix.7.xml " + str(work / "post-matrix.xml"))
    require(digest(work / "post-matrix.xml") == digest(ROOT / "arm64-results/compatibility_matrix.7.xml"),
            "Framework matrix changed")


def build(work, stage, commit):
    base = work / "base.img"
    require(digest(base) == BASE_SHA and re.fullmatch("[0-9a-f]{40}", commit), "Unexpected input")
    avb = tools(stage)
    env = dict(os.environ, PATH=str(stage / "bin") + os.pathsep + os.environ["PATH"])

    def run(*args):
        return subprocess.check_output([sys.executable, "-B", stage / "avbtool.py", *args],
                                       env=env, text=True).strip()

    original = stage / "system.img"
    os.link(base, original)
    print(run("info_image", "--image", original))
    print(run("verify_image", "--image", original))
    handle = avb.ImageHandler(str(original), read_only=True)
    footer, header, descriptors, _ = avb.Avb()._parse_image(handle)
    require(footer and footer.original_image_size == INPUT_SIZE and header.flags == 0,
            "Unexpected original AVB parameters")
    source_properties = check_descriptors(avb, descriptors)
    properties = []
    for d in descriptors:
        if isinstance(d, avb.AvbPropertyDescriptor):
            properties += ["--prop", d.key + ":" + d.value.decode()]
        else:
            require(isinstance(d, avb.AvbHashtreeDescriptor) and d.partition_name == "system",
                    "Unexpected descriptor on source GSI")
    target = work / "system.img"
    with original.open("rb") as source, target.open("xb") as dest:
        shutil.copyfileobj(source, dest, length=1 << 20)
        dest.truncate(INPUT_SIZE)
    subprocess.run(["e2fsck", "-f", "-n", target], check=True)
    # The upstream filesystem has only 5.8 MiB available. Extend this copy
    # before installing KOGG and building a fresh integrity tree.
    subprocess.run(["resize2fs", target, str(FILESYSTEM_SIZE // 4096)], check=True)
    require(target.stat().st_size == FILESYSTEM_SIZE, "Unexpected filesystem size")
    customize(work, target, commit)
    subprocess.run(["e2fsck", "-f", "-n", target], check=True)
    key = stage / "test.pem"
    subprocess.run(["openssl", "genrsa", "-out", key, "4096"], check=True)
    public = avb.RSAPublicKey(str(key)).encode()
    run("add_hashtree_footer", "--image", target, "--partition_name", "system",
        "--partition_size", str(PARTITION_SIZE), "--hash_algorithm", "sha256",
        "--block_size", "4096", "--fec_num_roots", "2", "--algorithm", "SHA256_RSA4096",
        "--rollback_index", str(header.rollback_index), "--rollback_index_location",
        str(header.rollback_index_location), "--key", key, *properties)
    print(run("verify_image", "--image", target, "--key", key))
    key.unlink()
    new_header, new, _ = signed_metadata(avb, target, "SHA256_RSA4096", public)
    require(check_descriptors(avb, new) == source_properties, "AVB properties changed")
    trees = [item for item in new if isinstance(item, avb.AvbHashtreeDescriptor)]
    require(len(trees) == 1 and trees[0].partition_name == "system" and trees[0].flags == 0
            and trees[0].image_size == FILESYSTEM_SIZE and trees[0].fec_num_roots == 2
            and trees[0].fec_size > 0 and trees[0].hash_algorithm == "sha256"
            and new_header.rollback_index == header.rollback_index
            and new_header.rollback_index_location == header.rollback_index_location,
            "New AVB verification failed")
    require(target.stat().st_size == PARTITION_SIZE, "Wrong image size")
    print(run("info_image", "--image", target))
    print("KOGG ARM64 development disk SHA256", digest(target))
    print("Source commit", commit)
    print("OFFLINE ONLY. Boot, vendor support, recovery and OEM trust unverified.")


if __name__ == "__main__":
    require(os.getenv("GITHUB_ACTIONS") == "true" and os.getenv("KOGG_HOST") == "github-hosted",
            "Only build on a disposable public runner")
    with tempfile.TemporaryDirectory(dir=sys.argv[1]) as staging:
        build(Path(sys.argv[1]), Path(staging), sys.argv[2])
