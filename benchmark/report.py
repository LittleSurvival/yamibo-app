"""HTML is a standalone view. Keep the CSV as the canonical observation log."""

import csv
import json
import math

from .common import ROOT, Problem, digest
from .recorder import HEADER


def extract(path):
    buckets = {}
    with path.open(encoding="utf-8-sig", newline="") as stream:
        rows = csv.DictReader(stream)
        if rows.fieldnames != HEADER:
            raise Problem("Unsupported CSV schema")
        for r in rows:
            key = (r["variant"], int(r["iteration"]), r["phase"], r["attempt"])
            item = buckets.setdefault(
                key,
                dict(
                    v=key[0],
                    n=key[1],
                    phase=key[2],
                    attempt=int(key[3]),
                    frames=[],
                    pss=[],
                    swipes=0,
                    body=None,
                    rejected=0,
                    state="partial",
                ),
            )
            metric = r["metric"]
            if metric == "iteration_end":
                item["state"] = r["status"]
            if metric == "invalid_frame_timestamp" and r["value"]:
                item["rejected"] += int(r["value"])
            if r["status"] != "ok" or not r["value"]:
                continue
            val = float(r["value"])
            if not math.isfinite(val):
                raise Problem("Non-finite sample")
            if metric == "frame_duration":
                item["frames"].append([int(r["t_ns"]), val, None, r["window"], int(r["seq"])])
            elif metric == "frame_deadline_budget":
                if item["frames"] and item["frames"][-1][0] == int(r["t_ns"]):
                    item["frames"][-1][2] = val
            elif metric == "pss":
                item["pss"].append(val)
            elif metric == "body_observed":
                item["body"] = val
                item["bodySeq"] = int(r["seq"])
            elif metric == "swipe_sent":
                item["swipes"] += 1
    for item in buckets.values():
        # The final poll can add an older, previously incomplete frame.
        item["frames"].sort(key=lambda row: row[0])
    return list(buckets.values())


def render(folder, meta):
    if meta.get("raw_sha256") and digest(folder / "raw.csv") != meta["raw_sha256"]:
        raise Problem("CSV differs from the recorded run. Re-download the original data.")
    payload = json.dumps(
        {"meta": meta, "runs": extract(folder / "raw.csv")}, ensure_ascii=False, allow_nan=False
    ).replace("<", r"\u003c")
    template = (ROOT / "benchmark/dashboard.html").read_text(encoding="utf-8")
    if template.count('"__YB_PAYLOAD__"') != 1:
        raise Problem("Report template must contain one data placeholder")
    (folder / "report.html").write_text(
        template.replace('"__YB_PAYLOAD__"', payload), encoding="utf-8"
    )
