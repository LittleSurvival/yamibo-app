"""Dispatch a parameter-only request without changing the active branch or index."""

import json
import os
from pathlib import Path
import sys
import tempfile
import time

from .cli import DEFAULTS
from .common import OUT, QA, Problem, digest, execute, git, read, save

REPO = "LittleSurvival/yamibo-app"
REMOTE = QA / "remote"


def gh(*args):
    return execute("gh", *args, timeout=120)


def remote_head(ref):
    row = git("ls-remote", "origin", "refs/heads/" + ref)
    return row.split()[0] if row else ""


def dispatch(opts):
    if opts.dirty:
        raise Problem("Commit tool changes on benchmark/main before requesting Actions")
    if opts.tool != remote_head("benchmark/main") and not git(
        "tag", "--points-at", opts.tool, "--list", "benchmark/v*"
    ):
        raise Problem("Use published benchmark/main or a released benchmark tag")
    if (
        gh("repo", "view", "--json", "nameWithOwner", "--jq", ".nameWithOwner").lower()
        != REPO.lower()
    ):
        raise Problem("Unexpected repository")
    params = {k: getattr(opts, k) for k in DEFAULTS}
    params["target"] = "local"
    request = dict(tool=opts.tool, candidate=opts.candidate, base=opts.base, config=params)
    ref = "benchmark/runs/" + opts.id
    # Construct only this request commit, never stage or switch in the operator's checkout.
    with tempfile.TemporaryDirectory() as temp:
        env = dict(os.environ, GIT_INDEX_FILE=str(Path(temp) / "index"))
        file = Path(temp) / "request.json"
        save(file, request)
        git("read-tree", opts.tool, env=env)
        blob = git("hash-object", "-w", file)
        git("update-index", "--add", "--cacheinfo", f"100644,{blob},.request.json", env=env)
        tree = git("write-tree", env=env)
        execute(sys.executable, ".github/scripts/checks/validate_git_name.py")
        sha = git("commit-tree", tree, "-p", opts.tool, "-m", "test(benchmark): run " + opts.id)
    state = dict(sha=sha, ref=ref, request=request)
    save(REMOTE / (opts.id + ".json"), state)
    git("push", "--force-with-lease=refs/heads/" + ref + ":", "origin", sha + ":refs/heads/" + ref)
    print(f"Request {opts.id} submitted", flush=True)
    deadline = time.monotonic() + 150
    while not discover(state):
        if time.monotonic() >= deadline:
            raise Problem(
                "No run found yet. Check repository Actions permissions or use status RUN_ID"
            )
        time.sleep(4)
    save(REMOTE / (opts.id + ".json"), state)
    print(state["url"], flush=True)
    if opts.detach:
        return 0
    return collect(opts.id, False)


def discover(state):
    if "number" in state:
        return True
    result = json.loads(gh("api", f"repos/{REPO}/actions/runs?head_sha={state['sha']}"))
    for run in result["workflow_runs"]:
        if run["path"] == ".github/workflows/benchmark.yml" and run["head_branch"] == state["ref"]:
            state.update(number=run["id"], url=run["html_url"])
            return True
    return False


def validate_result(folder, run_id, request, success):
    """Check local or downloaded evidence against the original, immutable request."""
    manifest = folder / "details/manifest.json"
    if not all(p.is_file() for p in (manifest, folder / "raw.csv", folder / "report.html")):
        raise Problem("Incomplete artifact. Check the Actions run summary")
    m = read(manifest)
    expected = {"B": request["candidate"]}
    if request["base"]:
        expected["A"] = request["base"]
    cfg = request["config"]
    count = len(expected) * (cfg["warmup"] + cfg["runs"])
    actual = {v: info.get("sha") for v, info in m.get("variants", {}).items()}
    if (
        m.get("run_id") != run_id
        or m.get("tool") != request["tool"]
        or m.get("environment") != "actions"
        or m.get("config") not in (cfg, {**cfg, "target": "actions"})
        or any(v not in expected or expected[v] != sha for v, sha in actual.items())
        or success
        and (actual != expected or m.get("status") != "passed" or m.get("completed") != count)
    ):
        raise Problem("Artifact does not match this request")
    if m.get("raw_sha256") != digest(folder / "raw.csv"):
        raise Problem("CSV checksum mismatch")


def collect(run_id, status_only):
    path = REMOTE / (run_id + ".json")
    state = read(path)
    if not discover(state):
        raise Problem("Remote request has not started")
    save(path, state)
    n = str(state["number"])
    while True:
        run = json.loads(gh("api", f"repos/{REPO}/actions/runs/{n}"))
        print(run_id, run["status"], run["conclusion"] or "", state["url"], flush=True)
        if run["status"] == "completed":
            break
        if status_only:
            return 0
        time.sleep(30)
    if (
        run.get("head_sha") != state["sha"]
        or run.get("head_branch") != state["ref"]
        or state["ref"] != "benchmark/runs/" + run_id
    ):
        raise Problem("Request identity mismatch")
    if status_only:
        return int(run["conclusion"] != "success")
    # Do not leave failed setup branches around if no artifact was produced.
    if not state.get("cleaned"):
        try:
            if remote_head(state["ref"]) == state["sha"]:
                ref = "refs/heads/" + state["ref"]
                git("push", "--force-with-lease=" + ref + ":" + state["sha"], "origin", ":" + ref)
            state["cleaned"] = True
            save(path, state)
        except Problem:
            print(
                "Could not clean the temporary ref. Retry results with Git push access.",
                file=sys.stderr,
            )
    folder = OUT / run_id
    success = run["conclusion"] == "success"
    if folder.exists():
        validate_result(folder, run_id, state["request"], success)
    else:
        OUT.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=OUT) as tmp:
            download = Path(tmp) / "results"
            gh("run", "download", n, "-R", REPO, "-n", "yamibo-benchmark-" + run_id, "-D", download)
            validate_result(download, run_id, state["request"], success)
            download.rename(folder)
    print(folder / "report.html", folder / "raw.csv", sep="\n")
    return int(run["conclusion"] != "success")
