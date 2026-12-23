"""Offline rejection tests for the Android 17 upgrade."""
from pathlib import Path
import sys
import types
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import product
import release17


class ReleaseTests(unittest.TestCase):
    def setUp(self):
        self.props = ("ro.build.version.sdk=37\nro.build.version.release=17\n"
                      "ro.build.version.security_patch=2026-12-05\nro.build.id=CP4A.261205.010\n")
        self.avb = types.SimpleNamespace(AvbPropertyDescriptor=types.SimpleNamespace)
        self.fields = {"os_version": "17", "security_patch": "2026-12-05",
                       "fingerprint": "generic/unknown:17/CP4A.261205.010/test"}

    def check(self):
        return product.check_descriptors(self.avb, [
            types.SimpleNamespace(key="com.android.build.system." + key, value=value.encode())
            for key, value in self.fields.items()])

    def test_release_matches_upstream(self):
        self.assertEqual(product.SPL, release17.PATCH)
        self.assertEqual(product.BUILD_ID, release17.BUILD_ID)
        product.check_release(self.props)
        self.assertEqual(len(self.check()), 3)

    def test_reject_earlier_or_ambiguous_system(self):
        for version in ("2025-06-05", "2026-10-05", "2026-12-01"):
            with self.assertRaises(ValueError):
                product.check_release(self.props.replace(product.SPL, version))
        with self.assertRaises(ValueError):
            product.check_release(self.props + self.props)
        with self.assertRaises(ValueError):
            product.check_release(self.props.replace("sdk=37", "sdk=36"))

    def test_reject_missing_or_different_signed_properties(self):
        for key in list(self.fields):
            value = self.fields.pop(key)
            with self.assertRaises(ValueError):
                self.check()
            self.fields[key] = "2026-10-05"
            with self.assertRaises(ValueError):
                self.check()
            self.fields[key] = value
