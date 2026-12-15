"""Check the product-only Settings entries and the app's listener link.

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
NOTIFICATIONS = PACKAGE + ".NOTIFICATION_SETTINGS"
LISTENER = "android.service.notification.action.SETTINGS_HOME"


def component(node, attr="name"):
    name = node.get(ANDROID + attr)
    return PACKAGE + name if name.startswith(".") else name


def handles(node, action, default=False):
    for f in node.findall("intent-filter"):
        if f.find(f"action[@{ANDROID}name='{action}']") is None:
            continue
        if not default or f.find(f"category[@{ANDROID}name='android.intent.category.DEFAULT']") is not None:
            return True
    return False


class SettingsEntryTest(unittest.TestCase):
    def main_activity(self, manifest):
        self.assertEqual(manifest.get("package"), PACKAGE)
        matches = [a for a in manifest.findall("application/activity")
                   if component(a) == PACKAGE + ".MainActivity"]
        self.assertEqual(len(matches), 1)
        self.assertEqual(matches[0].get(ANDROID + "exported"), "true")
        return matches[0]

    def check_metadata(self, target, category, group, hint, action, title):
        meta = {m.get(ANDROID + "name"): m.get(ANDROID + "value")
                for m in target.findall("meta-data")}
        for key, value in {
            "category": "com.android.settings.category.ia." + category,
            "group_key": group,
            "keyhint": hint,
            "profile": "primary_profile_only",
            "intent.action": action,
            "title": title,
        }.items():
            self.assertEqual(meta["com.android.settings." + key], value)

    def check_settings(self, manifest):
        # SettingsLib caches each dashboard entry by its unique component name.
        app = manifest.find("application")
        target = self.main_activity(manifest)
        aliases = app.findall("activity-alias")
        self.assertEqual(len(aliases), 1)
        alias = aliases[0]
        self.assertEqual(component(alias), PACKAGE + ".MiniAlertSettings")
        self.assertEqual(component(alias, "targetActivity"), component(target))
        self.assertEqual(alias.get(ANDROID + "exported"), "true")
        self.assertLess(list(app).index(target), list(app).index(alias))
        self.assertCountEqual([a for a in app if handles(a, DISCOVERY)], [target, alias])
        self.assertTrue(handles(alias, NOTIFICATIONS, default=True))
        self.assertFalse(handles(alias, "android.intent.action.MAIN"))
        self.assertFalse(handles(alias, LISTENER))
        self.check_metadata(target, "display", "category_other", "kogg_mini_screen",
                            DISCOVERY, "Mini screen")
        self.check_metadata(alias, "notifications", "configure_notifications_lock",
                            "kogg_mini_alerts", NOTIFICATIONS, "Mini screen alerts")

    def test_regular_listener_link_works_without_product_shortcut(self):
        base = ET.parse(BASE).getroot()
        target = self.main_activity(base)
        self.assertTrue(handles(target, LISTENER, default=True))
        self.assertFalse(any(handles(a, NOTIFICATIONS) for a in base.find("application")))

    def test_extension_only_adds_settings_to_existing_activity(self):
        base, extra = (ET.parse(path).getroot() for path in (BASE, EXTRA))
        self.main_activity(base)
        self.assertFalse(any(a.get(ANDROID + "name") == DISCOVERY for a in base.iter("action")))
        self.assertEqual(extra.find("uses-sdk").attrib, base.find("uses-sdk").attrib)
        self.assertCountEqual([n.tag for n in extra], ["uses-sdk", "application"])
        self.assertEqual([n.tag for n in extra.find("application")], ["activity", "activity-alias"])
        self.check_settings(extra)

    @unittest.skipUnless(os.getenv("KOGG_MERGED_MANIFEST"), "No product merge artifact supplied")
    def test_product_result_preserves_launcher_and_permissions(self):
        base = ET.parse(BASE).getroot()
        result = ET.parse(os.environ["KOGG_MERGED_MANIFEST"]).getroot()
        self.check_settings(result)
        main = self.main_activity(result)
        self.assertTrue(handles(main, LISTENER, default=True))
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
