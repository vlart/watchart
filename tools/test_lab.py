"""Run with python3 -B -m unittest tools.test_lab. No TV required."""
import unittest
from unittest.mock import patch

from tools import lab


class LabTest(unittest.TestCase):
    def test_last_attempt_only(self):
        report = lab.summary("""
            run=1 attempt=1 ms=4 event=clock_advancing
            run=2 attempt=1 ms=5 event=load_error
            run=2 attempt=2 ms=7 event=fullscreen_draw
            run=2 attempt=2 ms=9 event=video_frame
        """)
        self.assertEqual(report["fullscreen_ms"], 7)
        self.assertIsNone(report["advancing_ms"])
        self.assertEqual(report["errors"], [])
        self.assertEqual(lab.summary(""), {"trace": "unavailable"})

    def test_resume(self):
        old = dict(updated=1, season=3, episode=6, time=500)
        new = dict(old, updated=2, time=506)
        self.assertTrue(lab.resume_matches(old, new, 25))
        self.assertIsNone(lab.resume_matches(old, old, 25))
        for change in (dict(episode=1), dict(season=1), dict(time=6), dict(time=600)):
            self.assertFalse(lab.resume_matches(old, dict(new, **change), 25))

    @patch("sys.argv", ["lab.py", "install", "--offline"])
    @patch("tools.lab.device", return_value=["adb", "-s", "test"])
    @patch("tools.lab.run")
    @patch("tools.lab.subprocess.run")
    @patch("pathlib.Path.open", unittest.mock.mock_open())
    def test_block_regular_apk(self, gradle, run, device):
        gradle.return_value.returncode = 0
        run.return_value = "package: name='dev.watchart.tv'"
        with self.assertRaisesRegex(SystemExit, "blocked"):
            lab.main()
        device.assert_not_called()
        self.assertIn("-PpluginLab", gradle.call_args.args[0])

    @patch("tools.lab.run", side_effect=["123", "mCurrentFocus=dev.watchart.tv/MainActivity"])
    @patch("tools.lab.history", return_value={})
    def test_no_input_outside_lab(self, history, run):
        with self.assertRaisesRegex(SystemExit, "foreground"):
            lab.diagnose(["adb"], True, 10, None)
        self.assertEqual(run.call_count, 2)
