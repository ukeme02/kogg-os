"""Exercise product staging with small, synthetic upstream files. No adb required."""

from pathlib import Path
import sys
import tempfile
import unittest
from xml.etree import ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import stage


class StageTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.manifest = self.write(".repo/manifests/default.xml",
            f'<manifest><default revision="refs/tags/{stage.TAG}"/></manifest>')
        self.base = self.write(stage.BASE,
            "PRODUCT_NAME := aosp_cf_x86_64_only_phone\nPRODUCT_DEVICE := vsoc_x86_64_only\n")
        self.config = self.write(stage.SYSTEMUI / "config.xml",
            '<resources><string name="quick_settings_tiles_default">'
            'internet,bt,flashlight,custom(com.example/.Keep)</string>'
            '<string name="quick_settings_tiles_new_default">internet,bt,dnd</string></resources>')
        for folder, key in ((stage.FRAMEWORK, "config.xml"), (stage.SYSTEMUI, "dimens.xml")):
            example = stage.HERE / "product/overlay" / folder / "kogg.xml"
            self.write(folder / key, example.read_text(encoding="utf-8"))

    def write(self, path, content):
        p = self.root / path
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(content, encoding="utf-8")
        return p

    def test_dry_run_apply_and_repeat(self):
        expected, count = stage.stage(self.root)
        self.assertEqual(expected, count)
        self.assertFalse((self.root / stage.PRODUCT).exists())
        self.assertFalse((self.root / stage.HOME).exists())
        before = self.config.read_bytes()
        self.assertEqual(stage.stage(self.root, True), (expected, count))
        self.assertEqual(stage.stage(self.root, True), (expected, 0))
        self.assertEqual(before, self.config.read_bytes())
        app = self.root / stage.HOME
        for file in ("Android.bp", "AndroidManifest.xml", "SettingsManifest.xml", "assets/OFL.txt",
                     "assets/nunito_sans.ttf", "src/dev/rearclock/play20c/HomeActivity.java"):
            self.assertTrue((app / file).is_file(), file)
        self.assertFalse(any(p.suffix in (".apk", ".gradle", ".p12", ".jks") for p in app.rglob("*")))

    def test_both_layouts_retain_upstream_tiles(self):
        data = ET.fromstring(stage.tiles_xml(self.config))
        self.assertEqual([n.get("name") for n in data], list(stage.TILES))
        for row, orig in zip(data, ET.parse(self.config).getroot()):
            specs = row.text.split(",")
            self.assertEqual(specs[2:4], stage.CUSTOM)
            self.assertEqual(specs[:2] + specs[4:], orig.text.split(","))

    def test_services_match_manifest_and_are_protected(self):
        m = ET.parse(stage.APP / "AndroidManifest.xml")
        a = "{http://schemas.android.com/apk/res/android}"
        declared = {f"custom({m.getroot().get('package')}/{s.get(a+'name')})"
                    for s in m.findall("application/service")
                    if s.get(a+"permission") == "android.permission.BIND_QUICK_SETTINGS_TILE"
                    and s.get(a+"exported") == "true"}
        # Inbox remains available via Edit without displacing another default tile.
        inbox = f"custom({stage.PACKAGE}/.InboxTile)"
        self.assertNotIn(inbox, stage.CUSTOM)
        self.assertEqual(declared, set(stage.CUSTOM) | {inbox})

    def test_reject_wrong_tag_or_board(self):
        for path in (self.manifest, self.base):
            orig = path.read_bytes()
            path.write_bytes(b"<other/>")
            with self.assertRaises(ValueError):
                stage.stage(self.root, True)
            path.write_bytes(orig)
        self.assertFalse((self.root / stage.PRODUCT).exists())

    def test_reject_conflicting_file_before_staging(self):
        path = self.write(stage.PRODUCT / "AndroidProducts.mk", "# local work")
        with self.assertRaisesRegex(ValueError, "overwrite"):
            stage.stage(self.root, True)
        self.assertEqual(path.read_text(), "# local work")
        self.assertFalse((self.root / stage.HOME).exists())

    def test_missing_or_changed_resource_fails_closed(self):
        for key in (self.config, self.root / stage.FRAMEWORK / "config.xml"):
            original = key.read_bytes()
            key.write_bytes(b"<resources/>")
            with self.assertRaises(ValueError):
                stage.stage(self.root, True)
            key.write_bytes(original)
        self.assertFalse((self.root / stage.PRODUCT).exists())

    def test_font_weights_and_names(self):
        config = ET.parse(stage.HERE / "product/fonts_customization.xml")
        names = {n.get("name") for n in config.getroot()}
        framework = ET.parse(stage.HERE / "product/overlay" / stage.FRAMEWORK / "kogg.xml")
        self.assertEqual(names, {item.text for item in framework.getroot()})
        self.assertEqual(config.find("alias").get("to"), config.find("family").get("name"))
        fonts = config.findall("family/font")
        self.assertEqual({f.get("weight") for f in fonts}, {"400", "500", "700"})
        for font in fonts:
            axes = {axis.get("tag"): axis.get("stylevalue") for axis in font}
            self.assertEqual(axes, {"wght": font.get("weight"), "wdth": "125", "opsz": "12"})


if __name__ == "__main__":
    unittest.main()
