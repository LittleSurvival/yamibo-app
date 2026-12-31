"""P0 entry, fallback and recovery scenarios using the local REST fixture only."""

import time

from ui import back, dump, fail, field, label, root, start, summary, tap, wait

cp = "home.php?mod=spacecp&ac="
space = "home.php?mod=space&do="
group = space + "pm&subop=view&plid=20&type=1"
announcement = space + "pm&subop=viewg&pmid=5"
reply = "forum.php?mod=post&action=reply&fid=2&tid=3"
edit = "forum.php?mod=post&action=edit&fid=2&tid=3&pid=3"
entries = [
    ("profile", cp + "profile", "交友目的"),
    ("avatar", cp + "avatar", "選擇圖片"),
    ("requests", cp + "friend&op=request", "接受申請"),
    ("compose", cp + "pm", "收件人 UID"),
    ("group", group, "^sample$"),
    ("announcement", announcement, "刪除公告"),
    ("blogs", space + "blog&view=me", "REST API blog"),
    ("attachment", "post", "下載原檔"),
    ("hot", space + "blog&view=all&order=hot&page=2", "第2頁"),
    (
        "replies",
        space + "thread&uid=3&view=me&type=reply&page=2",
        "Other Member - Ta的回覆",
    ),
    ("my-replies", space + "thread&view=me&type=reply&page=2", "第2頁"),
    ("note", cp + "friend&op=editnote&uid=3", "修改好友備註"),
    ("friend-group", cp + "friend&op=changegroup&uid=3", "變更好友分組"),
    ("add", cp + "friend&op=add&uid=3", "加為好友|好友申請|驗證"),
    ("section", cp + "profile&op=info", "个人信息"),
    ("thread", space + "thread&view=me&type=thread", "我的主題"),
    ("friend-blogs", space + "blog&view=we", "REST API blog"),
    ("announcements", space + "pm&filter=announcepm", "系統消息"),
    ("blacklist", space + "friend&view=blacklist", "解除封鎖"),
    ("online", space + "friend&view=online&type=member", "Fixture note"),
    ("visitors", space + "friend&view=visitor", "Fixture note"),
    ("traces", space + "friend&view=trace", "Fixture note"),
    ("pm-list-page", space + "pm&view=inbox&page=2", "第2頁"),
    ("group-page", group + "&page=2", "第2頁"),
    ("announcements-page", space + "pm&filter=announcepm&page=2", "第2頁"),
    ("peer-blogs", space + "blog&uid=3&view=me&page=3", "第3頁"),
]


def mark(dark, name):
    return ("dark-" if dark else "light-") + name


def open_entry(name, route, expected, dark):
    start(route, dark)
    time.sleep(1.45)
    if name == "attachment":
        tap("^example.txt$")
    t = wait(expected)
    text = summary(t)
    assert "載入失敗" not in text and "伺服器回傳的資料格式有誤" not in text, text
    # The navigation title and active tab must agree even if the list is empty.
    title = {
        "my-replies": "我的回覆",
        "friend-blogs": "好友的日志",
        "hot": "隨便看看",
    }.get(name)
    if title:
        assert sum(label(n) == title for n in t.iter("node")) >= 2, text
    if name == "replies":
        assert "第2頁" in text, text
    return dump(mark(dark, name), t)


def links(dark=False, selected=None):
    fail()
    errors = []
    for name, route, expected in entries:
        if selected and name not in selected:
            continue
        try:
            open_entry(name, route, expected, dark)
        except (AssertionError, RuntimeError) as e:
            print(name, "FAIL", str(e)[:180], flush=True)
            dump(mark(dark, name + "-fail"))
            errors.append(name)
    print("Failed cases", errors, flush=True)
    return errors


def review(dark, mode="editor"):
    dest = dict(editor="editor", draft="editor", reply=reply, edit=edit)[mode]
    prefix = mark(dark, mode)
    if mode == "draft":
        (root / "draft.txt").touch()
    else:
        (root / "draft.txt").unlink(missing_ok=True)
    start(dest, dark)
    time.sleep(1.65)
    wait("儲存" if mode == "edit" else "發布", prefix)
    if mode in ("editor", "draft"):
        field(0, "LocalQATitle")
    field(0 if mode == "reply" else 1, "ThisIsLocalFixturePostContent123")
    tap(dict(draft="^儲存草稿$", edit="^儲存$").get(mode, "^發布$"))
    t = wait("到網站核對", prefix + "-response")
    assert not any(label(n) == "發布" for n in t.iter("node"))
    if mode == "draft":
        (root / "draft.txt").unlink(missing_ok=True)
        assert not any(label(n) == "核對狀態" for n in t.iter("node"))
        return
    tap("^核對狀態$")
    time.sleep(2)
    t = wait(
        "版面資訊" if mode == "editor" else "原生連結測試", prefix + "-destination"
    )
    assert "載入失敗" not in summary(t)
    back()
    t = wait("已核對，重新載入表單", prefix + "-back")
    assert "ThisIsLocalFixturePostContent123" in summary(t)
    tap("已核對，重新載入表單")
    wait("儲存" if mode == "edit" else "發布", prefix + "-reload")


if __name__ == "__main__":
    errors = [(dark, name) for dark in (False, True) for name in links(dark)]
    if errors:
        raise AssertionError(errors)
    for dark in (False, True):
        for mode in ("editor", "reply", "edit", "draft"):
            review(dark, mode)
