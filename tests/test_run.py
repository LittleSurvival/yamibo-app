import io
import csv
import tempfile
import unittest
from pathlib import Path
from contextlib import redirect_stdout
from unittest.mock import Mock, patch

from benchmark.cli import options
from benchmark.common import QA, ROOT, Problem, read, digest, isolated_checkout
from benchmark.recorder import Recorder, Journal
from benchmark.report import render
from benchmark.runner import run
from benchmark.targets import Android, target, wait_for_avd


class FocusAndFailure(unittest.TestCase):
    def test_dedicated_boot_requires_stable_services_and_verified_identity(self):
        dev = Android("emulator-5556")
        online = {dev.serial: "device"}
        ready = "1\r\nPhysical size: 1080x1920\r\npackage:/system/framework/framework-res.apk"
        proc = Mock()
        proc.poll.return_value = None
        with (
            patch("benchmark.targets.time.sleep"),
            patch(
                "benchmark.targets.devices", side_effect=[online, {}, *([online] * 5)]
            ) as inventory,
            patch.object(dev, "shell", side_effect=[ready, "1", *([ready] * 4), ""]) as shell,
            patch("benchmark.targets.execute", return_value="YamiboBench\nOK"),
        ):
            wait_for_avd(dev, proc)
            self.assertTrue(dev.owned)
            self.assertEqual(inventory.call_count, 7)
            shell.assert_called_with("input", "keyevent", "82")
        dev.owned = False
        with (
            patch("benchmark.targets.time.sleep"),
            patch("benchmark.targets.devices", return_value=online),
            patch.object(dev, "shell", return_value=ready) as shell,
            patch("benchmark.targets.execute", return_value="OtherAVD\nOK"),
        ):
            with self.assertRaisesRegex(Problem, "identity"):
                wait_for_avd(dev, proc)
            self.assertFalse(dev.owned)
            self.assertTrue(all("input" not in call.args for call in shell.call_args_list))

    def test_deep_android_build_paths_are_removed_even_on_error(self):
        QA.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=QA) as tmp:
            tree = Path(tmp) / "app"
            with self.assertRaisesRegex(RuntimeError, "build error"):
                with isolated_checkout(tree, "HEAD"):
                    artifact = tree / ".tmp" / ("a" * 90) / ("b" * 90) / ("c" * 90) / "test.dex"
                    artifact.parent.mkdir(parents=True)
                    artifact.write_bytes(b"fixture")
                    self.assertGreater(len(str(artifact)), 260)
                    raise RuntimeError("build error")
            self.assertFalse(tree.exists())
            for protected in (Path(tmp), ROOT / "unrelated"):
                with self.assertRaises(Problem):
                    with isolated_checkout(protected, "HEAD"):
                        self.fail("Cannot claim an existing or unrelated directory")

    def test_adb_failures_preserve_the_cause_when_still_online(self):
        dev = Android("private")
        with (
            patch("benchmark.targets.execute", side_effect=Problem("command failed")),
            patch("benchmark.targets.devices", return_value={"private": "device"}),
        ):
            with self.assertRaisesRegex(Problem, "command failed"):
                dev.shell("dumpsys", "gfxinfo")
        with (
            patch("benchmark.targets.execute", side_effect=Problem("private")),
            patch("benchmark.targets.devices", return_value={"private": "offline"}),
        ):
            with self.assertRaisesRegex(Problem, r"disconnected \(offline\)") as caught:
                dev.shell("dumpsys", "gfxinfo")
            self.assertNotIn("private", str(caught.exception))

    def test_incomplete_frame_can_recover_without_clipping_real_stalls(self):
        dev = Android("test")
        rec = Recorder(dev, None, 500)
        raw = (
            "Flags,IntendedVsync,FrameDeadline,FrameCompleted,\n"
            "0,168335756845,168352423511,4426229201737235501,\n"
            "0,120000000000,120016000000,160000000000,\n"
            "168.35 150.00\n"
        )
        with patch.object(dev, "shell", return_value=raw):
            self.assertEqual(rec.snapshot(), [(120000000000, 40000, 16)])
        self.assertEqual(rec.pending, {168335756845})
        with patch.object(
            dev, "shell", return_value=raw.replace("4426229201737235501", "168355756845")
        ):
            self.assertEqual(rec.snapshot()[0], (168335756845, 20, 16.666666))
        with patch.object(dev, "shell", return_value=""):
            with self.assertRaises(Problem):
                rec.snapshot()

    def test_focus_loss(self):
        dev = Android("test")
        dev.pkg = "me.thenano.yamibo.yamibo_app.debug"
        with patch.object(
            dev,
            "shell",
            return_value="mCurrentFocus=null\nmFocusedApp=ActivityRecord{u0 " + dev.pkg + "/.Main}",
        ) as shell:
            with self.assertRaises(Problem):
                dev.require_focus()
            self.assertNotIn("input", shell.call_args.args)

    def test_device_binding(self):
        with (
            tempfile.TemporaryDirectory() as folder,
            patch(
                "benchmark.targets.devices",
                return_value={"first": "device", "second": "unauthorized"},
            ),
            patch("benchmark.targets.execute") as process,
        ):
            with self.assertRaisesRegex(Problem, "unauthorized"):
                with target(options(["--device", "second"]), Path(folder)):
                    self.fail("must not use a different device")
            process.assert_not_called()

    def test_bad_serial_leaves_two_outputs(self):
        with (
            tempfile.TemporaryDirectory() as folder,
            patch("benchmark.runner.OUT", Path(folder)),
            patch("benchmark.targets.devices", return_value={}),
            redirect_stdout(io.StringIO()),
        ):
            opts = options(["--device", "unavailable12345"])
            opts.id = "run"
            opts.tool = "test"
            opts.dirty = False
            self.assertEqual(run(opts), 1)
            result = Path(folder) / opts.id
            with (result / "raw.csv").open(encoding="utf-8", newline="") as f:
                self.assertEqual(list(csv.DictReader(f))[-1]["status"], "error")
            manifest = read(result / "details/manifest.json")
            self.assertEqual(manifest["raw_sha256"], digest(result / "raw.csv"))
            self.assertNotIn(
                "unavailable12345", (result / "report.html").read_text(encoding="utf8")
            )
            (result / "raw.csv").write_text("damaged")
            with self.assertRaisesRegex(Problem, "CSV differs"):
                render(result, manifest)

    def test_overlapping_samples_and_boundaries(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            log = Journal(root, options([]))
            rec = Recorder(None, log, 500)
            rec.marks = [(5, "open"), (15, "scroll")]
            rec.latest = 4
            with patch.object(
                rec, "snapshot", return_value=[(4, 6, None), (10, 8, 15), (20, 18, 16)]
            ):
                rec.sample()
                rec.sample()
            log.close()
            self.assertEqual((rec.count, rec.scroll_count), (2, 1))
            with (root / "raw.csv").open(encoding="utf-8", newline="") as f:
                records = list(csv.DictReader(f))
            self.assertEqual(
                [r["value"] for r in records if r["metric"] == "deadline_miss"], ["0", "1"]
            )
            self.assertEqual(
                [r["window"] for r in records if r["metric"] == "frame_duration"],
                ["open", "scroll"],
            )
