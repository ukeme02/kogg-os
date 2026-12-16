"""Synthetic Android display and window dumps. No device or subprocess required."""

import importlib.util
from pathlib import Path
import unittest


spec = importlib.util.spec_from_file_location("check_rear", Path(__file__).with_name("check_rear.py"))
rear = importlib.util.module_from_spec(spec)
spec.loader.exec_module(rear)

PRIMARY = 'Displays:\n  Display id 0: DisplayInfo{"Built-in", displayId 0, real 720 x 1576}\n'
OVERLAY = ('  Display id 2: DisplayInfo{"Overlay", displayId 2, FLAG_PRESENTATION, FLAG_SECURE, '
           'real 296 x 240, mode 5, defaultMode 5, supportedModes '
           '[{id=8, width=800, height=600}, {id=5, parentModeId=-1, flags=0, '
           'width=296, height=240, fps=60.0}]}\n')
HOME = ("  Window #1 Window{f233 u0 dev.rearclock.play20c/.HomeActivity}:\n"
        "    mDisplayId=0 mAttrs={ty=BASE_APPLICATION}\n"
        "    mHasSurface=true mDrawState=HAS_DRAWN\n")
PANEL = ("  Window #12 Window{87d2 u0 dev.rearclock.play20c}, [type=2037, isChildWindow=false]:\n"
         "    mDisplayId=2 rootTaskId=-1\n    mAttrs={(0,0)(fillxfill) ty=PRESENTATION}\n"
         "    mHasSurface=true isVisible=true\n    mDrawState=HAS_DRAWN\n")


class RearTests(unittest.TestCase):
    def test_active_mode_and_rotated_real_size(self):
        rear.check("296x240", PRIMARY + OVERLAY, HOME + PANEL)
        portrait = OVERLAY.split(", mode 5")[0].replace("296 x 240", "240 x 296") + "}\n"
        rear.check("240x296", PRIMARY + portrait, PANEL.replace("type=2037,", "") + HOME)
        rear.check("296x240", PRIMARY + OVERLAY, PANEL.replace("ty=PRESENTATION", ""))

    def test_unrelated_overlay_and_removal(self):
        unrelated = PRIMARY + OVERLAY.replace("mode 5", "mode 8").replace("296 x 240", "800 x 600")
        rear.check("800x600", unrelated, HOME)
        rear.check("off", PRIMARY, HOME)
        for expected, displays in (("800x600", unrelated), ("off", PRIMARY)):
            with self.subTest(expected=expected), self.assertRaises(ValueError):
                rear.check(expected, displays, HOME + PANEL)
        with self.assertRaises(ValueError):
            rear.check("off", unrelated, HOME)

    def test_inactive_private_or_wrong_size(self):
        for bad in (OVERLAY.replace("mode 5", "mode 8"), OVERLAY.replace("mode 5", "mode 9"),
                    OVERLAY.replace("FLAG_SECURE", "FLAG_PRIVATE"),
                    OVERLAY.replace("FLAG_PRESENTATION", "FLAG_SECURE"),
                    OVERLAY.replace("id 2:", "id 0:")):
            with self.subTest(display=bad), self.assertRaises(ValueError):
                rear.check("296x240", PRIMARY + bad, HOME + PANEL)

    def test_window_must_be_unique_drawn_and_on_the_right_display(self):
        for bad in ("", PANEL + PANEL, PANEL.replace("play20c", "play20c.other"),
                    PANEL.replace("mDisplayId=2", "mDisplayId=20"),
                    PANEL.replace("mHasSurface=true", "mHasSurface=false"),
                    PANEL.replace("HAS_DRAWN", "DRAW_PENDING")):
            with self.subTest(window=bad), self.assertRaises(ValueError):
                rear.check("296x240", PRIMARY + OVERLAY, bad + HOME)

    def test_empty_dumps_cannot_prove_absence(self):
        for displays, windows in (("", HOME), (PRIMARY, ""), ("Displays:", "permission denied")):
            with self.assertRaises(ValueError):
                rear.check("off", displays, windows)


if __name__ == "__main__":
    unittest.main()
