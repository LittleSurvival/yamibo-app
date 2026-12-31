"""One runner for CLI and Actions. Build and collect outside the product checkout."""

import os
import platform

from . import fixture
from .cli import DEFAULTS
from .common import OUT, ROOT, Problem, digest, execute, save
from .controller import Reader, manual, scenario
from .recorder import Journal, Recorder
from .targets import build, target


def schedule(opts):
    for i in range(opts.warmup + opts.runs):
        phase = "warmup" if i < opts.warmup else "measure"
        num = i + 1 if phase == "warmup" else i + 1 - opts.warmup
        order = ("AB" if (num - 1) % 4 in (0, 3) else "BA") if opts.base else "B"
        for variant in order:
            yield variant, num, phase


def measure(opts, dev, journal):
    if opts.mode == "record":
        dev.require_focus()
        print(f"Recording for {opts.duration_s}s. Ctrl+C stops and exports.", flush=True)
        with Recorder(dev, journal, opts.sample_ms) as rec:
            manual(rec, opts.duration_s)
    else:
        reader = Reader(dev, opts)
        box = reader.prepare()
        with Recorder(dev, journal, opts.sample_ms) as rec:
            reader.perform(box, rec)
    if not rec.count:
        raise Problem("No new gfxinfo frames. Check target, UI activity and device support")
    if opts.mode != "record" and not dev.owned:
        reader.back()
    return rec.count


def collect(opts, folder, meta, log):
    details = folder / "details"
    artifacts = {}
    for variant, sha in (("A", opts.base), ("B", opts.candidate)):
        if variant == "A" and not sha:
            continue
        item = meta["variants"][variant] = {"sha": sha}
        if opts.device:
            continue
        work = details / variant
        work.mkdir()
        if opts.app:
            apk, package = opts.app, opts.package
        else:
            print(f"Building {variant} {sha}", flush=True)
            apk, package = build(sha, work)
        item["apk_sha256"] = digest(apk)
        artifacts[variant] = (apk, package)
    print(
        "Connecting to explicit device" if opts.device else "Booting disposable Android emulator",
        flush=True,
    )
    with target(opts, details) as dev:
        meta.update(
            device=dev.alias,
            model=dev.shell("getprop", "ro.product.model"),
            android=dev.shell("getprop", "ro.build.version.release"),
            sdk=dev.shell("getprop", "ro.build.version.sdk"),
            abi=dev.shell("getprop", "ro.product.cpu.abi"),
            size=dev.shell("wm", "size"),
            density=dev.shell("wm", "density"),
        )
        if dev.owned:
            fixture.offline(dev)
        current = None
        runs = [("B", 1, "measure")] if opts.mode == "record" else schedule(opts)
        for v, i, phase in runs:
            log.variant = v
            log.begin(dev.alias, i, phase)
            meta["progress"] = f"{v} {phase} {i}"
            save(details / "manifest.json", meta)
            print(meta["progress"], flush=True)
            if current != v:
                package = opts.package
                if dev.owned:
                    if current:
                        dev.shell("am", "force-stop", dev.pkg)
                        if "Success" not in execute(*dev.adb, "uninstall", dev.pkg, timeout=60):
                            raise Problem("Could not switch builds on disposable emulator")
                    apk, package = artifacts[v]
                    dev.install(apk)
                info = dev.installed(package)
                meta["variants"][v].update(info, package=dev.pkg)
                if dev.owned:
                    fixture.seed(dev)
                current = v
            elif dev.owned:
                fixture.restore(dev)
            log.begin(dev.alias, i, phase)
            count = measure(opts, dev, log)
            log.emit("iteration_end", count, "frames")
            meta["completed"] += 1
            print(f"  {count} observed frames", flush=True)


def run(opts):
    from .report import render

    folder = OUT / opts.id
    folder.mkdir(parents=True, exist_ok=False)
    details = folder / "details"
    details.mkdir()
    config = {k: getattr(opts, k) for k in DEFAULTS}
    if opts.mode == "record":
        config = dict(mode="record", duration_s=opts.duration_s, sample_ms=opts.sample_ms)
    meta = dict(
        schema=1,
        run_id=opts.id,
        status="running",
        completed=0,
        config=config,
        tool=opts.tool,
        dirty=opts.dirty,
        host=platform.system(),
        variants={},
        revision=scenario()["revision"],
        source="installed" if opts.device else "offline-cache",
        environment="actions" if os.getenv("GITHUB_ACTIONS") == "true" else "local",
        fixture_sha256=digest(ROOT / "scenarios/reader/empty-pages.json")
        if not opts.device
        else None,
    )
    save(details / "manifest.json", meta)
    log = Journal(folder, opts)
    try:
        collect(opts, folder, meta, log)
        meta.update(status="passed")
    except KeyboardInterrupt:
        meta.update(status="interrupted", reason="Stopped by operator")
    except Exception as error:
        reason = str(error) if isinstance(error, Problem) else type(error).__name__
        meta.update(status="failed", reason=reason)
        if not isinstance(error, Problem):
            import traceback

            traceback.print_exc()
    finally:
        if meta["status"] != "passed":
            log.emit("iteration_end", status="error", reason=meta.get("reason", "stopped"))
        log.close()
        for apk in details.glob("*/app.apk"):
            apk.unlink(missing_ok=True)
        save(details / "manifest.json", meta)
        render(folder, meta)
        print(meta["status"], meta.get("reason", ""))
        print(folder / "report.html", folder / "raw.csv", sep="\n", flush=True)
    return {"passed": 0, "interrupted": 130}.get(meta["status"], 1)
