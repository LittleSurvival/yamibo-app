import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

from benchmark.cli import options
from benchmark.common import Problem
from benchmark.controller import hierarchy, find
from benchmark.fixture import offline, seed, restore, pages
from benchmark.recorder import Journal, frames, pss
from benchmark.report import extract, render
from benchmark.runner import schedule


class Contract(unittest.TestCase):
    def test_cli(self):
        with tempfile.TemporaryDirectory() as tmp:
            file = Path(tmp) / "config.json"
            file.write_text('{"runs":3,"swipe_ms":300}')
            args = options(["--config", str(file), "--runs", "2", "--base", "main"])
            self.assertEqual(args.swipe_ms, 300)
            self.assertEqual([v for v, i, p in schedule(args) if p == "measure"], list("ABBA"))
            self.assertEqual(
                options(["--device", "emulator-5554", "--mode", "record"]).app, "installed"
            )

    def test_personal(self):
        self.assertEqual(options(["--device", "phone"]).mode, "record")
        dev = SimpleNamespace(owned=False)
        for fn in (offline, seed, restore):
            with self.assertRaises(Problem):
                fn(dev)
        with patch("sys.stderr"):
            for args in (
                ["--device", "phone", "--target", "actions"],
                ["--device", "phone", "--mode", "auto"],
                ["--device", "phone", "--app", "else.apk", "--mode", "record"],
                ["--mode", "record"],
                ["--runs", "0"],
                ["--target", "actions", "--app", "x"],
            ):
                with self.assertRaises(SystemExit):
                    options(args)

    def test_samples(self):
        raw = (
            "Flags,IntendedVsync,FrameDeadline,FrameCompleted,\n"
            "0,1000000,17000000,21000000,\n"
            "1,1000000,17000000,21000000,\n"
            "0,1000000,17000000,9223372036854775807,\n"
        )
        self.assertEqual(list(frames(raw)), [(1000000, 20, 16)])
        self.assertEqual(pss("   TOTAL PSS: 2048 TOTAL RSS: 4096"), 2)
        self.assertIsNone(pss("no process"))
        self.assertEqual(
            list(frames("Flags,FrameCompleted,IntendedVsync\n0,31,30")), [(30, 1e-6, None)]
        )

    def test_target(self):
        node = '<node text="title" package="demo" bounds="[1,2][50,55]"/>'
        rows = hierarchy("<hierarchy>" + node + "</hierarchy>done", "demo")
        self.assertEqual(find(rows, "title"), (1, 2, 50, 55))
        with self.assertRaises(Problem):
            find(rows * 2, "title")
        self.assertFalse(hierarchy("<hierarchy>" + node + "</hierarchy>", "other"))

    def test_fixture(self):
        home, forum, legacy, thread = [p[2] for p in pages()]
        self.assertEqual(legacy, forum)
        self.assertIn("_all_default_", pages()[2][1])
        self.assertEqual(home["categories"][0]["forums"][0]["fid"], forum["forum"]["fid"])
        self.assertEqual(thread["thread"]["tid"], forum["threads"][0]["tid"])
        self.assertEqual(len({p["pid"] for p in thread["posts"]}), 20)

    def test_regeneration(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            log = Journal(root, options([]))
            for n in (1, 2):
                log.begin("device", n, "measure")
                log.emit("frame_duration", 22, "ms", stamp=1000)
                log.emit("frame_deadline_budget", 17, "ms", stamp=1000)
                log.emit("iteration_end", status="error" if n == 2 else "ok")
            log.close()
            rows = extract(root / "raw.csv")
            self.assertEqual(rows[1]["state"], "error")
            self.assertEqual(rows[0]["frames"], [[1000, 22, 17, "setup", 1]])
            render(root, {"reason": "</script><script>bad()"})
            a = (root / "report.html").read_bytes()
            self.assertNotIn(b"</script><script>bad()", a)
            render(root, {"reason": "</script><script>bad()"})
            self.assertEqual(a, (root / "report.html").read_bytes())
