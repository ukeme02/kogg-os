"""Host-only checks for the opt-in Android resource-link tool."""

import hashlib
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import verify_resource_link as link
import verify_upstream as upstream


DUMP = """Binary APK
  type dimen id=01 entryCount=1
    resource 0x7f010000 dimen/qs_corner_radius
      () 22.000000dp
  type string id=02 entryCount=1
    resource 0x7f020000 string/quick_settings_tiles_default
      () "internet,bt,custom(dev.test/.Tile),flashlight"
"""
EXPECTED = {"dimen/qs_corner_radius": "22dp",
            "string/quick_settings_tiles_default": "internet,bt,custom(dev.test/.Tile),flashlight"}


class ResourceLinkTest(unittest.TestCase):
    def test_linked_defaults(self):
        link.check_linked(DUMP, EXPECTED)

    def test_incorrect_linked_output(self):
        for dump in (DUMP.replace("22.000000dp", "28dp"), DUMP.replace("dp", "px"),
                     DUMP.replace(",flashlight", ""), DUMP.replace("dimen/", "string/"),
                     DUMP.replace("()", "(land)"), DUMP + DUMP):
            with self.subTest(table=dump), self.assertRaises(ValueError):
                link.check_linked(dump, EXPECTED)

    def test_preserve_source_declarations(self):
        with TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "config.xml").write_text(
                '<resources><string name="unrelated">ignored</string>'
                '<string name="config_bodyFontFamily" translatable="false">@string/original</string>'
                '</resources>', encoding="utf-8")
            base = link.select_base(root, link.stage.FRAMEWORK)
            self.assertEqual(len(base), 1)
            self.assertEqual(base[0].get("translatable"), "false")
            self.assertEqual(base[0].text, "@string/original")

    def test_local_inputs_require_same_digest(self):
        with TemporaryDirectory() as temp, patch.object(upstream, "get_source") as remote:
            root = Path(temp)
            dest = root / "output"
            source = root / "input.xml"
            source.write_bytes(b"original")
            with patch.object(upstream, "INPUTS", {source.name: hashlib.sha256(b"original").hexdigest()}):
                upstream.copy_inputs(dest, root)
                source.write_bytes(b"changed")
                with self.assertRaisesRegex(ValueError, "Unexpected upstream"):
                    upstream.copy_inputs(dest, root)
                self.assertEqual((dest / source.name).read_bytes(), b"original")
            remote.assert_not_called()


if __name__ == "__main__":
    unittest.main()
