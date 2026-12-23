"""Synthetic VINTF fixtures. No phone, downloaded image or network required."""

from contextlib import redirect_stdout, redirect_stderr
import importlib.util
from io import StringIO
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest


spec = importlib.util.spec_from_file_location("compat", Path(__file__).with_name("compat.py"))
compat = importlib.util.module_from_spec(spec)
spec.loader.exec_module(compat)

DEVICE = """<manifest type="device" target-level="7">
  <hal format="hidl"><name>android.hardware.sample</name>
    <fqname>@2.3::ISample/test/42</fqname>
  </hal>
  <hal format="aidl"><name>android.hardware.clock</name>
    <fqname>IClock/default</fqname>
    <interface><name>IClock</name><instance>default</instance></interface>
  </hal>
  <hal format="aidl"><name>vendor.private.example</name><version>3</version>
    <fqname>IControl/local</fqname>
  </hal>
  <hal format="aidl" override="true"><name>vendor.private.removed</name></hal>
</manifest>"""

MATRIX = """<compatibility-matrix type="framework" level="7">
  <hal format="hidl"><name>android.hardware.sample</name><version>2.2-3</version>
    <interface><name>ISample</name><regex-instance>[^/]+/[0-9]+</regex-instance></interface>
  </hal>
  <hal format="aidl"><name>android.hardware.clock</name>
    <interface><name>IClock</name><instance>default</instance></interface>
  </hal>
</compatibility-matrix>"""


class StructuralTests(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.device = self.root / "device.xml"
        self.stock = self.root / "baseline.xml"
        self.matrix = self.root / "compatibility_matrix.7.xml"
        self.device.write_text(DEVICE, encoding="utf-8")
        self.stock.write_text(MATRIX, encoding="utf-8")

    def run_check(self, contents, expected):
        self.matrix.write_text(contents, encoding="utf-8")
        stdout, stderr = StringIO(), StringIO()
        with redirect_stdout(stdout), redirect_stderr(stderr):
            status = compat.main(["--device", str(self.device), "--matrix", str(self.root),
                                  "--baseline", str(self.stock), "--json"])
        self.assertEqual(status, expected, stderr.getvalue())
        output = stdout.getvalue() + stderr.getvalue()
        self.assertNotIn("vendor.private", output)
        self.assertNotIn(str(self.root), output)
        return json.loads(output)

    def test_regex_default_aidl_version_and_deduplication(self):
        data = self.run_check(MATRIX, 0)
        self.assertEqual(data["matched_instances"], 2)
        self.assertEqual(data["device_instances"], 3)
        self.assertEqual(data["matrix_declarations"], 3)
        self.assertEqual(data["skipped_device_blocks"], 1)
        self.assertEqual(data["unmatched_android_instances"], 0)
        self.assertEqual(data["unmatched_other_instances"], 1)
        self.assertEqual(data["lost_matches"], 0)

    def test_equal_total_can_mask_a_lost_match(self):
        changed = MATRIX.replace("2.2-3", "2.2").replace(
            "</compatibility-matrix>", """
              <hal format="aidl"><name>vendor.private.example</name><version>2-3</version>
                <interface><name>IControl</name><instance>local</instance></interface>
              </hal></compatibility-matrix>""")
        data = self.run_check(changed, 1)
        self.assertEqual(data["matched_instances"], data["baseline_matches"])
        self.assertEqual(data["lost_matches"], 1)
        self.assertEqual(data["gained_matches"], 1)

    def test_wrong_level_and_missing_matrix(self):
        with self.assertRaisesRegex(ValueError, "Missing framework matrix"):
            compat.compare(self.device, self.root)
        self.assertIn("FCM level 7", self.run_check(MATRIX.replace('level="7"', 'level="8"'), 2)["error"])

    def test_invalid_inputs_do_not_pass(self):
        for invalid in (MATRIX.replace("2.2-3", "2.4-1"), MATRIX.replace("[^/]+", "("),
                        MATRIX.replace("framework", "device"), DEVICE, "", "<broken>"):
            with self.subTest(invalid=invalid):
                self.assertIn("error", self.run_check(invalid, 2))

    def test_manifest_legacy_interface_and_literal_instance(self):
        self.device.write_text(DEVICE.replace("<fqname>@2.3::ISample/test/42</fqname>",
            "<version>2.3</version><interface><name>ISample</name>"
            "<instance>test/42</instance></interface>"), encoding="utf-8")
        matrix = MATRIX.replace("regex-instance", "instance").replace("[^/]+/[0-9]+", "test/42")
        self.assertEqual(self.run_check(matrix, 0)["matched_instances"], 2)
        self.assertEqual(self.run_check(matrix.replace("test/42", "test/4."), 1)["lost_matches"], 1)


if __name__ == "__main__":
    unittest.main()
