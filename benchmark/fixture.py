"""Synthetic SDK 2.x *disk cache* for a disposable, offline debug emulator only."""

import copy
import hashlib
import json
import sqlite3
import subprocess
import time
import tempfile
from pathlib import Path

from .common import ROOT, QA, execute, WINDOW, Problem, read

BOARD = "YB Board"
TITLE = "YB Long Thread"
BODY = "YB passage"
SCOPE = hashlib.sha256(b"sdk2:").hexdigest()
FID, TID = 9370, 9202601


def pages():
    data = read(ROOT / "scenarios/reader/empty-pages.json")
    for page in data.values():
        page["viewer"].update(groupid=7)
        page["platform"].update(family="X3.5", discuz_version="X3.5")
    home = data["home_page"]
    home.update(category_count=1, forum_count=1)
    home["site"].update(name="YB Fixture", url="https://example.invalid/")
    category = home["categories"][0]
    category.update(fid=9300, name="Bench", columns=1, forum_count=1)
    category["forums"][0].update(
        fid=FID,
        name=BOARD,
        parent_fid=9300,
        type="forum",
        can_view=True,
        threads=1,
        posts=20,
        permission=1,
    )
    forum = data["forum_page"]
    forum["forum"].update(fid=FID, name=BOARD, type="forum", status=1, parent_fid=9300)
    forum["permissions"]["can_view"] = True
    forum["pagination"].update(
        page=1,
        requested_page=1,
        page_size=60,
        total=1,
        total_pages=1,
        accessible_pages=1,
        returned=1,
        returned_normal=1,
    )
    thread = data["thread_page"]
    thread["forum"].update(fid=FID, name=BOARD)
    for item in (forum["threads"][0], thread["thread"]):
        item.update(tid=TID, fid=FID, subject=TITLE, views=100, replies=19)
        item["author"].update(uid=123, username="Example")
    thread["pagination"].update(page=1, page_size=20, total_posts=20, total_pages=1)
    post = thread["posts"][0]
    thread["posts"] = []
    for number in range(1, 21):
        entry = copy.deepcopy(post)
        entry.update(
            pid=TID + number,
            tid=TID,
            first=number == 1,
            number=number,
            position=number,
            content_visible=True,
            content_state="visible",
        )
        entry["author"].update(uid=123, username="Example")
        entry["message"] = "".join(
            f"<p>{BODY} {number:02}.{k:02} — 沿著河岸散步，路旁的小樹在微風中輕輕搖動。"
            "越過石橋，遠處的山谷漸漸亮起來。 The path follows the water.</p>"
            for k in range(1, 9)
        )
        thread["posts"].append(entry)
    return [
        ("home_page", SCOPE, home),
        (
            "forum_page",
            f"{FID}_1_null_null_null_null_null_null_null_null_false_false_null_true_{SCOPE}",
            forum,
        ),
        # SDK 2.0.2 uses the older filter/order key. Keep identical page content.
        ("forum_page", f"{FID}_1_all_default_{SCOPE}", forum),
        ("thread_page", f"{TID}_1_all_{SCOPE}", thread),
    ]


def offline(dev):
    if not getattr(dev, "owned", False):
        raise Problem("Fixtures require a Runner-owned disposable AVD")
    dev.shell("svc", "power", "stayon", "true")
    dev.shell("settings", "put", "system", "screen_off_timeout", "3600000")
    dev.shell("wm", "dismiss-keyguard", check=False)
    dev.shell("cmd", "connectivity", "airplane-mode", "enable")
    dev.shell("svc", "wifi", "disable")
    dev.shell("svc", "data", "disable")
    if dev.shell("settings", "get", "global", "airplane_mode_on") != "1":
        raise Problem("AVD not offline")


def seed(dev):
    if not getattr(dev, "owned", False) or not dev.pkg.endswith(".debug"):
        raise Problem("Cache preparation only supports the disposable debug build")
    pkg = dev.pkg
    dbfile = "databases/yamibo.db"
    dev.shell("pm", "grant", pkg, "android.permission.POST_NOTIFICATIONS", check=False)
    dev.shell(
        "pm",
        "set-permission-flags",
        pkg,
        "android.permission.POST_NOTIFICATIONS",
        "user-set",
        "user-fixed",
        check=False,
    )
    dev.start()
    for _ in range(45):
        if "yamibo.db" in dev.shell("run-as", pkg, "ls", "databases", check=False):
            # Avoid interrupting the app's first database migration or journal.
            time.sleep(4)
            break
        time.sleep(1)
    else:
        raise Problem("Debug cache unavailable")
    dev.shell("am", "force-stop", pkg)

    def put(path, content):
        # All remote paths are generated here; no user-supplied shell fragments.
        remote = "/data/local/tmp/yb-fixture.bin"
        with tempfile.TemporaryDirectory(dir=QA) as tmp:
            local = Path(tmp) / "input"
            local.write_bytes(content)
            execute(*dev.adb, "push", local, remote)
            dev.shell("run-as", pkg, "cp", remote, path)
            if int(dev.shell("run-as", pkg, "stat", "-c", "%s", path)) != len(content):
                raise Problem("Incomplete synthetic cache transfer")

    db = sqlite3.connect(":memory:")
    try:
        image = subprocess.check_output(
            [*dev.adb, "exec-out", "run-as", pkg, "cat", dbfile], timeout=30, creationflags=WINDOW
        )
        db.deserialize(image)
        if db.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
            raise Problem("Database not ready for cache preparation")
        now = int(dev.shell("date", "+%s")) * 1000
        for space, key, obj in pages():
            folder = "cache/yamibo_cache/" + space
            dev.shell("run-as", pkg, "mkdir", "-p", folder)
            put(f"{folder}/{key}.json", json.dumps(obj, ensure_ascii=False).encode())
            db.execute(
                "INSERT OR REPLACE INTO DiskCacheEntry(namespace,cacheKey,createdAt,lastAccessedAt) "
                "VALUES(?,?,?,?)",
                (space, key, now, now),
            )
        db.commit()
        output = db.serialize()
        put(dbfile, output)
        stored = subprocess.check_output(
            [*dev.adb, "exec-out", "run-as", pkg, "cat", dbfile], timeout=30, creationflags=WINDOW
        )
        if stored != output:
            raise Problem("Cache index differs after transfer")
        print(
            "Offline cache ready:",
            len(output),
            "bytes,",
            db.execute("SELECT count(*) FROM DiskCacheEntry").fetchone()[0],
            "entries",
            flush=True,
        )
        dev.shell("run-as", pkg, "cp", dbfile, "cache/yb-start.db")
    finally:
        db.close()
    dev.start()


def restore(dev):
    if not dev.owned:
        raise Problem("Never restore a personal device")
    dev.shell("am", "force-stop", dev.pkg)
    dev.shell("run-as", dev.pkg, "cp", "cache/yb-start.db", "databases/yamibo.db")
    dev.start()
