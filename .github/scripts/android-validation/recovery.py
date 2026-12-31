"""Failure simulation for the P0 fixture, including the safe file export hand-off."""

import time

from cases import announcement, cp, group, mark, open_entry, space
from ui import (
    back,
    bounds,
    cmd,
    dump,
    fail,
    field,
    label,
    root,
    seek,
    start,
    summary,
    tap,
    wait,
)

retry_matrix = [
    ("profile", cp + "profile", "profile-editor", "交友目的"),
    ("avatar", cp + "avatar", "avatar", "選擇圖片"),
    ("requests", cp + "friend&op=request", "friend-requests", "接受申請"),
    ("add", cp + "friend&op=add&uid=3", "friend-form", "送出好友申請"),
    ("group", group, "pm-group", "^sample$"),
    ("announcement", announcement, "pm-announcement", "刪除公告"),
    ("blogs", space + "blog&view=all&order=hot&page=4", "blog-list", "第4頁"),
    (
        "replies",
        space + "thread&uid=3&type=reply&view=me&page=5",
        "space-thread",
        "第5頁",
    ),
]


def retry(dark=False, selected=None):
    errors = []
    for name, route, fixture, success in retry_matrix:
        if selected and name not in selected:
            continue
        prefix = mark(dark, name)
        if dark and fixture in ("space-thread", "blog-list"):
            route = route.replace("page=4", "page=6").replace("page=5", "page=7")
            success = success.replace("4", "6").replace("5", "7")
        try:
            fail(fixture)
            start(route, dark)
            time.sleep(1.6)
            t = wait("重試", prefix + "-error")
            if name == "announcement":
                assert "刪除公告" not in summary(t)
            fail()
            tap("^重試$")
            t = wait(success, prefix + "-recovered")
            assert "載入失敗" not in summary(t)
        except (AssertionError, RuntimeError) as e:
            print(name, "FAIL", str(e)[:150], flush=True)
            errors.append(name)
        finally:
            fail()
    return errors


def compose_self(dark=False):
    start(cp + "pm", dark)
    wait("收件人 UID")
    field(0, "2")
    wait("請輸入其他會員的有效 UID", mark(dark, "self-error"))
    back()


def delivery(dark=False):
    start(announcement, dark)
    wait("刪除公告")
    tap("刪除公告")
    wait("無法復原", mark(dark, "delete-confirm"))
    back()
    tap("^關閉$")
    wait("系統消息", mark(dark, "delivery-closed"))


def download(dark=False):
    prefix = mark(dark, "attachment")
    open_entry("attachment", "post", "下載原檔", dark)
    fail("attachment")
    try:
        tap("下載原檔")
        wait("重新載入樓層", prefix + "-error")
    finally:
        fail()
    tap("下載原檔")
    time.sleep(2)
    t = dump(prefix + "-picker")
    assert any(
        label(n) == "SAVE" and "documentsui" in n.get("package", "")
        for n in t.iter("node")
    )
    back()
    wait("下載原檔", prefix + "-returned")
    back()


def compare_footer(dark=False):
    start("post", dark)
    time.sleep(1.6)
    tap("^下載$")
    t = wait("下載原檔", mark(dark, "attachment-footer"))
    back()
    tap("^example.txt$")
    inline = wait("下載原檔", mark(dark, "attachment"))
    assert summary(t) == summary(inline)
    back()


def attachment_options(dark=False):
    start("post", dark)
    time.sleep(1.6)
    _, n = seek("^example.txt$")
    x, y, X, Y = bounds(n)
    a, b = str((x + X) // 2), str((y + Y) // 2)
    cmd("input", "swipe", a, b, a, b, "800")
    wait("附件選項", mark(dark, "attachment-menu"))
    tap("在應用內開啟連結")
    wait("下載原檔", mark(dark, "attachment-from-menu"))
    back()


def scoped_links(dark):
    for mode, expected in [("mismatch", "附件選項"), ("nested", "下載原檔")]:
        marker = root / (mode + ".txt")
        marker.touch()
        try:
            start("forum.php?mod=viewthread&tid=3&ordertype=1", dark)
            time.sleep(1.8)
            tap("^example.txt$")
            wait(expected, mark(dark, mode))
            back()
        finally:
            marker.unlink(missing_ok=True)
    start("post", dark)
    time.sleep(1.7)
    _, node = seek("撰寫私訊")
    x, y, X, Y = bounds(node)
    # HTML links are left-aligned in a full-width text node.
    cmd("input", "tap", str(x + min((X - x) // 2, Y - y)), str((Y + y) // 2))
    wait("收件人 UID", mark(dark, "html-compose"))
    back()


if __name__ == "__main__":
    for dark in (False, True):
        assert not retry(dark)
        compose_self(dark)
        delivery(dark)
        compare_footer(dark)
        attachment_options(dark)
        download(dark)
        scoped_links(dark)
