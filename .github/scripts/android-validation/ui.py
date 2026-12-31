"""Local emulator driver for instrumented P0 fixture build. All taps use UI node bounds."""

import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

serial = os.environ.get("ANDROID_SERIAL", "emulator-5582")
package = "me.thenano.yamibo.yamibo_app.debug"
activity = package + "/me.thenano.yamibo.yamibo_app.MainActivity"
root = Path(os.environ["P0_QA"])
folder = root / os.environ.get("P0_PHASE", "before")
folder.mkdir(parents=True, exist_ok=True)


def adb(*args):
    return subprocess.check_output(["adb", "-s", serial, *args], timeout=26)


def cmd(*args):
    return adb("shell", *args).decode("utf8", "replace")


def start(route, dark=False, reset=False):
    if reset:
        cmd("pm", "clear", package)
    route = route.replace("&", "~")
    assert re.fullmatch(r"[A-Za-z0-9=~._?/-]+", route)
    cmd(
        "am",
        "start",
        "--activity-single-top",
        "-W",
        "-n",
        activity,
        "--es",
        "case",
        route,
        "--ez",
        "dark",
        str(dark).lower(),
    )


def tree():
    for attempt in range(4):
        data = adb("exec-out", "uiautomator", "dump", "/dev/tty")
        if b"</hierarchy>" in data:
            return ET.fromstring(
                data[data.index(b"<?xml") : data.index(b"</hierarchy>") + 12]
            )
        time.sleep(0.6)
    raise RuntimeError(data[:250])


def label(node):
    return node.get("text") or node.get("content-desc") or ""


def bounds(node):
    return tuple(map(int, re.findall(r"-?\d+", node.get("bounds"))))


def summary(t):
    return " ".join(
        label(n)[:75]
        for n in t.iter("node")
        if label(n) and n.get("package") == package
    )


def dump(name, t=None):
    if t is None:
        t = tree()
    ET.ElementTree(t).write(folder / (name + ".xml"), encoding="utf-8")
    (folder / (name + ".png")).write_bytes(adb("exec-out", "screencap", "-p"))
    print(name, summary(t)[:340], flush=True)
    return t


def tapnode(n):
    x, y, X, Y = bounds(n)
    assert X > x and Y > y
    cmd("input", "tap", str((x + X) // 2), str((y + Y) // 2))
    time.sleep(0.45)


def scroll(t, down=True):
    choices = [bounds(n) for n in t.iter("node") if n.get("scrollable") == "true"]
    if not choices:
        return False
    x, y, X, Y = max(choices, key=lambda r: r[3] - r[1])
    a = y + int((Y - y) * 0.77)
    b = y + int((Y - y) * 0.28)
    if not down:
        a, b = b, a
    cmd("input", "swipe", str((x + X) // 2), str(a), str((x + X) // 2), str(b), "420")
    time.sleep(0.48)
    return True


def seek(pattern, index=0, timeout=13, can_scroll=False):
    end = time.monotonic() + timeout
    scrolled = 0
    while True:
        t = tree()
        nodes = [
            n
            for n in t.iter("node")
            if n.get("package") == package and re.search(pattern, label(n))
        ]
        if len(nodes) > index:
            return t, nodes[index]
        if can_scroll and scrolled < 4 and scroll(t):
            scrolled += 1
            continue
        if time.monotonic() > end:
            dump("failure", t)
            raise AssertionError(pattern + " missing: " + summary(t)[:410])
        time.sleep(0.35)


def tap(pattern, index=0):
    t, n = seek(pattern, index, can_scroll=True)
    tapnode(n)


def wait(pattern, name=None):
    t, _ = seek(pattern)
    if name:
        dump(name, t)
    return t


def back():
    cmd("input", "keyevent", "4")
    time.sleep(0.6)


def field(index, value):
    t = tree()
    options = [n for n in t.iter("node") if n.get("class") == "android.widget.EditText"]
    tapnode(options[index])
    cmd("input", "text", value)
    if "mInputShown=true" in cmd("dumpsys", "input_method"):
        back()


def fail(name=""):
    path = root / "fail.txt"
    path.write_text(name, encoding="ascii")


if __name__ == "__main__":
    if len(sys.argv) > 1:
        start(sys.argv[1], "dark" in sys.argv)
        time.sleep(3)
    dump("current")
