"""Offline regression checks for the portable ARM64 reconstruction tool."""
import gzip
import hashlib
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import restore_release as restore
from test_verify_download import fixture


class RestoreTests(unittest.TestCase):
    def setUp(self):
        self.root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        old = self.root / "base.img"
        new = self.root / "target.img"
        self.delta = self.root / "bundle"
        self.output = self.root / "arm64.img.gz"
        raw = fixture()
        old.write_bytes(raw)
        self.gz = self.root / "input.gz"
        self.gz.write_bytes(gzip.compress(raw))
        raw[103] = 44
        new.write_bytes(raw)
        self.meta = restore.delta.pack(old, new, self.delta)
        self.enterContext(patch.multiple(restore, TARGET_SIZE=len(raw), RAW=self.meta["base_sha256"],
                                         LENGTH=self.gz.stat().st_size,
                                         COMPRESSED=hashlib.sha256(self.gz.read_bytes()).hexdigest()))
        self.enterContext(patch("restore_release.shutil.disk_usage")).return_value.free = 4 * 1024**3

    def test_local(self):
        proof = restore.restore(self.delta, self.output, self.gz, False)
        self.assertEqual(proof["sha256"], self.meta["target_sha256"])
        with self.assertRaises(ValueError):
            restore.restore(self.delta, self.output, self.gz, False)

    def test_download_and_reject_wrong_archive(self):
        with patch("restore_release.build_opener") as opener:
            opener.return_value.open.return_value = io.BytesIO(b"wrong")
            with self.assertRaisesRegex(ValueError, "Wrong upstream"):
                restore.restore(self.delta, self.output, None, True)
            self.assertFalse(self.output.exists())
            opener.return_value.open.return_value = io.BytesIO(self.gz.read_bytes())
            self.assertTrue(restore.restore(self.delta, self.output, None, True)["ok"])

    def test_reject_non_https_redirect(self):
        with self.assertRaises(ValueError):
            restore.SecureRedirect().redirect_request(None, None, 302, "", {}, "http://example.org/")
