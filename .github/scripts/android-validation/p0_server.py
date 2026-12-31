"""Run with Python 3.11+ and a samples folder containing yamibo-api 2.0.5 JVM v1test samples
and avatar.json from the App-only REST plugin (docs/api-response/v1/home/spacecp/avatar/get/success.json).
Only binds to loopback. Connect emulator via 10.0.2.2:18781.
"""

import json
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

root = Path(sys.argv[1])
member = dict(
    uid=2,
    username="Example",
    groupid=12,
    is_logged_in=True,
    is_moderator=False,
    is_admin=False,
)
file_bytes = b"Yamibo local test file\n"
site = "https://bbs.yamibo.com"
attachment = "forum.php?mod=attachment&aid=1"


def sample(name, q):
    doc = json.loads((root / (name + ".json")).read_text(encoding="utf8"))
    data = doc["data"]
    if "viewer" in data:
        data["viewer"].update(member)
    if name in {
        "profile-editor",
        "friend-requests",
        "friend-owner",
        "friend-form",
        "newthread-compose",
        "edit-form",
        "pm-conversations",
        "pm-announcements",
        "forum-display",
        "viewthread",
        "avatar",
    }:
        data["formhash"] = "a1b2c3d4"
    if "pagination" in data and q.get("page", "").isdigit():
        page = int(q["page"])
        data["pagination"]["page"] = page
        if page > 1:
            data["pagination"].update(
                total_pages=page, total=page * data["pagination"].get("page_size", 20)
            )
    if name == "app-session-member":
        data["user"].update(uid=2, username="Example")
    if name == "profile":
        data["user"].update(uid=2, username="Example")
        foreign = q.get("uid") not in (None, "2")
        if foreign:
            data["user"].update(uid=int(q["uid"]), username="Other Member")
        data["permissions"].update(
            is_self=not foreign, can_send_private_message=foreign
        )
    if name == "profile-editor" and "op" in q:
        group = q["op"]
        data["groups"] = [g for g in data["groups"] if g["op"] == group]
        data["fields"] = [f for f in data["fields"] if f["group"] == group]
        if group != "info":
            for k in ["signature", "signature_raw", "customstatus"]:
                data.pop(k, None)
    if name == "friend-owner" and q.get("view") not in (None, "me"):
        data["type"] = q["view"]
    if name == "space-thread":
        data["user"].update(uid=int(q.get("uid", 2)), username="Example")
        if q.get("type") == "reply":
            data.update(type="reply", threads=[], replies=[])
    if name == "newthread-compose":
        data.update(special=0, threadtype_required=False)
        data["captcha"].update(
            seccode=False, seccodehash="", seccode_url="", seccodemodid=""
        )
        if q.get("action") == "reply":
            data.update(
                operation="reply",
                thread=dict(
                    fid=2,
                    tid=3,
                    subject="Local reply",
                    url=site + "/forum.php?mod=viewthread&tid=3",
                ),
                quote=None,
            )
        elif (root.parent / "draft.txt").exists():
            data["draft"] = dict(allow_save=True, max_count=4)
    if name == "edit-form":
        data["thread"].update(tid=3, fid=2, special=0)
        data["post"].update(
            pid=3, subject="Local subject", message="Local post to edit"
        )
    if name == "viewthread":
        data["thread"]["subject"] = "原生附件測試"
        data["pagination"].update(
            order_type=int(q.get("ordertype", 0)),
            is_single_post="viewpid" in q,
            viewpid=int(q.get("viewpid", 0)),
        )
        post = data["posts"][0]
        post.update(
            can_edit=True,
            can_get_edit_form=True,
            subject="原生附件測試",
            attachment_ids=[1],
            image_ids=[],
            comments=[],
            comment_count=0,
        )
        post["message"] = (
            '<p>原生連結測試</p><ul class="post_attlist"><li>'
            '<a href="forum.php?mod=attachment&amp;aid=1"><span class="link">example.txt</span></a></li></ul>'
            '<p><a href="home.php?mod=spacecp&amp;ac=pm">撰寫私訊</a></p>'
        )
        post["attachments"][0].update(
            is_image=False,
            filename="example.txt",
            ext="txt",
            filesize=len(file_bytes),
            filesize_text=str(len(file_bytes)) + " B",
            download_url=site + "/" + attachment,
            api_download_url=site + "/source/plugin/yami_restful_api/v1/" + attachment,
            source_url="",
            api_source_url="",
            thumbnail_url="",
            api_thumbnail_url="",
        )
        if (root.parent / "nested.txt").exists():
            post["message"] = "<blockquote>" + post["message"] + "</blockquote>"
        if (root.parent / "mismatch.txt").exists():
            post["message"] = post["message"].replace("aid=1", "aid=99")
    if name == "forum-display":
        data["permissions"]["can_post_thread"] = True
    if name == "blog-list":
        data["user"].update(uid=int(q.get("uid", 2)), username="Example")
        data["scope"] = dict(we="friend", me="me", all="all").get(q.get("view"), "me")
        data["order"] = "hot" if q.get("order") == "hot" else "latest"
    return json.dumps(doc, ensure_ascii=False).encode()


class Mock(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def send(self, content, status=200, mime="application/json", extra=None):
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(content)))
        if mime == "application/octet-stream":
            self.send_header(
                "Content-Disposition", 'attachment; filename="example.txt"'
            )
        if extra:
            self.send_header(*extra)
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(content)

    def failure(self):
        self.send(
            b'{"success":false,"api_version":"1.0","error":{"code":"fixture_unavailable","message":"Local QA failure"}}',
            503,
        )

    def do_POST(self):
        self.rfile.read(int(self.headers.get("Content-Length", 0)))
        # Simulate an ambiguous write without storing data.
        self.failure()

    def do_GET(self):
        url = urlsplit(self.path)
        q = {k: v[0] for k, v in parse_qs(url.query).items()}
        mod = q.get("mod", "index")
        name = mod
        if mod == "spacecp":
            name = dict(
                appsession="app-session-member",
                avatar="avatar",
                profile="profile-editor",
                friend="friend-requests",
                blog="blog-editor",
            ).get(q.get("ac"))
            if q.get("ac") == "friend" and q.get("op") == "add":
                name = "friend-form"
        elif mod == "space":
            name = dict(
                profile="profile",
                thread="space-thread",
                blog="blog-list",
                friend="friend-owner",
                notice="notice",
                favorite="favorite",
            ).get(q.get("do"))
            if q.get("do") == "friend" and q.get("view") == "blacklist":
                name = "friend-blacklist"
            if q.get("do") == "pm":
                if q.get("subop") == "viewg":
                    name = "pm-announcement"
                elif q.get("subop") == "view":
                    name = "pm-group" if q.get("plid") else "pm"
                elif q.get("filter") == "announcepm":
                    name = "pm-announcements"
                else:
                    name = "pm-conversations"
        elif mod == "post":
            name = "edit-form" if q.get("action") == "edit" else "newthread-compose"
        elif mod == "redirect":
            name = "viewthread"
        elif mod == "forumdisplay":
            name = "forum-display"
        elif mod == "index":
            name = "forum-index"
        if (root.parent / "fail.txt").exists() and name == (
            root.parent / "fail.txt"
        ).read_text().strip():
            return self.failure()
        if mod == "attachment":
            if self.headers.get("Range"):
                return self.send(
                    file_bytes,
                    206,
                    "application/octet-stream",
                    (
                        "Content-Range",
                        f"bytes 0-{len(file_bytes) - 1}/{len(file_bytes)}",
                    ),
                )
            return self.send(file_bytes, 200, "application/octet-stream")
        if (
            name
            and re.fullmatch("[a-z-]+", name)
            and (root / (name + ".json")).exists()
        ):
            return self.send(sample(name, q))
        self.failure()


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 18781), Mock).serve_forever()
