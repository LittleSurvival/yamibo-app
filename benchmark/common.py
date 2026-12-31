import contextlib
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
QA = Path(os.getenv("YB_HOME") or ROOT / ".tmp" / "qa")
OUT = QA / "benchmark"
WINDOW = subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0
PACKAGE = "me.thenano.yamibo.yamibo_app"


class Problem(Exception):
    """An actionable, shareable failure message."""


def execute(*args, cwd=ROOT, timeout=90, check=True, env=None, log=None):
    try:
        p = subprocess.run(
            list(map(str, args)),
            cwd=cwd,
            env=env,
            timeout=timeout,
            stdout=log or subprocess.PIPE,
            stderr=log or subprocess.PIPE,
            creationflags=WINDOW,
        )
    except (OSError, subprocess.TimeoutExpired) as e:
        raise Problem(f"{Path(args[0]).name} unavailable or timed out ({type(e).__name__})") from e
    if check and p.returncode:
        if not log and not str(args[0]).endswith(("adb", "adb.exe")):
            print(p.stderr.decode("utf-8", "replace")[-750:], file=sys.stderr)
        raise Problem(f"{Path(args[0]).name} failed (exit {p.returncode})")
    return (p.stdout or b"").decode("utf-8", "replace").strip()


def git(*args, **kw):
    return execute("git", *args, **kw)


@contextlib.contextmanager
def isolated_checkout(folder, revision):
    """Scope Git for Windows' long-path support to this temporary worktree."""
    path = folder.resolve()
    if folder.is_symlink() or folder.exists() or QA.resolve() not in path.parents:
        raise Problem("A new worktree must be inside the benchmark QA directory")
    args = ("-c", "core.longpaths=true", "worktree")
    git(*args, "add", "--detach", path, revision, timeout=120)
    try:
        yield
    finally:
        # Android's generated DEX paths may exceed MAX_PATH. Never silently
        # accept a removed registration that leaves the build files behind.
        git(*args, "remove", "--force", path, timeout=120)
        if path.exists():
            raise Problem("Temporary Git worktree was not completely removed")


def commit(ref):
    if not isinstance(ref, str) or not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_./-]*", ref):
        raise Problem("Expected a Git branch, tag or commit")
    return git("rev-parse", "--verify", "--end-of-options", ref + "^{commit}")


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def save(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".part")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    tmp.replace(path)


def read(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


@contextlib.contextmanager
def exclusive(name):
    locks = QA / "locks"
    locks.mkdir(parents=True, exist_ok=True)
    # Kernel advisory locks release on process exit, including an interrupted CLI.
    with (locks / hashlib.sha256(name.encode()).hexdigest()).open("a+b") as f:
        f.seek(0)
        try:
            if os.name == "nt":
                import msvcrt

                msvcrt.locking(f.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl

                fcntl.flock(f.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as e:
            raise Problem("Device or run already in use") from e
        yield


def new_id():
    return time.strftime("%Y%m%d-%H%M%S", time.gmtime()) + "-" + os.urandom(4).hex()
