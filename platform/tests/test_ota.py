import base64
import hashlib
import io
from pathlib import Path
import sys
import unittest
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import check_ota


def fixture(device="vsoc_x86_64_only", product="kogg_cf_x86_64_only_phone", extra="",
            content=b"CrAUtest", digest=None, another=""):
    data = io.BytesIO()
    with ZipFile(data, "w") as archive:
        archive.writestr("META-INF/com/android/metadata",
                         f"pre-device={device}\nota-type=AB\npost-build=KOGG/{product}/{device}:16/test{another}\n{extra}")
        archive.writestr("payload.bin", content)
        actual = base64.b64encode(hashlib.sha256(content).digest()).decode("ascii")
        archive.writestr("payload_properties.txt",
                         f"FILE_SIZE={len(content)}\nFILE_HASH={digest or actual}\n")
    data.seek(0)
    return data


class OtaTest(unittest.TestCase):
    def test_valid_structure(self):
        self.assertEqual(check_ota.check(fixture()), hashlib.sha256(b"CrAUtest").hexdigest())

    def test_reject_unsafe_metadata(self):
        for args in [dict(device="other"), dict(product="other"), dict(extra="ota-wipe=yes"),
                     dict(extra="ota-downgrade=yes"), dict(extra="pre-device=second"),
                     dict(another="|other/product/device:16/test")]:
            with self.subTest(case=args), self.assertRaises(ValueError):
                check_ota.check(fixture(**args))

    def test_reject_corrupt_payload(self):
        for args in [dict(content=b"invalid"), dict(digest="wrong")]:
            with self.subTest(case=args), self.assertRaises(ValueError):
                check_ota.check(fixture(**args))


if __name__ == "__main__":
    unittest.main()
