"""Offline tests with synthetic files. No SDK, emulator or phone required."""

from contextlib import redirect_stdout
import gzip
import io
import json
from pathlib import Path
import struct
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock, patch
from zipfile import ZipFile, ZIP_DEFLATED

import assemble
import boot_virtual
import delta
import pack
import verify_archive


def logical_table(disk, vendor_start):
    """Minimal API 36 LP table using the same single linear extent per partition."""
    pos = 2 * delta.CHUNK + 12288
    struct.pack_into("<IHHI", disk, pos, 0x414C5030, 10, 0, 128)
    struct.pack_into("<6I", disk, pos + 80, 0, 5, 52, 260, 5, 24)
    for i, label in enumerate(("system", "system_dlkm", "system_ext", "product", "vendor")):
        struct.pack_into("<36s4I", disk, pos + 128 + 52*i, label.encode(), 1, i, 1, 1)
        sector = (vendor_start - 2 * delta.CHUNK) // 512 if label == "vendor" else 512 + i*8
        length = delta.VENDOR_SIZE // 512 if label == "vendor" else 8
        struct.pack_into("<QIQI", disk, pos + 128 + 260 + 24*i, length, 0, sector, 0)


class EmulatorSetupTest(unittest.TestCase):
    def test_setup_is_limited_to_the_expected_virtual_product(self):
        responses = ["1", boot_virtual.NAME + "\nOK", "1", "KOGG-OS Virtual Phone", "x86_64",
                     "KOGG-OS 0.1-dev\nAOSP 16 emulator x86_64", "", "", "", boot_virtual.APP]
        process = Mock()
        process.poll.return_value = None
        for bad in [1, 2, 3, 4, 5, None]:
            answers = responses.copy()
            if bad is not None:
                answers[bad] = "other"
                if bad == 2:
                    answers.insert(3, "0")
            with patch("boot_virtual.subprocess.run", side_effect=[Mock(stdout=s) for s in answers]) as run:
                if bad is not None:
                    with self.assertRaises(ValueError):
                        boot_virtual.setup_dual("adb", process, {})
                else:
                    boot_virtual.setup_dual("adb", process, {})
                calls = [c.args[0] for c in run.call_args_list]
                self.assertTrue(all(a[:3] == ["adb", "-s", "emulator-5580"] for a in calls))
                writes = [a for a in calls if "set-home-activity" in a or "put" in a]
                self.assertEqual(len(writes), 0 if bad is not None else 2)


class BundleTest(unittest.TestCase):
    def setUp(self):
        scratch = TemporaryDirectory(dir=Path(__file__).resolve().parent)
        self.addCleanup(scratch.cleanup)
        self.enterContext(redirect_stdout(io.StringIO()))
        self.root = Path(scratch.name)
        self.base = self.root / "base.img"
        self.built = self.root / "built.img"
        self.params = self.root / delta.PARAMS
        self.sdk, self.out = self.root / "sdk.zip", self.root / "local.zip"
        self.directory = self.root / "delta"
        # Move a non-repeating vendor extent across a chunk boundary. The
        # source and target overlap, just like the real emulator layout.
        source = 3 * delta.CHUNK - 6 * delta.BLOCK
        self.target = source + 3 * delta.BLOCK
        vendor = b"".join(bytes([i + 16]) * delta.BLOCK for i in range(8))
        self.enterContext(patch.object(delta, "VENDOR_OFFSET", source))
        self.enterContext(patch.object(delta, "VENDOR_SIZE", len(vendor)))
        data = bytearray(b"X" * (self.target + len(vendor) + delta.BLOCK))
        logical_table(data, source)
        data[source:source + len(vendor)] = vendor
        self.base.write_bytes(data)
        self.enterContext(patch.object(delta, "BASE", delta.digest(self.base)))
        logical_table(data, self.target)
        data[source:self.target] = bytes(self.target - source)
        data[self.target:self.target + len(vendor)] = vendor
        data[0] = 0
        data[delta.CHUNK - 1:delta.CHUNK + 2] = b"ABC"
        data[-delta.BLOCK:] = bytes(delta.BLOCK)
        self.built.write_bytes(data)
        self.params.write_bytes(b'example: "test"\n')
        self.sdk_zip(self.base.read_bytes())

    def sdk_zip(self, original):
        with ZipFile(self.sdk, "w", compression=ZIP_DEFLATED) as source:
            source.writestr("x86_64/", b"")
            source.writestr("x86_64/other/data", b"unchanged")
            source.writestr(assemble.SYSTEM, original)
            source.writestr(assemble.PARAMS, b'example: "original"\n')

    def pack(self):
        pack.pack(self.base, self.built, self.params, self.directory)

    def assemble(self):
        assemble.assemble(self.sdk, self.directory, self.out)

    def test_roundtrip_preserves_members(self):
        self.pack()
        meta = delta.read_manifest(self.directory)
        self.assertEqual(meta["changed_blocks"], 5)
        self.assertEqual(meta["vendor_copy"]["target"], self.target)
        self.assertEqual(meta["target_sha256"], delta.digest(self.built))
        data = gzip.decompress((self.directory / delta.PATCH).read_bytes())
        self.assertNotIn(b"X" * 4, data)
        for i in range(8):
            self.assertNotIn(bytes([i + 16]) * 8, data)
        for index in range(0, len(data), delta.INDEX.size + 2 * delta.BLOCK):
            offset = delta.INDEX.unpack_from(data, index)[0] * delta.BLOCK
            self.assertFalse(self.target <= offset < self.target + delta.VENDOR_SIZE)
        self.assemble()
        proof = verify_archive.verify(self.sdk, self.directory, self.out)
        self.assertEqual(proof["system_sha256"], delta.digest(self.built))
        self.assertEqual(proof["logical_partitions"]["vendor"], [self.target, delta.VENDOR_SIZE])
        with ZipFile(self.out) as result, ZipFile(self.sdk) as source:
            self.assertEqual(result.namelist(), source.namelist())
            self.assertEqual(result.read(assemble.SYSTEM), self.built.read_bytes())
            self.assertEqual(result.read(assemble.PARAMS), self.params.read_bytes())
            self.assertEqual(result.read("x86_64/other/data"), b"unchanged")
            self.assertTrue(all(i.compress_type == ZIP_DEFLATED for i in result.infolist()))
            self.assertIsNone(result.testzip())

    def test_refuse_changed_vendor_and_forbidden_records(self):
        with self.built.open("r+b") as result:
            result.seek(self.target + delta.VENDOR_SIZE - 1)
            result.write(b"Z")
        with self.assertRaisesRegex(ValueError, "vendor partition"):
            self.pack()
        self.assertEqual(list(self.directory.iterdir()), [])
        with self.built.open("r+b") as result:
            result.seek(self.target + delta.VENDOR_SIZE - 1)
            result.write(bytes([23]))
        self.pack()
        meta = delta.read_manifest(self.directory)
        payload = delta.INDEX.pack(self.target // delta.BLOCK)
        with self.base.open("rb") as old, self.assertRaisesRegex(ValueError, "vendor partition"):
            delta.apply_delta(old, io.BytesIO(), io.BytesIO(gzip.compress(payload)), meta)

    def test_deterministic_and_no_overwrite(self):
        self.pack()
        first = self.directory
        with self.assertRaises(ValueError):
            self.pack()
        self.directory = self.root / "second"
        self.pack()
        for p in first.iterdir():
            self.assertEqual(p.read_bytes(), (self.directory / p.name).read_bytes())
        self.out.write_bytes(b"preserve me")
        with self.assertRaises(FileExistsError):
            self.assemble()
        self.assertEqual(self.out.read_bytes(), b"preserve me")

    def test_reject_bad_base_on_pack_or_apply(self):
        disk = bytearray(self.base.read_bytes())
        disk[delta.BLOCK] = 1
        self.sdk_zip(disk)
        self.pack()
        with self.assertRaisesRegex(ValueError, "base disk SHA-256"):
            self.assemble()
        self.assertFalse(self.out.exists())
        self.directory = self.root / "error"
        self.base.write_bytes(disk)
        with self.assertRaisesRegex(ValueError, "base disk SHA-256"):
            self.pack()
        self.assertEqual(list(self.directory.iterdir()), [])

    def test_corruption_and_incomplete_output_cleanup(self):
        self.pack()
        for name in (delta.PARAMS, delta.PATCH):
            file = self.directory / name
            good = file.read_bytes()
            file.write_bytes(good[:-1])
            with self.assertRaises(ValueError):
                self.assemble()
            self.assertFalse(self.out.exists())
            file.write_bytes(good)
        meta = delta.read_manifest(self.directory)
        meta["target_sha256"] = "f" * 64
        (self.directory / delta.MANIFEST).write_text(json.dumps(meta), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "Rebuilt system.img"):
            self.assemble()
        self.assertFalse(self.out.exists())

    def test_verify_requires_original_base(self):
        self.pack()
        self.assemble()
        self.sdk_zip(self.built.read_bytes())
        with self.assertRaisesRegex(ValueError, "original SDK"):
            verify_archive.verify(self.sdk, self.directory, self.out)

    def test_incomplete_extraction_and_second_launch(self):
        self.pack()
        self.assemble()
        profile = self.root / "avd"
        with patch("boot_virtual.shutil.disk_usage") as usage:
            usage.return_value.free = 10 * 1024**3
            with self.assertRaises((OSError, ValueError)):
                boot_virtual.boot(self.out, self.directory, profile, None, True)
            self.assertFalse((profile / "images").exists())
            with ZipFile(self.out, "a") as z:
                for name in ("kernel-ranchu", "ramdisk.img", "vendor.img", "build.prop", "source.properties"):
                    z.writestr("x86_64/" + name, b"test")
            for _ in range(2):
                boot_virtual.boot(self.out, self.directory, profile, None, True)
            (profile / "images/x86_64/vendor.img").unlink()
            with self.assertRaises((OSError, ValueError)):
                boot_virtual.boot(self.out, self.directory, profile, None, True)

    def test_reject_unsafe_archive_and_unaligned_disk(self):
        self.pack()
        with ZipFile(self.sdk, "a") as source:
            source.writestr("x86_64/../wrong", b"unexpected")
        with self.assertRaises(ValueError):
            self.assemble()
        self.assertFalse(self.out.exists())
        self.built.write_bytes(b"short")
        with self.assertRaisesRegex(ValueError, "aligned"):
            self.pack()


if __name__ == "__main__":
    unittest.main()
