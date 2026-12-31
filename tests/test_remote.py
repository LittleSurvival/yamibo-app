import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from benchmark.common import Problem, digest, save
from benchmark.remote import collect, validate_result


class Remote(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name)
        self.run_id = "20261231-060000-aabbccdd"
        self.folder = self.path / self.run_id
        self.folder.mkdir()
        self.request = dict(
            tool="tool",
            base="first",
            candidate="second",
            config=dict(target="local", warmup=1, runs=2),
        )
        (self.folder / "raw.csv").write_text("header")
        (self.folder / "report.html").write_text("html")
        self.manifest = dict(
            run_id=self.run_id,
            tool="tool",
            config={**self.request["config"], "target": "actions"},
            variants={"A": {"sha": "first"}, "B": {"sha": "second"}},
            environment="actions",
            completed=6,
            status="passed",
            raw_sha256=digest(self.folder / "raw.csv"),
        )
        self.file = self.folder / "details/manifest.json"
        save(self.file, self.manifest)

    def test_validation_requires_complete_matched_pairs_on_success(self):
        validate_result(self.folder, self.run_id, self.request, True)
        for change in [
            dict(variants={"B": {"sha": "second"}}),
            dict(completed=5),
            dict(environment="local"),
            dict(tool="unrelated"),
            dict(config=dict(target="local", warmup=5, runs=2)),
            dict(raw_sha256="different"),
            dict(variants={"A": {"sha": "second"}, "B": {"sha": "first"}}),
        ]:
            with self.subTest(change=change):
                save(self.file, {**self.manifest, **change})
                with self.assertRaises(Problem):
                    validate_result(self.folder, self.run_id, self.request, True)
        save(
            self.file,
            {
                **self.manifest,
                "status": "failed",
                "completed": 0,
                "variants": {"A": {"sha": "first"}},
            },
        )
        validate_result(self.folder, self.run_id, self.request, False)

    def test_moved_ref_is_not_deleted_and_download_does_not_repeat(self):
        state = dict(
            number=1,
            url="url",
            ref="benchmark/runs/" + self.run_id,
            sha="requested",
            request=self.request,
        )
        save(self.path / (self.run_id + ".json"), state)
        result = dict(
            head_sha=state["sha"],
            head_branch=state["ref"],
            status="completed",
            conclusion="success",
        )
        with (
            patch("benchmark.remote.OUT", self.path),
            patch("benchmark.remote.REMOTE", self.path),
            patch("benchmark.remote.git", return_value="other ref") as git,
            patch("benchmark.remote.gh", return_value=json.dumps(result)) as gh,
            patch("builtins.print"),
        ):
            self.assertEqual(collect(self.run_id, False), 0)
            self.assertEqual(collect(self.run_id, False), 0)
            git.assert_called_once_with("ls-remote", "origin", "refs/heads/" + state["ref"])
            self.assertEqual([call.args[0] for call in gh.call_args_list], ["api", "api"])
            gh.return_value = json.dumps({**result, "head_sha": "other"})
            with self.assertRaisesRegex(Problem, "identity"):
                collect(self.run_id, False)
