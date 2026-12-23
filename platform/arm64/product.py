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

BASE_SHA = "a0704a7909328cc077f314f25ed47c5ce02b4a095cc932dd36060e4a90d333a8"
PROFILE_SHA = "64dc9db7a50c8379934c3890c6f09a54d400ab3a578e7b73cda556f8f297796b"
FILESYSTEM_SIZE = 2176430080
PARTITION_SIZE = 2120 * (1 << 20)
PRODUCT = "/system/product"


def digest(src):
    with src.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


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

    def install(src, relative, *, replace=False, executable=False):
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
        label(path, "0100755" if executable else "0100644")
        copy = work / "checkfile"
        fs(f"dump {path} {copy}")
        require(digest(copy) == digest(src), "Content differs " + path)
        print(digest(copy), path)
        copy.unlink()

    sysprops = fs("cat /system/build.prop")
    for expected in ("ro.build.version.sdk=36", "ro.system.product.cpu.abilist64=arm64-v8a",
                     "ro.build.version.security_patch=2025-06-05"):
        require(expected in sysprops.splitlines(), "Unexpected " + expected)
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
    props += "\nro.product.kogg.version=0.2-dev\n"
    (work / "build.prop").write_text(props)
    install(work / "build.prop", "etc/build.prop", replace=True)
    install(work / "KoggHome.apk", "app/KoggHome/KoggHome.apk")
    install(work / "bootanimation.zip", "media/bootanimation.zip")
    install(ROOT / "app/assets/nunito_sans.ttf", "fonts/NunitoSans-12ptExtraLight.ttf")
    install(ROOT / "app/assets/OFL.txt", "etc/licenses/KoggNunitoSans-OFL.txt")
    install(ROOT / "platform/product/fonts_customization.xml", "etc/fonts_customization.xml")
    for name in ("KoggFramework", "KoggSystemUI"):
        install(work / (name + ".apk"), f"overlay/{name}.apk")
    probe = ROOT / "arm64-native/kogg-profile"
    require(digest(probe) == PROFILE_SHA, "Native check differs from the tested Android binary")
    install(probe, "bin/kogg-profile", executable=True)
    release = ("KOGG-OS 0.2-dev\nARM64 Android 16 Treble development system only\n" + commit +
               "\nBase TrebleDroid ci-20250617\nPatch level 2025-06-05\nNot approved for handset deployment\n")
    (work / "kogg-release").write_text(release)
    install(work / "kogg-release", "etc/kogg-release")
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
    require(footer and footer.original_image_size == FILESYSTEM_SIZE and header.flags == 0,
            "Unexpected original AVB parameters")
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
        dest.truncate(FILESYSTEM_SIZE)
    subprocess.run(["e2fsck", "-f", "-n", target], check=True)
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
