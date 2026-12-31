"""Optional browser acceptance check. The shipped runner has no browser dependency."""

import argparse
from collections import Counter, defaultdict
import csv
from hashlib import file_digest
import json
from math import ceil
from pathlib import Path
import re
import statistics
import sys

ROOT = Path(__file__).resolve().parents[1]


def csv_rows(folder, meta):
    path = folder / "raw.csv"
    with path.open("rb") as stream:
        assert file_digest(stream, "sha256").hexdigest() == meta["raw_sha256"]
    with path.open("r", encoding="utf-8-sig", newline="") as stream:
        rows = list(csv.DictReader(stream))
    assert all(row["run_id"] == meta["run_id"] for row in rows)

    def key(row):
        return row["variant"], row["phase"], row["iteration"], row["attempt"]

    accepted = {
        key(row)
        for row in rows
        if row["metric"] == "iteration_end"
        and (
            row["status"] == "ok"
            or (row["status"] == "stopped" and meta["config"]["mode"] == "record")
        )
    }
    grouped = defaultdict(list)
    for row in rows:
        grouped[key(row)].append(row)
    for identity, batch in grouped.items():
        assert [int(r["seq"]) for r in batch] == list(range(1, len(batch) + 1)), identity
        if identity not in accepted:
            continue
        valid = [r for r in batch if r["status"] == "ok"]
        stamps = [r["t_ns"] for r in valid if r["metric"] == "frame_duration"]
        assert len(set(stamps)) == len(stamps), identity
        if batch[-1]["status"] == "ok":
            assert batch[-1]["metric"] == "iteration_end"
            assert len(stamps) == int(batch[-1]["value"]) > 0, identity
        if meta["config"]["mode"] != "record":
            metrics = Counter(r["metric"] for r in valid)
            assert metrics["body_observed"] == metrics["scroll_verified"] == 1, identity
            assert metrics["swipe_sent"] == meta["config"]["swipes"], identity
    if meta["status"] == "passed":
        assert len(accepted) == meta["completed"] == meta.get("planned", meta["completed"])
    return [r for r in rows if key(r) in accepted and r["status"] == "ok"]


def validate_sample(page, rows, metric, window):
    body = metric == "body_observed"
    dist = page.locator("#distribution")
    if not dist.is_disabled():
        dist.select_option("body" if body else "frame")
    expected = [
        r
        for r in rows
        if r["metric"] == metric and (body or window == "all" or r["window"] == window)
    ]
    for version in ("A", "B"):
        samples = [r for r in expected if r["variant"] == version]
        bars = page.locator(f'#hist [data-variant="{version}"]')
        count = bars.evaluate_all(
            "(elements) => elements.reduce((n, b) => n + Number(b.dataset.count), 0)"
        )
        assert len(samples) == count, (version, window, metric, len(samples), count)
        if not count:
            continue
        values = sorted(float(r["value"]) for r in samples)
        if version == "B" and not body:
            cards = page.locator("#cards strong").all_text_contents()
            assert int(cards[0]) == count
            for idx, fraction in enumerate((0.5, 0.95), 1):
                assert abs(float(cards[idx]) - values[ceil(fraction * count) - 1]) <= 0.05001
        if body and page.is_visible("#compare"):
            column = 1 if version == "A" else 2
            median = page.locator("#delta tr").first.locator("td").nth(column)
            assert abs(float(median.inner_text()) - statistics.median(values)) <= 0.00501
        bars.last.press("Enter")
        button = page.locator("#selection button").first
        label = button.inner_text()
        match = re.match(r"([AB]) / (\d+) +#(\d+) · ([\d.]+) ms", label)
        assert match and match[1] == version, label
        assert any(
            r["iteration"] == match[2]
            and r["seq"] == match[3]
            and abs(float(r["value"]) - float(match[4])) < 0.00501
            for r in samples
        ), label
        button.click()
        assert page.locator("#round option:checked").inner_text() == f"{version} / {match[2]}"


def verify(browser, run_id, screenshot):
    if not re.fullmatch(r"\d{8}-\d{6}-[0-9a-f]{8}", run_id):
        raise ValueError("Expected a run ID")
    folder = ROOT / ".tmp/qa/benchmark" / run_id
    meta = json.loads((folder / "details/manifest.json").read_text(encoding="utf8"))
    assert meta["run_id"] == run_id and meta["status"] != "running"
    rows = csv_rows(folder, meta)
    manual = meta["config"]["mode"] == "record"
    errors = []
    ctx = browser.new_context(offline=True)
    page = ctx.new_page()
    page.set_default_timeout(5000)
    page.on("pageerror", lambda exc: errors.append(str(exc)))
    page.on(
        "request", lambda req: errors.append(req.url) if not req.url.startswith("file:") else None
    )
    try:
        page.goto((folder / "report.html").as_uri())
        assert page.locator("#status").inner_text().startswith(meta["status"].upper())
        for width in (360, 1152):
            page.set_viewport_size({"width": width, "height": 900})
            page.evaluate(
                "() => new Promise(ok => requestAnimationFrame(() => requestAnimationFrame(() => ok(true))))"
            )
            phases = ["measure"] if manual else ["warmup", "measure"]
            for phase in phases:
                if not manual:
                    page.select_option("#phase", phase)
                selected = [r for r in rows if r["phase"] == phase]
                windows = ["all"] if manual else ["all", "open", "scroll"]
                for window in windows:
                    if not manual:
                        page.select_option("#window", window)
                    validate_sample(page, selected, "frame_duration", window)
                if not manual:
                    validate_sample(page, selected, "body_observed", "scroll")
                    page.select_option("#distribution", "frame")
                    page.select_option("#window", "scroll")
                for axes in ("6", "8"):
                    page.select_option("#axes", axes)
                    assert page.locator("#radar").inner_html()
                    assert page.evaluate("document.documentElement.scrollWidth") == width
                if not selected:
                    assert not page.locator("#hist rect").count()
        assert not errors, errors
        if screenshot:
            page.reload()
            page.select_option("#axes", "8")
            page.evaluate("document.activeElement.blur()")
            page.screenshot(path=str(folder / "details/preview.png"), full_page=True)
        print(f"{run_id} verified offline · {meta['status']} · {len(rows)} accepted CSV rows")
    finally:
        ctx.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run_ids", nargs="+")
    parser.add_argument("--screenshot", action="store_true")
    parser.add_argument("--browser", default="chrome", choices=("chrome", "msedge", "chromium"))
    args = parser.parse_args()
    if not __debug__:
        parser.error("This test uses assertions. Run without -O.")
    try:
        from playwright.sync_api import sync_playwright
    except ImportError:
        sys.exit("This optional check needs Playwright. See README.md")
    with sync_playwright() as pw:
        options = (
            {}
            if args.browser == "chromium"
            else dict(
                channel=args.browser,
                ignore_default_args=["--headless=old"],
                args=["--headless=new"],
            )
        )
        with pw.chromium.launch(**options) as browser:
            for run_id in args.run_ids:
                verify(browser, run_id, args.screenshot)


if __name__ == "__main__":
    main()
