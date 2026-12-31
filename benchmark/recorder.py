"""Read-only sampling. Device frame times stay separate from host observation times."""

import csv
import re
import threading
import time

from .common import Problem


HEADER = (
    "schema run_id variant device_id scenario iteration attempt phase window seq "
    "t_ns metric value unit status reason clock"
).split()


def frames(raw, *, observed_by=None, pending=None):
    # Multiple windows may appear in one response. Filter flagged/sentinel samples.
    columns = None
    for line in raw.splitlines():
        parts = line.strip().rstrip(",").split(",")
        if "IntendedVsync" in parts and "FrameCompleted" in parts:
            columns = parts
        elif columns and len(parts) >= len(columns) and parts[0].isdigit():
            try:
                row = dict(zip(columns, parts))
                t = int(row["IntendedVsync"])
                end = int(row["FrameCompleted"])
                deadline = int(row.get("FrameDeadline", 0))
                if int(row["Flags"]) or not (0 < t < end < 2**62):
                    continue
                # A hot gfxinfo ring can expose unfinished timestamps. A frame cannot
                # finish after the device's boot clock at the end of this snapshot.
                # Don't mark the row as seen. A later poll may have the final value.
                if observed_by is not None and end > observed_by:
                    if pending is not None and t <= observed_by:
                        pending.add(t)
                    continue
                budget = (deadline - t) / 1e6 if t < deadline < 2**62 else None
                yield t, (end - t) / 1e6, budget
            except (ValueError, KeyError):
                continue


def pss(raw):
    match = re.search(r"TOTAL PSS:\s*(\d+)|^\s*TOTAL\s+(\d+)\s+", raw, re.M)
    return int(match[1] or match[2]) / 1024 if match else None


class Journal:
    def __init__(self, folder, opts, variant="B"):
        self.path = folder / "raw.csv"
        self.lock = threading.RLock()
        append = self.path.exists()
        self.file = self.path.open("a", newline="", encoding="utf-8")
        self.writer = csv.writer(self.file)
        if not append:
            self.writer.writerow(HEADER)
            self.file.flush()
        self.variant = variant
        self.run_id = folder.name
        self.scenario = "manual" if opts.mode == "record" else opts.scenario
        self.begin("none", 0, "setup")

    def begin(self, device, iteration, phase, attempt=1):
        with self.lock:
            self.prefix = [
                1,
                self.run_id,
                self.variant,
                device,
                self.scenario,
                iteration,
                attempt,
                phase,
            ]
            self.origin = time.monotonic_ns()
            self.window = "setup"
            self.seq = 0

    def emit(self, metric, value="", unit="", *, status="ok", reason="", stamp=None, window=None):
        with self.lock:
            self.seq += 1
            if isinstance(value, float):
                value = round(value, 6)
            self.writer.writerow(
                [
                    *self.prefix,
                    window or self.window,
                    self.seq,
                    time.monotonic_ns() - self.origin if stamp is None else stamp,
                    metric,
                    value,
                    unit,
                    status,
                    reason,
                    "host_elapsed" if stamp is None else "android_monotonic",
                ]
            )
            self.file.flush()

    def close(self):
        self.file.close()


class Recorder:
    def __init__(self, dev, journal, interval):
        self.dev = dev
        self.log = journal
        self.interval = interval / 1000
        self.stop = threading.Event()
        self.error = None
        self.count = 0
        self.scroll_count = 0
        self.latest = 0
        self.seen = set()
        self.pending = set()
        self.marks = []
        self.thread = threading.Thread(target=self._run, daemon=True)

    def snapshot(self):
        raw = self.dev.shell(f"dumpsys gfxinfo {self.dev.pkg} framestats && cat /proc/uptime")
        # /proc/uptime includes suspend time, so it is a conservative upper bound
        # for monotonic timestamps. It is printed in hundredths of a second.
        clock = re.search(r"(?m)^(\d+)\.(\d{2})\s+\d+\.\d+\s*\Z", raw)
        if not clock:
            raise Problem("Cannot check frame timestamps against device uptime")
        limit = int(clock[1]) * 1_000_000_000 + (int(clock[2]) + 1) * 10_000_000
        return list(frames(raw, observed_by=limit, pending=self.pending))

    def mark(self, window):
        power = self.dev.shell("dumpsys power | grep mLastWakeTime", check=False)
        match = re.search(r"mLastWakeTime=(\d+) \((\d+) ms ago", power)
        tick = (int(match[1]) + int(match[2])) * 1_000_000 if match else None
        with self.log.lock:
            self.log.window = window
            if tick is not None:
                self.marks.append((tick, window))
                self.log.emit("boundary", tick, "ns")
            else:
                self.log.emit("boundary", status="missing", reason="Device uptime unavailable")

    def __enter__(self):
        self.latest = max((t for t, _, _ in self.snapshot()), default=0)
        self.pending.clear()
        self.mark("manual" if self.log.scenario == "manual" else "setup")
        self.thread.start()
        return self

    def sample(self):
        batch = self.snapshot()
        for t, duration, budget in sorted(batch):
            if t <= self.latest or t in self.seen:
                continue
            self.seen.add(t)
            self.count += 1
            with self.log.lock:
                window = next((w for start, w in reversed(self.marks) if start <= t), "unknown")
                if window == "scroll":
                    self.scroll_count += 1
                self.log.emit("frame_duration", duration, "ms", stamp=t, window=window)
                if budget is not None:
                    self.log.emit("frame_deadline_budget", budget, "ms", stamp=t, window=window)
                    self.log.emit(
                        "deadline_miss", int(duration > budget), "bool", stamp=t, window=window
                    )

    def _run(self):
        memory_at = 0
        try:
            while not self.stop.is_set():
                start = time.monotonic()
                self.sample()
                if start >= memory_at:
                    self.dev.require_focus()
                    mem = pss(self.dev.shell("dumpsys", "meminfo", self.dev.pkg))
                    if mem is not None:
                        self.log.emit("pss", mem, "MiB")
                    memory_at = start + 2
                self.stop.wait(max(0, self.interval - (time.monotonic() - start)))
        except Exception as e:
            self.error = e
            self.stop.set()

    def check(self):
        if self.error:
            raise self.error

    def __exit__(self, kind, value, tb):
        self.stop.set()
        self.thread.join()
        if kind is None:
            self.check()
            self.sample()
            unresolved = sum(1 for t in self.pending - self.seen if t > self.latest)
            if unresolved:
                self.log.emit(
                    "invalid_frame_timestamp",
                    unresolved,
                    "frames",
                    status="missing",
                    reason="Frame completion beyond capture time",
                )
            if not self.count:
                self.log.emit("frame_duration", status="missing", reason="No new rendered frames")
