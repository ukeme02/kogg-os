"""Sign a fresh emulator product with a disposable KOGG development key.

Only accepts the extracted AOSP SDK 36 r02 virtual disk on a hosted runner.
The Android emulator parameter file and the two signed outputs are emitted
only after verifying signatures, the system chain and supplied filesystems.
"""
import base64
from collections import Counter
import hashlib
import importlib.util
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
from urllib.request import urlopen


MIB = 1 << 20
PRODUCT_SIZE = 384 * MIB
SIGNATURE = "SHA256_RSA4096"
SDK_META = "42f80db580f5c77e7be1a3e5f0eccf6c93791a955ec1c38728519c3eb189c779"
SDK_DIGEST = "d691872627a6e6bd3bceb7dac3a30a498d305819c117349424d61aae8093028f"
GOOGLE = "https://android.googlesource.com/"
LINUX = "kernel/prebuilts/build-tools/+/010d8a83d84ced4beef7779453766350db8c08cd/linux-x86/"
TOOLS = {
    "avbtool.py": ("platform/external/avb/+/refs/tags/android-16.0.0_r4/avbtool.py",
                   "14dc8d6ec533f551ec05ffd9a986ced0fd1290a201f62c91dad329dd51dfe3ed"),
    "bin/fec": (LINUX + "bin/fec",
                "9d8b7a4cb217e2a806552d4c31d1360ff6cda6f0c30e9602fcd37d754ce1e8ca"),
    "lib64/libc++.so": (LINUX + "lib64/libc++.so",
                        "7b91de1cba2ad902aad871b77e58af40ec339aac6d514452f71475e895e1fba6"),
}


def require(condition, detail):
    if not condition:
        raise ValueError(detail)


def tools(folder):
    for relative, (source, expected) in TOOLS.items():
        dest = folder / relative
        dest.parent.mkdir(exist_ok=True)
        for attempt in range(4):
            try:
                with urlopen(GOOGLE + source + "?format=TEXT", timeout=60) as response:
                    data = base64.b64decode(response.read(4 * MIB))
                break
            except OSError:
                if attempt == 3:
                    raise
                time.sleep(2 ** attempt)
        require(hashlib.sha256(data).hexdigest() == expected, "Tool digest mismatch: " + relative)
        dest.write_bytes(data)
        dest.chmod(0o700 if relative == "bin/fec" else 0o600)
    spec = importlib.util.spec_from_file_location("avbtool", folder / "avbtool.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def signed_metadata(avb, path, algorithm, public_key=None):
    # Use the same parser and verifier as the pinned avbtool's verify_image.
    image = avb.ImageHandler(str(path), read_only=True)
    parser = avb.Avb()
    _, header, descriptors, _ = parser._parse_image(image)
    blob = parser._load_vbmeta_blob(image)
    require(avb.lookup_algorithm_by_type(header.algorithm_type)[0] == algorithm,
            "Unexpected signing algorithm in " + path.name)
    require(header.flags == 0 and avb.verify_vbmeta_signature(header, blob),
            "Invalid signature or nonzero flags in " + path.name)
    if public_key is not None:
        offset = header.SIZE + header.authentication_data_block_size + header.public_key_offset
        require(blob[offset:offset + header.public_key_size] == public_key,
                "Unexpected public key in " + path.name)
    return header, descriptors, blob


def product_tree(avb, descriptors):
    trees = [d for d in descriptors if isinstance(d, avb.AvbHashtreeDescriptor)
             and d.partition_name == "product"]
    require(len(trees) == 1, "Expected a unique product hashtree")
    return trees[0]


def describe_boot(size, digest):
    params = [f"androidboot.vbmeta.size={size}", "androidboot.vbmeta.hash_alg=sha256",
              "androidboot.vbmeta.digest=" + digest]
    return "# " + " ".join(params) + "\nmajor_version: 2\n" + "".join(
        f'param: "{item}"\n' for item in params)


def build(root, stage):
    original = root / "vbmeta.img"
    require(hashlib.sha256(original.read_bytes()).hexdigest() == SDK_META,
            "Expected the unmodified Android SDK 36 r02 emulator vbmeta partition")
    source = root / "product-fs.img"
    length = source.stat().st_size
    require(0 < length <= 374 * MIB and length % 4096 == 0, "Bad product filesystem size")
    with source.open("rb") as stream:
        stream.seek(1024 + 56)
        require(stream.read(2) == b"\x53\xef", "Expected raw ext4 product filesystem")
    avb = tools(stage)
    env = dict(os.environ, PATH=str(stage / "bin") + os.pathsep + os.environ["PATH"])

    def run(*args):
        return subprocess.check_output([sys.executable, "-B", stage / "avbtool.py", *args],
                                       env=env, text=True).strip()

    old_header, old, old_blob = signed_metadata(avb, original, SIGNATURE)
    chains = [d for d in old if isinstance(d, avb.AvbChainPartitionDescriptor)]
    require(len(chains) == 1 and chains[0].partition_name == "system",
            "Unexpected SDK image chain")
    system = stage / "system.img"
    os.link(root / "system.img", system)
    _, _, system_blob = signed_metadata(avb, system, "SHA256_RSA2048", chains[0].public_key)
    require(hashlib.sha256(old_blob + system_blob).hexdigest() == SDK_DIGEST,
            "The SDK chain differs from the original emulator boot parameters")
    print(run("verify_image", "--image", system))

    key = stage / "development.pem"
    subprocess.run(["openssl", "genrsa", "-out", key, "4096"], check=True)
    public_key = avb.RSAPublicKey(str(key)).encode()
    product = stage / "product.img"
    shutil.copyfile(source, product)
    signing = ["--algorithm", SIGNATURE, "--key", key]
    run("add_hashtree_footer", "--image", product, "--partition_name", "product",
        "--partition_size", str(PRODUCT_SIZE), "--hash_algorithm", "sha256",
        "--block_size", "4096", "--fec_num_roots", "2", *signing)
    require(product.stat().st_size == PRODUCT_SIZE, "Wrong product partition size")
    print(run("verify_image", "--image", product, "--key", key))
    _, created, _ = signed_metadata(avb, product, SIGNATURE, public_key)
    tree = product_tree(avb, created)
    require(tree.image_size == length and tree.fec_num_roots == 2 and tree.fec_size > 0
            and tree.fec_offset == tree.tree_offset + tree.tree_size and tree.flags == 0
            and tree.hash_algorithm == "sha256", "Bad product integrity metadata")
    meta = stage / "vbmeta.img"
    run("make_vbmeta_image", "--output", meta, "--padding_size", str(MIB),
        "--rollback_index", str(old_header.rollback_index),
        "--rollback_index_location", str(old_header.rollback_index_location),
        "--include_descriptors_from_image", original,
        "--include_descriptors_from_image", product, *signing)
    key.unlink()
    new_header, current, blob = signed_metadata(avb, meta, SIGNATURE, public_key)
    require(meta.stat().st_size == MIB and new_header.rollback_index == old_header.rollback_index
            and new_header.rollback_index_location == old_header.rollback_index_location,
            "Changed boot metadata size or rollback controls")
    replaced = product_tree(avb, old)
    expected = Counter(bytes((tree if d is replaced else d).encode()) for d in old)
    require(expected == Counter(bytes(d.encode()) for d in current), "Descriptor mismatch")
    # The SDK exports no separate vendor_boot.img. Its original descriptor is
    # pinned above along with the unchanged properties and the system chain.
    for desc in current:
        if isinstance(desc, avb.AvbHashtreeDescriptor) and desc.partition_name != "product":
            require(desc.verify(str(root), ".img", {}, None, False),
                    "Invalid " + desc.partition_name + " filesystem")
    digest = run("calculate_vbmeta_digest", "--image", meta, "--hash_algorithm", "sha256")
    require(digest == hashlib.sha256(blob + system_blob).hexdigest(), "Chain digest mismatch")
    size = len(blob) + len(system_blob)
    params = stage / "VerifiedBootParams.textproto"
    params.write_text(describe_boot(size, digest), encoding="ascii")
    for path in (product, meta, params):
        path.replace(root / path.name)
    print(f"Signed virtual product, 2 FEC roots, {len(current) - 1} unchanged descriptors, "
          f"{size} bytes of boot metadata, digest {digest}")


def main():
    require(len(sys.argv) == 2 and os.getenv("GITHUB_ACTIONS") == "true"
            and os.getenv("RUNNER_OS") == "Linux" and os.getenv("KOGG_HOST") == "github-hosted",
            "Run only on the disposable KOGG emulator builder")
    root = Path(sys.argv[1]).resolve(strict=True)
    require(root == Path(os.environ["RUNNER_TEMP"]).resolve(strict=True) and root != Path("/"),
            "Use the runner temporary directory")
    for name in ("vbmeta", "system", "vendor", "system_ext", "system_dlkm", "product", "product-fs"):
        path = root / (name + ".img")
        require(path.is_file() and not path.is_symlink(), "Expected an SDK file at " + name)
    os.umask(0o077)
    with tempfile.TemporaryDirectory(dir=root, prefix="kogg-sign-") as work:
        build(root, Path(work))


if __name__ == "__main__":
    main()
