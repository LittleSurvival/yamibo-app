"""Record existing UI entry points. Run on the baseline using the same local server and device."""

import time

from ui import dump, field, start, tap, wait


def original(dark):
    for r, match, name, idx in [
        ("inbox", "發消息", "compose", 0),
        ("inbox", "^sample$", "group", 2),
        ("announcements", "^sample$", "announcement", 1),
        ("post", "^下載$", "attachment", 0),
        ("friends", "好友申請", "requests", 0),
        ("friends", "^管理$", "manage", 0),
        ("editor", None, "editor", 0),
        ("blogs", None, "blogs", 0),
        ("profile", "編輯個人資料", "profile", 0),
        ("profile", "更換頭像", "avatar", 0),
    ]:
        start(r, dark)
        time.sleep(1.35)
        if match:
            tap(match, idx)
        time.sleep(1)
        dump(("dark-" if dark else "light-") + name)


def ambiguous(dark, route="editor"):
    prefix = ("dark-" if dark else "light-") + route
    start(route, dark)
    time.sleep(1.8)
    wait("發布", prefix)
    if route == "editor":
        field(0, "LocalQATitle")
    field(1 if route == "editor" else 0, "ThisIsLocalFixturePostContent123")
    tap("^發布$")
    time.sleep(1)
    dump(prefix + "-response")


if __name__ == "__main__":
    for dark in (False, True):
        original(dark)
        ambiguous(dark)
