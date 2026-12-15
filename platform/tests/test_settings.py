"""Check the product-only Settings entry.

Set KOGG_MERGED_MANIFEST to Soong's uncompiled manifest_merger/AndroidManifest.xml
to check the merge result in addition to the source manifests.
"""

import os
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET


PLATFORM = Path(__file__).resolve().parents[1]
BASE = PLATFORM.parent / "app" / "AndroidManifest.xml"
EXTRA = PLATFORM / "settings" / "SettingsManifest.xml"
ANDROID = "{http://schemas.android.com/apk/res/android}"
PACKAGE = "dev.rearclock.play20c"
DISCOVERY = "com.android.settings.action.EXTRA_SETTINGS"


def component(node):
    name = node.get(ANDROID + "name")
    return PACKAGE + name if name.startswith(".") else name


class SettingsEntryTest(unittest.TestCase):
    def main_activity(self, manifest):
        self.assertEqual(manifest.get("package"), PACKAGE)
        matches = [a for a in manifest.findall("application/activity")
                   if component(a) == PACKAGE + ".MainActivity"]
        self.assertEqual(len(matches), 1)
        self.assertEqual(matches[0].get(ANDROID + "exported"), "true")
        return matches[0]

    def check_settings(self, manifest):
        # Android 16 SettingsLib queries EXTRA_SETTINGS once setup is complete.
        recipients = [
            a for a in manifest.findall("application/activity")
            if a.find(f"intent-filter/action[@{ANDROID}name='{DISCOVERY}']") is not None
        ]
        target = self.main_activity(manifest)
        self.assertEqual(recipients, [target])
        meta = {m.get(ANDROID + "name"): m.get(ANDROID + "value")
                for m in target.findall("meta-data")}
        for key, value in {
            "category": "com.android.settings.category.ia.display",
            "group_key": "category_other",
            "keyhint": "kogg_mini_screen",
            "profile": "primary_profile_only",
            "intent.action": DISCOVERY,
            "title": "Mini screen",
        }.items():
            self.assertEqual(meta["com.android.settings." + key], value)

    def test_extension_only_adds_settings_to_existing_activity(self):
        base, extra = (ET.parse(path).getroot() for path in (BASE, EXTRA))
        self.main_activity(base)
        self.assertFalse(any(a.get(ANDROID + "name") == DISCOVERY for a in base.iter("action")))
        self.assertEqual(extra.find("uses-sdk").attrib, base.find("uses-sdk").attrib)
        self.assertCountEqual([n.tag for n in extra], ["uses-sdk", "application"])
        self.assertEqual([n.tag for n in extra.find("application")], ["activity"])
        self.check_settings(extra)

    @unittest.skipUnless(os.getenv("KOGG_MERGED_MANIFEST"), "No product merge artifact supplied")
    def test_product_result_preserves_launcher_and_permissions(self):
        base = ET.parse(BASE).getroot()
        result = ET.parse(os.environ["KOGG_MERGED_MANIFEST"]).getroot()
        self.check_settings(result)
        main = self.main_activity(result)
        self.assertTrue(any(
            f.find(f"action[@{ANDROID}name='android.intent.action.MAIN']") is not None and
            f.find(f"category[@{ANDROID}name='android.intent.category.LAUNCHER']") is not None
            for f in main.findall("intent-filter")
        ))

        def permissions(root):
            return sorted((n.tag, n.get(ANDROID + "name")) for n in root
                          if n.tag.startswith("uses-permission"))

        self.assertEqual(permissions(result), permissions(base))


if __name__ == "__main__":
    unittest.main()
