"""UI checks must retry a missing snapshot without repeating user input."""
from contextlib import redirect_stdout
import io
import subprocess
import unittest
from unittest.mock import patch

import check_clock


class ClockReadTest(unittest.TestCase):
    def test_retry_snapshot_after_tapping_once(self):
        xml = '<hierarchy><node package="dev.rearclock.play20c" text="Clock Studio"/></hierarchy>'
        responses = [
            "",  # tap
            "", "", subprocess.CalledProcessError(1, "cat"),
            "", "", "<hierarchy/>",
            "", "", xml,
        ]
        button = {"clickable": "true", "enabled": "true", "text": "Clock", "bounds": "[10,20][110,120]"}
        with patch("check_clock.shell", side_effect=responses) as shell, \
                patch("check_clock.time.sleep"), redirect_stdout(io.StringIO()):
            nodes = check_clock.select([button], "Clock")
        self.assertEqual(nodes[0].get("text"), "Clock Studio")
        self.assertEqual(sum(call.args[0] == "input" for call in shell.call_args_list), 1)
        self.assertEqual(sum(call.args[0] == "uiautomator" for call in shell.call_args_list), 3)

    def test_reject_persistently_missing_foreground(self):
        with patch("check_clock.shell", return_value="<hierarchy/>"), \
                patch("check_clock.time.sleep"), redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(RuntimeError, "not in the foreground"):
                check_clock.studio()
