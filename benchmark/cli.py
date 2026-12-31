import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys

from .common import OUT, QA, ROOT, WINDOW, PACKAGE, Problem, commit, git, new_id, read

DEFAULTS = read(ROOT / "profiles/default.json")
LIMITS = {
    "warmup": (0, 50),
    "runs": (1, 200),
    "swipes": (1, 100),
    "swipe_ms": (100, 3000),
    "duration_s": (1, 3600),
    "timeout_s": (5, 180),
    "sample_ms": (200, 5000),
    "api": (31, 36),
}
FIELDS = {
    "device",
    "package",
    "app",
    "thread",
    "body",
    "board",
    "candidate",
    "base",
    "benchmark_ref",
}
ID = re.compile(r"\d{8}-\d{6}-[a-f0-9]{8}")


def options(argv):
    p = argparse.ArgumentParser(
        description="Yamibo Android benchmark · offline HTML + raw CSV",
        allow_abbrev=False,
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="""Quick start:
  python run.py                              private offline emulator
  python run.py --target actions --detach    submit to GitHub Actions
  python run.py devices                      list ADB devices and authorization state
  python run.py --device SERIAL              record foreground Yamibo for 30 s
  python run.py --device SERIAL --thread TITLE --body MARKER --runs 1 --warmup 0
  python run.py --base origin/main --candidate MY_BRANCH --plan
  python run.py results RUN_ID

CLI overrides --config FILE.json, which overrides profiles/default.json.
Default automatic run: 1 warmup, 5 measured, 5 swipes at 400 ms each.
See README.md for Android requirements, editable profiles and metric definitions.""",
    )
    p.add_argument(
        "command",
        nargs="?",
        choices=["run", "list", "devices", "status", "report", "results"],
        default="run",
    )
    p.add_argument("id", nargs="?")
    p.add_argument("--config", type=Path)
    p.add_argument("--tag")
    for k in sorted(set(DEFAULTS) | FIELDS):
        p.add_argument("--" + k.replace("_", "-"), type=int if k in LIMITS else str, default=None)
    for k in ("plan", "background", "detach"):
        p.add_argument("--" + k, action="store_true")
    args = p.parse_args(argv)
    if args.command in ("status", "report", "results"):
        if not ID.fullmatch(args.id or ""):
            p.error("Specify the run ID")
        return args
    if args.id:
        p.error("Unexpected run ID")
    config = read(args.config) if args.config else {}
    if not isinstance(config, dict) or set(config) - set(DEFAULTS) - FIELDS:
        p.error("Unknown configuration field")
    if args.device or config.get("device"):
        if (
            args.mode is None
            and "mode" not in config
            and not any(
                getattr(args, key) or config.get(key) for key in ("thread", "board", "body")
            )
        ):
            args.mode = "record"
    for k, default in {**dict.fromkeys(FIELDS), **DEFAULTS}.items():
        v = getattr(args, k)
        if v is None:
            v = config.get(k, default)
        if k in LIMITS:
            low, high = LIMITS[k]
            if type(v) is not int or not low <= v <= high:
                p.error(f"{k} must be {low}..{high}")
        elif v is not None and (not isinstance(v, str) or not v.strip()):
            p.error(f"Invalid {k}")
        setattr(args, k, v)
    if args.target not in ("local", "actions") or args.mode not in ("auto", "record"):
        p.error("Choose --target local/actions and --mode auto/record")
    if args.scenario != "reader.long_thread":
        p.error("Unknown scenario. See list")
    if args.package and args.package not in (PACKAGE, PACKAGE + ".run", PACKAGE + ".debug"):
        p.error("Expected a Yamibo package")
    if args.device:
        if not re.fullmatch(r"[\w.:\[\]-]{1,160}", args.device):
            p.error("Invalid serial")
        if (
            args.target != "local"
            or args.app not in (None, "installed")
            or args.candidate
            or args.base
        ):
            p.error("An explicit device can only run the installed app locally")
        args.app = "installed"
        if args.mode == "auto" and not (args.thread and args.body and args.thread != args.body):
            p.error(
                "Provide --thread EXACT_TITLE and --body UNIQUE_BODY_MARKER, or use --mode record"
            )
    elif args.mode == "record" or args.app == "installed" or args.board or args.thread or args.body:
        p.error("Use --device SERIAL for existing App or manual recording")
    if args.mode == "record" and (args.body or args.board or args.thread):
        p.error("Recording cannot be combined with automatic UI selectors")
    if args.mode == "record" and args.background:
        p.error("Manual recording must stay attached for Ctrl+C")
    if args.target == "actions" and (args.app or args.package or args.background):
        p.error("Remote builds accept product refs only, use --detach to return early")
    if args.app and (args.candidate or args.base):
        p.error("Choose APK or product revisions")
    if args.detach and args.target != "actions":
        p.error("--detach requires --target actions")
    if args.app and not args.device:
        args.app = Path(args.app).resolve()
        if not args.app.is_file():
            p.error("APK missing")
    return args


def resolve_product(ref, remote):
    if remote:
        ref = (ref or "main").removeprefix("origin/")
        if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9./_-]*", ref) or ".." in ref:
            raise Problem("Invalid remote ref")
        from .remote import gh

        sha = gh("api", f"repos/LittleSurvival/yamibo-app/commits/{ref}", "--jq", ".sha")
        if not re.fullmatch("[a-f0-9]{40}", sha):
            raise Problem("Cannot resolve remote revision")
        return sha
    if ref:
        sha = commit(ref)
    else:
        root = Path(git("rev-parse", "--path-format=absolute", "--git-common-dir")).parent
        if not (root / "composeApp").is_dir():
            raise Problem("Specify --candidate origin/main or an App revision")
        if git("status", "--porcelain", cwd=root):
            print("Product checkout has local edits. Only committed HEAD will be built.")
        sha = git("rev-parse", "HEAD", cwd=root)
    if not git("ls-tree", "--name-only", sha, "composeApp"):
        raise Problem("Expected an App revision")
    return sha


def handle(args, argv):
    if args.command == "devices":
        from .targets import devices

        inventory = devices()
        if not inventory:
            print(
                "No ADB device detected. Connect and authorize your phone, or run without --device."
            )
        for serial, status in inventory.items():
            print(serial, status, sep="\t")
        return 0
    if args.command == "list":
        from .controller import scenario

        spec = scenario()
        if not args.tag or args.tag in spec["tags"]:
            print(json.dumps(spec, ensure_ascii=False, indent=2))
        return 0
    if args.command in ("results", "status", "report"):
        folder = OUT / args.id
        if args.command != "report" and (QA / "remote" / (args.id + ".json")).is_file():
            from .remote import collect

            return collect(args.id, args.command == "status")
        meta = read(folder / "details/manifest.json")
        if args.command == "report":
            if meta["status"] == "running":
                raise Problem("Run still in progress")
            from .report import render

            render(folder, meta)
        print(args.id, meta["status"], meta.get("progress", ""), meta.get("reason", ""))
        if args.command != "status":
            print(folder / "report.html", folder / "raw.csv", sep="\n")
        return 0 if meta["status"] in ("passed", "stopped", "running") else 1

    if args.benchmark_ref:
        from .versions import pinned

        return pinned(args, argv)
    remote = args.target == "actions"
    args.tool = (
        os.getenv("YB_TOOL_PARENT")
        or git("rev-parse", "--verify", "HEAD", check=False)
        or "uncommitted"
    )
    args.dirty = bool(git("status", "--porcelain"))
    if not args.app:
        args.candidate = resolve_product(args.candidate, remote)
        if args.base:
            args.base = resolve_product(args.base, remote)
    if args.base and args.base == args.candidate:
        print("Same product revision on both sides: A/A calibration.")
    args.id = os.environ.get("YB_CI_RUN") or new_id()
    if not ID.fullmatch(args.id):
        raise Problem("Invalid run ID")
    print("Run", args.id, "·", args.target, "·", args.mode, flush=True)
    if args.plan:
        fields = (
            ("mode", "duration_s", "sample_ms", "target") if args.mode == "record" else DEFAULTS
        )
        plan = {k: getattr(args, k) for k in fields}
        plan.update(
            candidate=args.candidate,
            base=args.base,
            benchmark=args.tool,
            device="explicit" if args.device else "private AVD",
            app=str(args.app or "build"),
            samples=1
            if args.mode == "record"
            else (args.warmup + args.runs) * (2 if args.base else 1),
        )
        print(json.dumps(plan, indent=2))
        return 0
    if remote:
        from .remote import dispatch

        return dispatch(args)
    if args.background:
        OUT.mkdir(parents=True, exist_ok=True)
        flags = WINDOW | (subprocess.CREATE_NEW_PROCESS_GROUP if os.name == "nt" else 0)
        command = [sys.executable, str(ROOT / "run.py"), *[a for a in argv if a != "--background"]]
        if args.candidate:
            command.extend(["--candidate", args.candidate])
        if args.base:
            command.extend(["--base", args.base])
        with (OUT / (args.id + ".log")).open("w") as log:
            proc = subprocess.Popen(
                command,
                stdout=log,
                stderr=subprocess.STDOUT,
                stdin=subprocess.DEVNULL,
                env=dict(os.environ, YB_CI_RUN=args.id),
                start_new_session=os.name != "nt",
                creationflags=flags,
            )
        print(f"Background PID {proc.pid}. python run.py status {args.id}")
        return 0
    from .runner import run

    return run(args)


def main():
    try:
        argv = sys.argv[1:]
        return handle(options(argv), argv)
    except (Problem, OSError, ValueError, subprocess.SubprocessError) as e:
        print(f"Error: {e}", file=sys.stderr)
        return 2
    except KeyboardInterrupt:
        return 130
