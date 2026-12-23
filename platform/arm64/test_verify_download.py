"""Synthetic raw, gzip, and XZ images for the offline download verifier."""

from contextlib import redirect_stdout
import gzip
import hashlib
import importlib.util
import io
import json
import lzma
from pathlib import Path
import struct
from tempfile import TemporaryDirectory
import unittest


spec = importlib.util.spec_from_file_location("verify_download", Path(__file__).with_name("verify_download.py"))
v = importlib.util.module_from_spec(spec)
spec.loader.exec_module(v)


def fixture():
    # Put the AVB header in the first chunk and the footer in the second.
    raw = bytearray(v.CHUNK + v.BLOCK)
    struct.pack_into("<H", raw, 1024 + 0x38, 0xEF53)
    struct.pack_into("<I", raw, 1024 + 0x18, 2)
    raw[v.BLOCK: v.BLOCK + 4] = b"AVB0"
    struct.pack_into(">4sIIQQQ28x", raw, len(raw) - 64, b"AVBf", 1, 0,
                     v.BLOCK, v.BLOCK, 512)
    return raw


class DownloadTest(unittest.TestCase):
    def setUp(self):
        tmp = self.enterContext(TemporaryDirectory(dir=Path(__file__).resolve().parent))
        self.file = Path(tmp) / "image"
        self.raw = fixture()
        self.sha = hashlib.sha256(self.raw).hexdigest()

    def run_cli(self, payload, expected, size=None, sha=None):
        self.file.write_bytes(payload)
        output = io.StringIO()
        with redirect_stdout(output):
            status = v.main([str(self.file), "--size", str(len(self.raw) if size is None else size),
                             "--sha256", sha or self.sha])
        result = json.loads(output.getvalue())
        self.assertEqual(status == 0, expected, result)
        self.assertIs(result["ok"], expected)
        self.assertEqual(self.file.read_bytes(), payload)
        self.assertEqual(list(self.file.parent.iterdir()), [self.file])
        return result

    def test_raw_gzip_and_xz_have_same_disk_digest(self):
        for encoding, payload in (("none", self.raw), ("gzip", gzip.compress(self.raw)),
                                  ("xz", lzma.compress(self.raw))):
            with self.subTest(encoding=encoding):
                result = self.run_cli(payload, True, sha=self.sha.upper())
                self.assertEqual(result["compression"], encoding)
                self.assertEqual(result["sha256"], self.sha)
                self.assertEqual(result["size"], len(self.raw))
                self.assertEqual(result["block_size"], 4096)
                self.assertEqual(result["avb_footer"]["vbmeta_offset"], v.BLOCK)
                self.assertFalse(result["signature_checked"])

    def test_wrong_disk_digest_and_length(self):
        for size in (0, 1025, v.CHUNK, len(self.raw) + v.BLOCK):
            with self.subTest(size=size):
                self.run_cli(self.raw, False, size=size)
        for sha in ("xyz", "0" * 64):
            with self.subTest(sha=sha):
                self.run_cli(gzip.compress(self.raw), False, sha=sha)

    def test_gzip_truncation_corruption_and_extra_output(self):
        payload = gzip.compress(self.raw)
        self.run_cli(payload[:-4], False)
        self.run_cli(payload[:-8] + bytes(8), False)
        self.run_cli(payload + gzip.compress(b"extra"), False)

    def test_xz_truncation_corruption_and_extra_output(self):
        payload = lzma.compress(self.raw)
        self.run_cli(payload[:-4], False)
        self.run_cli(payload[:-8] + bytes(8), False)
        self.run_cli(payload + lzma.compress(b"extra"), False)

    def test_untrusted_structure_with_matching_digest(self):
        for offset in (1024 + 0x38, 1024 + 0x18, v.BLOCK, -64, -1):
            with self.subTest(offset=offset):
                broken = self.raw.copy()
                broken[offset] ^= 1
                self.run_cli(broken, False, sha=hashlib.sha256(broken).hexdigest())
        for original, offset, length in ((8192, 4096, 256), (4096, 4096, len(self.raw)),
                                         (4096, 8192, 256), (4096, 4096, 12)):
            with self.subTest(original=original, offset=offset, length=length):
                broken = self.raw.copy()
                struct.pack_into(">QQQ", broken, len(broken) - 52, original, offset, length)
                self.run_cli(broken, False, sha=hashlib.sha256(broken).hexdigest())


if __name__ == "__main__":
    unittest.main()
