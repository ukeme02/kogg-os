"""Guest verification tests. Every subprocess call is intercepted before running."""

import contextlib
import importlib.util
import io
from pathlib import Path
import subprocess
import unittest
from unittest.mock import patch


source = Path(__file__).resolve().parents[1] / "verify_virtual.py"
spec = importlib.util.spec_from_file_location("verify_virtual", source)
v = importlib.util.module_from_spec(spec)
spec.loader.exec_module(v)

SERIAL = "localhost:6520"
STOCK_HOME = "com.android.launcher3/.uioverrides.QuickstepLauncher"
TILES = ("internet,custom(dev.rearclock.play20c/.PanelTile),"
         "custom(dev.rearclock.play20c/dev.rearclock.play20c.RearTile)")
PANEL = ('Display id 2: DisplayInfo{"Virtual", displayId 2, FLAG_PRESENTATION, '
         'real 296 x 240, mode 5, supportedModes [{id=5, parentModeId=-1, '
         'flags=0, width=296, height=240, fps=60.0}]}')


class GuestTests(unittest.TestCase):
    def setUp(self):
        self.answers = {
            "getprop ro.product.name": "kogg_cf_x86_64_only_phone",
            "getprop ro.product.device": "vsoc_x86_64_only",
            "getprop ro.hardware": "cutf_cvm",
            "getprop ro.hardware.virtual_device": "1",
            "getprop sys.boot_completed": "1",
            "cmd package path": "package:/product/app/KoggHome/KoggHome.apk",
            "cmd package query-activities --components --user 0 -a com.android.settings.action.EXTRA_SETTINGS":
                v.APP + "/.MainActivity\n" + v.APP + "/.MiniAlertSettings",
            "cmd package resolve-activity --components --user 0 -a android.service.notification.action.SETTINGS_HOME":
                v.APP + "/.MainActivity",
            f"cmd package resolve-activity --components --user 0 -a {v.APP}.NOTIFICATION_SETTINGS":
                v.APP + "/.MiniAlertSettings",
            "cmd package query-activities": STOCK_HOME + "\n" + v.HOME,
            "cmd overlay lookup --user 0 android android:string/config_bodyFontFamily": "kogg-nunito-expanded",
            "cmd overlay lookup --user 0 android android:string/config_headlineFontFamily": "kogg-nunito-expanded",
            "cmd overlay lookup --user 0 com.android.systemui": TILES,
            "cmd overlay lookup": "com.android.launcher3/com.android.quickstep.RecentsActivity",
            "cmd package query-services": "com.android.launcher3/com.android.quickstep.TouchInteractionService",
            "settings --user 0 get secure sysui_qs_tiles": TILES,
            "cmd display get-displays": PANEL,
            "cmd package resolve-activity": STOCK_HOME,
        }
        self.writes = []
        self.switch = True
        self.output = io.StringIO()
        fake = patch.object(v.subprocess, "run", side_effect=self.fake_adb)
        self.run_adb = fake.start()
        self.addCleanup(fake.stop)

    def fake_adb(self, argv, **options):
        self.assertEqual(argv[:4], ["fake-adb", "-s", SERIAL, "shell"])
        self.assertTrue(options["check"])
        self.assertGreater(options["timeout"], 0)
        self.assertFalse(options.get("shell", False))
        command = " ".join(argv[4:])
        if "set-home-activity" in command:
            self.writes.append(command)
            for key, value in v.GUEST.items():
                self.assertIn(f'[ "$(getprop {key})" = "{value}" ] && ', command)
            self.assertTrue(command.endswith("cmd package set-home-activity --user 0 " + v.HOME))
            if self.switch:
                self.answers["cmd package resolve-activity"] = v.HOME
            answer = "Success"
        else:
            answer = next(value for prefix, value in self.answers.items()
                          if command == prefix or command.startswith(prefix + " "))
        return subprocess.CompletedProcess(argv, 0, stdout=answer + "\r\n")

    def invoke(self, *args):
        with contextlib.redirect_stdout(self.output), contextlib.redirect_stderr(self.output):
            return v.main(["--adb", "fake-adb", "--serial", SERIAL, *args])

    def test_read_only_by_default(self):
        self.assertEqual(self.invoke(), 0)
        self.assertFalse(self.writes)
        self.assertIn(STOCK_HOME, self.output.getvalue())
        self.assertIn("Display 2", self.output.getvalue())

    def test_wrong_or_unbooted_target_stops_before_any_other_probe(self):
        for key in v.GUEST:
            with self.subTest(key=key), patch.dict(self.answers, {"getprop " + key: "wrong"}):
                self.assertEqual(self.invoke("--select-home"), 1)
                self.assertTrue(all(c.args[0][4] == "getprop" for c in self.run_adb.call_args_list))
        self.assertFalse(self.writes)

    def test_serial_is_required_and_flags_cannot_be_abbreviated(self):
        for args in ([], ["--serial", SERIAL, "--select"]):
            with contextlib.redirect_stderr(self.output), self.assertRaises(SystemExit):
                v.main(args)
        with self.assertRaises(v.CheckFailed):
            v.verify("fake-adb", "   ", True)
        self.run_adb.assert_not_called()

    def test_failed_checks_block_home_selection(self):
        for key, value in [
            ("cmd package path", "package:/data/app/KoggHome/base.apk"),
            ("cmd package query-activities", STOCK_HOME),
            ("cmd package query-activities", v.HOME),
            ("cmd package query-services", "No services found"),
            ("cmd overlay lookup", "other/.RecentsActivity"),
            ("settings --user 0 get secure sysui_qs_tiles", TILES.replace(".RearTile", ".RearTile2")),
            ("cmd package resolve-activity", "No activity found"),
        ]:
            with self.subTest(key=key), patch.dict(self.answers, {key: value}):
                self.assertEqual(self.invoke("--select-home"), 1)
                self.assertFalse(self.writes)

    def test_missing_product_features_block_home_change(self):
        for key in self.answers:
            if "EXTRA_SETTINGS" in key or "FontFamily" in key or "com.android.systemui" in key:
                with self.subTest(query=key), patch.dict(self.answers, {key: "null"}):
                    self.assertEqual(self.invoke("--select-home"), 1)
                    self.assertFalse(self.writes)

    def test_missing_alert_settings_links_block_home_change(self):
        for key in self.answers:
            if key.endswith(("EXTRA_SETTINGS", "NOTIFICATION_SETTINGS", "SETTINGS_HOME")):
                missing = v.APP + "/.MainActivity" if key.endswith("EXTRA_SETTINGS") else "No activity found"
                with self.subTest(query=key), patch.dict(self.answers, {key: missing}):
                    self.assertEqual(self.invoke("--select-home"), 1)
                    self.assertFalse(self.writes)

    def test_unpopulated_tiles_and_missing_display_are_reported(self):
        self.answers["settings --user 0 get secure sysui_qs_tiles"] = "null"
        self.answers["cmd display get-displays"] = "Displays:"
        self.assertEqual(self.invoke(), 0)
        self.assertIn("SKIP", self.output.getvalue())
        self.assertIn("No public secondary", self.output.getvalue())

    def test_private_primary_and_inactive_modes_do_not_count(self):
        for text in (PANEL.replace("id 2:", "id 0:"), PANEL.replace("mode 5", "mode 3"),
                     PANEL.replace("FLAG_PRESENTATION", "FLAG_PRIVATE, FLAG_PRESENTATION"),
                     PANEL.replace("FLAG_PRESENTATION", "FLAG_SECURE")):
            self.assertIn("No public secondary", v.display_report(text))

    def test_explicit_selection_is_checked_and_idempotent(self):
        self.assertEqual(self.invoke("--select-home"), 0)
        self.assertEqual(self.invoke("--select-home"), 0)
        self.assertEqual(len(self.writes), 1)

    def test_unverified_change_fails(self):
        self.switch = False
        self.assertEqual(self.invoke("--select-home"), 1)
        self.assertEqual(len(self.writes), 1)

    def test_adb_failure_is_closed(self):
        self.run_adb.side_effect = subprocess.TimeoutExpired("fake-adb", 15)
        self.assertEqual(self.invoke("--select-home"), 1)
        self.assertFalse(self.writes)


if __name__ == "__main__":
    unittest.main()
