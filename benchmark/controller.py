"""Find existing UI nodes. Never write hierarchy text to disk or the exported log."""

import re
import time
from xml.etree import ElementTree as ET

from .common import ROOT, Problem, execute, read


def scenario():
    return read(ROOT / "scenarios/reader/long_thread.yaml")


def hierarchy(raw, pkg):
    start = raw.find("<hierarchy")
    end = raw.rfind("</hierarchy>")
    if start < 0 or end < 0:
        return []
    try:
        tree = ET.fromstring(raw[start : end + 12])
    except ET.ParseError:
        return []
    rows = []
    for node in tree.iter("node"):
        if node.get("package") != pkg:
            continue
        box = tuple(map(int, re.findall(r"-?\d+", node.get("bounds", ""))))
        if len(box) != 4 or box[2] <= box[0] or box[3] <= box[1]:
            continue
        rows.append(
            (
                node.get("text") or node.get("content-desc", ""),
                box,
                node.get("scrollable") == "true",
            )
        )
    return rows


def find(rows, text):
    hits = [box for label, box, _ in rows if label.strip() == text]
    if len(hits) > 1:
        raise Problem("Ambiguous target; no tap sent")
    return hits[0] if hits else None


def anchor(rows, marker):
    return [(text[:60], box[1], box[3]) for text, box, _ in rows if marker in text]


class Reader:
    def __init__(self, dev, opts):
        self.dev = dev
        self.opts = opts
        self.spec = scenario()
        self.title = opts.thread or self.spec["thread"]
        self.marker = opts.body or self.spec["body"]

    def tree(self):
        raw = execute(
            *self.dev.adb,
            "exec-out",
            "uiautomator",
            "dump",
            "/dev/tty",
            timeout=max(15, self.opts.timeout_s),
            check=False,
        )
        if self.dev.owned and "<hierarchy" not in raw:
            self.dev.shell("uiautomator", "dump", "/sdcard/yb.xml", check=False)
            raw = self.dev.shell("cat", "/sdcard/yb.xml", check=False)
        return hierarchy(raw, self.dev.pkg)

    def await_tree(self, predicate, message):
        deadline = time.monotonic() + self.opts.timeout_s
        while time.monotonic() < deadline:
            rows = self.tree()
            if rows and predicate(rows):
                return rows
            time.sleep(0.2)
        if self.dev.owned:
            info = [(name[:28], box) for name, box, _ in rows if name][:10]
            print("Disposable AVD UI", self.dev.foreground(), len(rows), info, flush=True)
            db = self.dev.shell("run-as", self.dev.pkg, "ls", "-l", "databases", check=False)
            home = self.dev.shell(
                "run-as", self.dev.pkg, "ls", "cache/yamibo_cache/home_page", check=False
            )
            print("Database files", db, "home entries", len(home.splitlines()), flush=True)
            errors = self.dev.shell(
                "logcat -d -t 2500 | grep -E 'DiskCacheImpl|database corrupt|SQLiteException|FATAL EXCEPTION|MissingFieldException' | tail -6",
                check=False,
            )
            print("Disposable diagnostics", errors[:600], flush=True)
        raise Problem(message)

    def tap(self, box):
        left, top, right, bottom = box
        self.dev.require_focus()
        self.dev.shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))

    def prepare(self):
        board = self.spec["board"] if self.dev.owned else self.opts.board
        rows = self.await_tree(
            lambda rows: find(rows, self.title) or (board and find(rows, board)),
            "Open the forum with the requested thread visible",
        )
        if not find(rows, self.title):
            self.tap(find(rows, board))
            rows = self.await_tree(lambda rows: find(rows, self.title), "Thread not found on board")
        if anchor(rows, self.marker):
            raise Problem("Expected a listing, found body marker already visible")
        return find(rows, self.title)

    def perform(self, box, rec):
        rec.mark("open")
        self.dev.require_focus()
        left, top, right, bottom = box
        rec.log.emit("tap_requested", 1, "count")
        started = time.monotonic_ns()
        self.dev.shell("input", "tap", str((left + right) // 2), str((top + bottom) // 2))
        rows = self.await_tree(
            lambda rows: anchor(rows, self.marker), "Expected post body not observed"
        )
        rec.log.emit("body_observed", (time.monotonic_ns() - started) / 1e6, "ms")
        rec.check()
        surfaces = [box for _, box, scroll in rows if scroll]
        if not surfaces:
            raise Problem("No scrolling surface; check reader mode")
        x1, y1, x2, y2 = max(surfaces, key=lambda b: (b[2] - b[0]) * (b[3] - b[1]))
        gesture = self.spec["swipe"]
        x = str(int(x1 + (x2 - x1) * gesture["x"]))
        y = [str(int(y1 + (y2 - y1) * gesture[key])) for key in ("from", "to")]
        if self.dev.owned and "01.01" not in anchor(rows, self.marker)[0][0]:
            raise Problem("Unexpected starting floor")
        rec.mark("scroll")
        for i in range(self.opts.swipes):
            rec.check()
            self.dev.require_focus()
            rec.log.emit("swipe_requested", i + 1, "count")
            self.dev.shell("input", "swipe", x, y[0], x, y[1], str(self.opts.swipe_ms))
            rec.log.emit("swipe_sent", i + 1, "count")
        final = self.await_tree(
            lambda r: anchor(r, self.marker) != anchor(rows, self.marker)
            and (anchor(r, self.marker) or (not self.dev.owned and any(s for _, _, s in r))),
            "No verified scrolling progress",
        )
        if self.dev.owned and not anchor(final, self.marker):
            raise Problem("Unexpected scroll destination")
        rec.log.emit("scroll_verified", 1, "bool")
        rec.mark("settled")

    def back(self):
        self.dev.require_focus()
        self.dev.shell("input", "keyevent", "BACK")
        self.await_tree(
            lambda r: find(r, self.title) and not anchor(r, self.marker),
            "Could not restore forum listing",
        )


def manual(rec, duration):
    rec.log.emit("manual_begin", duration, "s")
    deadline = time.monotonic() + duration
    while time.monotonic() < deadline:
        rec.stop.wait(max(0, min(0.25, deadline - time.monotonic())))
        rec.check()
    rec.log.emit("manual_end", duration, "s")
