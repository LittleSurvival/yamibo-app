"""Run a typed remote request on a disposable GitHub runner."""

import os
import re
import sys

from benchmark.common import ROOT, QA, git, read, save
from benchmark.cli import ID, DEFAULTS, options, handle


def main():
    run_id = os.environ["GITHUB_REF_NAME"].removeprefix("benchmark/runs/")
    if not ID.fullmatch(run_id):
        raise ValueError("Unknown request ref")
    parent = git("rev-parse", "HEAD^")
    diff = git("diff", "--name-only", parent, "HEAD")
    if diff != ".request.json":
        raise ValueError("Expected one request file")
    req = read(ROOT / ".request.json")
    if req["tool"] != parent or git("rev-list", "-n", "1", "HEAD", "--parents").split()[1:] != [
        parent
    ]:
        raise ValueError("Invalid tool parent")
    if git("branch", "-r", "--contains", parent, "--list", "origin/benchmark/main") == "":
        raise ValueError("Tool must be published on benchmark/main")
    config = req["config"]
    if set(config) != set(DEFAULTS) or config["target"] != "local" or config["mode"] != "auto":
        raise ValueError("Unsupported CI configuration")
    for key in ("candidate", "base"):
        if key == "base" and req[key] is None:
            continue
        if not re.fullmatch("[a-f0-9]{40}", req[key]):
            raise ValueError("Full product SHA required")
        config[key] = req[key]
    os.environ["YB_CI_RUN"] = run_id
    os.environ["YB_TOOL_PARENT"] = parent
    save(QA / "ci.json", config)
    argv = ["--config", str(QA / "ci.json")]
    return handle(options(argv), argv)


if __name__ == "__main__":
    sys.exit(main())
