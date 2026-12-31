"""Resolve only tool revisions published under the benchmark namespace."""

import os
import subprocess
import sys
import tempfile
from pathlib import Path

from .common import QA, Problem, commit, git, read, save


def pinned(opts, argv):
    if opts.background:
        raise Problem("Use a foreground pinned run or --target actions --detach")
    ref = opts.benchmark_ref
    if not ref.startswith("benchmark/"):
        raise Problem("Choose a published benchmark/<version> or benchmark/main")
    sha = commit(ref)
    if not git("ls-tree", "--name-only", sha, "benchmark/runner.py"):
        raise Problem("Missing benchmark runner")
    if opts.plan:
        print("Pinned version:", ref, sha)
    QA.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=QA) as tmp:
        tree = Path(tmp) / "tools"
        git("worktree", "add", "--detach", tree, sha)
        try:
            clean = []
            skip = False
            for arg in argv:
                if skip:
                    skip = False
                elif arg in ("--benchmark-ref", "--config"):
                    skip = True
                elif not arg.startswith(("--benchmark-ref=", "--config=")):
                    clean.append(arg)
            if opts.config:
                config = read(opts.config)
                config.pop("benchmark_ref", None)
                path = Path(tmp) / "config.json"
                save(path, config)
                clean += ["--config", str(path)]
            return subprocess.call(
                [sys.executable, str(tree / "run.py"), *clean],
                env=dict(os.environ, YB_HOME=str(QA)),
            )
        finally:
            git("worktree", "remove", "--force", tree)
