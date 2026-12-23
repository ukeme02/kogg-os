"""Round trips on synthetic binary images without a phone or network."""

import gzip
import hashlib
import importlib.util
import io
import json
import lzma
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest


SCRIPT = Path(__file__).with_name("delta.py")
spec = importlib.util.spec_from_file_location("delta", SCRIPT)
delta = importlib.util.module_from_spec(spec)
spec.loader.exec_module(delta)


class DeltaTests(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.old = self.root / "old.img"
        self.new = self.root / "new.img"
        self.out = self.root / "new.img.xz"
        self.directory = self.root / "delta"
        self.patch = self.directory / "system.delta.gz"
        self.meta = self.directory / "manifest.json"
        self.block = delta.BLOCK
        self.distinct = bytes(range(256)) * (self.block // 256)
        self.base = self.distinct + b"A" * self.block + b"B" * delta.CHUNK
        self.target = (self.distinct + b"X" * self.block + b"B" * delta.CHUNK
                       + bytes(self.block * 2) + b"Y" * self.block)
        self.old.write_bytes(self.base)
        self.new.write_bytes(self.target)
        self.source = lzma.compress(self.base, preset=1)

    def pack(self):
        return delta.pack(self.old, self.new, self.directory)

    def test_streaming_cli_writes_only_changed_blocks(self):
        cli = [sys.executable, "-B", str(SCRIPT)]
        subprocess.run(cli + ["pack", self.old, self.new, self.directory],
                       check=True, capture_output=True)
        self.assertEqual(set(self.directory.iterdir()), {self.patch, self.meta})
        metadata = json.loads(self.meta.read_bytes())
        self.assertEqual(metadata["changed_blocks"], 2)
        self.assertEqual(metadata["target_size"], len(self.target))
        self.assertEqual(metadata["base_sha256"], hashlib.sha256(self.base).hexdigest())
        self.assertEqual(metadata["target_sha256"], hashlib.sha256(self.target).hexdigest())
        self.assertEqual(metadata["patch_sha256"], hashlib.sha256(self.patch.read_bytes()).hexdigest())
        payload = gzip.decompress(self.patch.read_bytes())
        self.assertNotIn(self.distinct, payload)
        self.assertEqual(len(payload), len(delta.MAGIC) + 2 * (self.block + delta.INDEX.size))
        subprocess.run(cli + ["apply", "-", self.directory, self.out],
                       input=self.source, check=True, capture_output=True)
        self.assertEqual(lzma.decompress(self.out.read_bytes()), self.target)

    def test_shrinking_with_unchanged_prefix_and_local_xz(self):
        self.new.write_bytes(self.distinct)
        base_xz = self.root / "old.xz"
        base_xz.write_bytes(self.source)
        self.assertEqual(self.pack()["changed_blocks"], 0)
        delta.apply(base_xz, self.directory, self.out)
        self.assertEqual(lzma.decompress(self.out.read_bytes()), self.distinct)

    def test_stdin_gzip_to_gzip(self):
        self.pack()
        output = self.root / "system.img.gz"
        subprocess.run([sys.executable, "-B", str(SCRIPT), "apply", "-", self.directory, output],
                       input=gzip.compress(self.base), check=True, capture_output=True)
        self.assertEqual(gzip.decompress(output.read_bytes()), self.target)

    def test_magic_and_cross_format_output(self):
        self.pack()
        disguised = self.root / "old.img.xz"
        disguised.write_bytes(gzip.compress(self.base))
        output = self.root / "unlabelled"
        delta.apply(disguised, self.directory, output)
        self.assertEqual(lzma.decompress(output.read_bytes()), self.target)
        output = self.root / "result.img.gz"
        delta.apply(io.BytesIO(self.source), self.directory, output)
        self.assertEqual(gzip.decompress(output.read_bytes()), self.target)

    def test_bad_gzip_or_unknown_format_leaves_no_target(self):
        self.pack()
        data = gzip.compress(self.base)
        for invalid in (b"unknown", b"\x1f\x8b", data[:-1], data[:-8] + bytes(8)):
            with self.assertRaises((ValueError, EOFError, gzip.BadGzipFile)):
                delta.apply(io.BytesIO(invalid), self.directory, self.out)
            self.assertFalse(self.out.exists())

    def test_bad_input_and_wrong_checksums_leave_no_output(self):
        metadata = self.pack()
        expected = set(self.root.iterdir())
        wrong_base = lzma.compress(b"!" + self.base[1:], preset=1)
        for source in (wrong_base, self.source[:-25], lzma.compress(self.base + bytes(self.block), preset=1)):
            with self.assertRaises((ValueError, EOFError, lzma.LZMAError)):
                delta.apply(io.BytesIO(source), self.directory, self.out)
            self.assertEqual(set(self.root.iterdir()), expected)
        for field in ("base_sha256", "target_sha256", "patch_sha256"):
            self.meta.write_text(json.dumps({**metadata, field: "0" * 64}), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "SHA-256"):
                delta.apply(io.BytesIO(self.source), self.directory, self.out)
            self.assertEqual(set(self.root.iterdir()), expected)

    def test_patch_integrity_and_order(self):
        metadata = self.pack()
        raw = gzip.decompress(self.patch.read_bytes())
        self.patch.write_bytes(b"damaged")
        with self.assertRaisesRegex(ValueError, "Patch SHA-256"):
            delta.apply(io.BytesIO(self.source), self.directory, self.out)
        record = raw[len(delta.MAGIC):len(delta.MAGIC) + self.block + delta.INDEX.size]
        for broken in (raw + b"extra", raw[:-1], delta.MAGIC + record * 2):
            binary = gzip.compress(broken)
            self.patch.write_bytes(binary)
            metadata["patch_sha256"] = hashlib.sha256(binary).hexdigest()
            self.meta.write_text(json.dumps(metadata), encoding="utf-8")
            with self.assertRaises(ValueError):
                delta.apply(io.BytesIO(self.source), self.directory, self.out)
            self.assertFalse(self.out.exists())

    def test_refuse_overwrite_and_bad_sizes(self):
        metadata = self.pack()
        self.out.write_bytes(b"existing")
        with self.assertRaises(ValueError):
            self.pack()
        with self.assertRaises(ValueError):
            delta.apply(io.BytesIO(self.source), self.directory, self.out)
        self.assertEqual(self.out.read_bytes(), b"existing")
        for size in (0, -1, self.block + 1, delta.LIMIT + self.block, "123", True):
            self.meta.write_text(json.dumps({**metadata, "target_size": size}), encoding="utf-8")
            with self.assertRaises(ValueError):
                delta.manifest(self.directory)


if __name__ == "__main__":
    unittest.main()
