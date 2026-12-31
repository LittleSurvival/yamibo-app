"""Materialize SDK and plugin test documents in P0_QA. No production traffic."""

import os
import subprocess
import sys
from pathlib import Path

sdk, plugins = sys.argv[1:]
samples = Path(os.environ["P0_QA"]) / "samples"
samples.mkdir(parents=True, exist_ok=True)


def read(repo, revision, path):
    return subprocess.check_output(["git", "-C", repo, "show", f"{revision}:{path}"])


for name in (
    "app-session-member",
    "forum-index",
    "forum-display",
    "viewthread",
    "newthread-compose",
    "edit-form",
    "profile",
    "profile-editor",
    "friend-requests",
    "friend-owner",
    "friend-form",
    "friend-blacklist",
    "blog-list",
    "space-thread",
    "pm",
    "pm-announcement",
    "pm-announcements",
    "pm-group",
    "pm-conversations",
):
    data = read(sdk, "v2.0.5", f"library/src/jvmTest/resources/v1test/{name}.json")
    (samples / f"{name}.json").write_bytes(data)
(samples / "avatar.json").write_bytes(
    read(
        plugins, "9bf892c2", "docs/api-response/v1/home/spacecp/avatar/get/success.json"
    )
)
