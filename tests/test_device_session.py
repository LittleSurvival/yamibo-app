"""Exercise a manual session through the ADB command boundary without touching hardware."""

import csv
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from benchmark.cli import options
from benchmark.common import PACKAGE, Problem, read
from benchmark.runner import run


class DeviceSession(unittest.TestCase):
    def capture(self, *, interrupt):
        calls = []
        frames = 0

        def adb(*args, **_):
            nonlocal frames
            if args[1:] == ("devices",):
                if frames > 2 and not interrupt:
                    return "List of devices attached\nother\tdevice"
                return "List of devices attached\nfirst\tdevice\nother\tdevice"
            calls.append(args)
            cmd = " ".join(args[4:])
            if cmd == "getprop sys.boot_completed":
                return "1"
            if cmd.startswith("pm list packages"):
                return "package:" + PACKAGE
            if cmd.startswith("dumpsys package"):
                return "versionName=1.0 versionCode=1"
            if cmd.startswith("dumpsys window"):
                return "mCurrentFocus=Window{u0 " + PACKAGE + "/.Main}"
            if cmd.startswith("dumpsys gfxinfo"):
                frames += 1
                if frames > 2 and not interrupt:
                    raise Problem("ADB disconnected")
                t = 1000000000 + frames * 50000000
                return f"Flags,IntendedVsync,FrameCompleted,\n0,{t},{t + 20000000},\n1.98 0.02"
            if cmd.startswith("dumpsys power"):
                return "mLastWakeTime=100 (950 ms ago)"
            if cmd.startswith("dumpsys meminfo"):
                return "TOTAL PSS: 2048"
            return ""

        def operator(rec, _):
            # Drive the normal sampler deterministically for disconnect / Ctrl+C.
            rec.sample()
            if interrupt:
                raise KeyboardInterrupt
            rec.sample()

        with (
            tempfile.TemporaryDirectory() as tmp,
            patch("benchmark.runner.OUT", Path(tmp)),
            patch("benchmark.targets.execute", side_effect=adb),
            patch("benchmark.runner.manual", operator),
            patch("benchmark.recorder.Recorder._run", return_value=None),
            redirect_stdout(StringIO()),
        ):
            opts = options(["--device", "first"])
            opts.id, opts.tool, opts.dirty = "manual", "test", False
            result = run(opts)
            folder = Path(tmp) / opts.id
            with (folder / "raw.csv").open(encoding="utf8", newline="") as stream:
                rows = list(csv.DictReader(stream))
            meta = read(folder / "details/manifest.json")
            self.assertTrue((folder / "report.html").is_file())
            self.assertTrue(
                any(r["metric"] == "frame_duration" and r["window"] == "manual" for r in rows)
            )
            for call in calls:
                self.assertEqual(call[1:4], ("-s", "first", "shell"))
                self.assertTrue(
                    " ".join(call[4:]).startswith(
                        ("getprop ", "wm size", "wm density", "pm list ", "dumpsys ")
                    )
                )
            self.assertTrue(all(row["device_id"].startswith("device-") for row in rows))
            self.assertNotIn("first", str(meta))
            if not interrupt:
                self.assertIn("disconnected (missing)", meta["reason"])
                self.assertEqual(rows[-1]["reason"], meta["reason"])
            return result, meta["status"], rows[-1]["status"]

    def test_disconnect_keeps_partial_csv_and_does_not_switch_devices(self):
        self.assertEqual(self.capture(interrupt=False), (1, "failed", "error"))

    def test_manual_stop_exports_observed_frames(self):
        self.assertEqual(self.capture(interrupt=True), (0, "stopped", "stopped"))
