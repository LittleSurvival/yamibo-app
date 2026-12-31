import contextlib
import hashlib
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import time

from .common import PACKAGE, WINDOW, Problem, execute, exclusive, git, isolated_checkout, read


def sdk():
    base = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if base:
        return Path(base)
    return Path.home() / ("AppData/Local/Android/Sdk" if os.name == "nt" else "Android/Sdk")


def binary(folder, name):
    path = sdk() / folder / (name + (".exe" if os.name == "nt" else ""))
    return str(path) if path.is_file() else shutil.which(name) or name


def devices():
    lines = execute(binary("platform-tools", "adb"), "devices").splitlines()
    return dict(line.split()[:2] for line in lines if "\t" in line)


class Android:
    def __init__(self, serial):
        self.owned = False
        self.serial = serial
        self.adb = [binary("platform-tools", "adb"), "-s", serial]
        self.alias = "device-" + hashlib.sha256(serial.encode()).hexdigest()[:8]
        self.pkg = ""

    def shell(self, *args, timeout=15, check=True):
        try:
            return execute(*self.adb, "shell", *args, timeout=timeout, check=check)
        except Problem as error:
            # Recheck only on failure so the normal sampling path stays unchanged.
            # Never echo the ADB stderr, which can contain a private device ID.
            try:
                state = devices().get(self.serial, "missing")
            except Problem:
                raise Problem(
                    "ADB unavailable. Check platform-tools and reconnect the selected device."
                ) from error
            if state != "device":
                reason = state if state in ("missing", "offline", "unauthorized") else "unavailable"
                if self.owned:
                    raise Problem(
                        f"Dedicated emulator disconnected ({reason}). Inspect emulator.log."
                    ) from error
                raise Problem(
                    f"Selected ADB device disconnected ({reason}). Reconnect and authorize it, then start a new run."
                ) from error
            raise

    def connect(self):
        status = devices().get(self.serial)
        if status != "device":
            raise Problem("ADB target not ready: " + (status or "missing"))
        if self.shell("getprop", "sys.boot_completed") != "1":
            raise Problem("Device still starting")

    def foreground(self):
        lines = self.shell("dumpsys window | grep -E 'mCurrentFocus=|mFocusedApp='", check=False)
        focus = next((line for line in lines.splitlines() if "mCurrentFocus=" in line), lines)
        match = re.search(r" ([\w.]+)/", focus)
        return match[1] if match else ""

    def require_focus(self):
        if self.foreground() != self.pkg:
            raise Problem("Target lost foreground; input stopped")

    def installed(self, package):
        packages = self.shell("pm", "list", "packages", PACKAGE).replace("package:", "").split()
        known = [p for p in (PACKAGE, PACKAGE + ".debug", PACKAGE + ".run") if p in packages]
        if package and package in packages:
            self.pkg = package
        elif not package and len(known) == 1:
            self.pkg = known[0]
        else:
            raise Problem("Set --package to one installed Yamibo package")
        dump = self.shell("dumpsys", "package", self.pkg)
        return {k: v for k, v in re.findall(r"\b(versionName|versionCode)=([^\s]+)", dump)}

    def install(self, apk):
        result = execute(*self.adb, "install", "-t", apk, timeout=180)
        if "Success" not in result:
            raise Problem("APK installation failed on dedicated AVD")

    def start(self):
        activity = self.shell(
            "cmd", "package", "resolve-activity", "--brief", self.pkg
        ).splitlines()[-1]
        if not re.fullmatch(re.escape(self.pkg) + r"/[\w.]+", activity):
            raise Problem("No launcher activity")
        self.shell("am", "start", "-W", "-n", activity, timeout=60)


def available_port():
    active = devices()
    for port in range(5556, 5586, 2):
        if f"emulator-{port}" in active:
            continue
        try:
            with socket.socket() as s, socket.socket() as t:
                s.bind(("127.0.0.1", port))
                t.bind(("127.0.0.1", port + 1))
                return port
        except OSError:
            continue
    raise Problem("No available emulator port")


def wait_for_avd(dev, proc):
    """Wait out early adbd restarts before handing the owned AVD to the runner."""
    deadline = time.monotonic() + 360
    stable = 0
    while proc.poll() is None and time.monotonic() < deadline:
        try:
            ready = devices().get(dev.serial) == "device" and dev.shell(
                "getprop sys.boot_completed && wm size && pm path android",
                timeout=10,
                check=False,
            )
            if (
                ready
                and ready.splitlines()[0] == "1"
                and "Physical size:" in ready
                and "package:" in ready
            ):
                stable += 1
            else:
                stable = 0
            if stable >= 4:
                identity = execute(*dev.adb, "emu", "avd", "name", timeout=10).splitlines()
                if "YamiboBench" not in identity:
                    break
                dev.shell("input", "keyevent", "82")
                dev.owned = True
                return
        except Problem:
            stable = 0
        time.sleep(2)
    if stable >= 4:
        raise Problem("Unexpected AVD identity")
    raise Problem("Dedicated AVD failed to boot or stabilize. Inspect emulator.log")


@contextlib.contextmanager
def target(opts, folder):
    if opts.device:
        with exclusive(opts.device):
            dev = Android(opts.device)
            dev.connect()
            yield dev
        return
    # A private AVD home and data partition keep existing emulators untouched.
    images = sdk() / "system-images" / f"android-{opts.api}"
    image = next(
        (
            images / tag / "x86_64"
            for tag in ("google_apis", "google_apis_playstore", "default")
            if (images / tag / "x86_64/system.img").is_file()
        ),
        None,
    )
    if image is None:
        raise Problem(f"Install system-images;android-{opts.api};google_apis;x86_64")
    home = folder / "avds"
    data = home / "YamiboBench.avd"
    data.mkdir(parents=True)
    (home / "YamiboBench.ini").write_text(
        f"avd.ini.encoding=UTF-8\npath={data.as_posix()}\ntarget=android-{opts.api}\n",
        encoding="utf-8",
    )
    (data / "config.ini").write_text(
        "AvdId=YamiboBench\nabi.type=x86_64\nhw.cpu.arch=x86_64\nhw.cpu.ncore=2\n"
        "hw.ramSize=2048\nhw.lcd.width=1080\nhw.lcd.height=1920\nhw.lcd.density=420\n"
        "hw.keyboard=yes\nhw.gpu.enabled=yes\nhw.mainKeys=no\ndisk.dataPartition.size=4G\n"
        f"image.sysdir.1={image.relative_to(sdk()).as_posix()}/\ntag.id={image.parent.name}\n"
        f"PlayStore.enabled={'true' if 'playstore' in str(image) else 'false'}\n",
        encoding="utf-8",
    )
    port = available_port()
    dev = Android(f"emulator-{port}")
    with exclusive(dev.serial), (folder / "emulator.log").open("wb") as log:
        proc = subprocess.Popen(
            [
                binary("emulator", "emulator"),
                "-avd",
                "YamiboBench",
                "-no-window",
                "-no-audio",
                "-no-boot-anim",
                "-no-snapshot",
                "-gpu",
                "swiftshader_indirect",
                "-port",
                str(port),
            ],
            env=dict(os.environ, ANDROID_AVD_HOME=str(home)),
            stdout=log,
            stderr=subprocess.STDOUT,
            creationflags=WINDOW,
        )
        try:
            wait_for_avd(dev, proc)
            yield dev
        finally:
            if proc.poll() is None:
                with contextlib.suppress(Problem):
                    if "YamiboBench" in execute(*dev.adb, "emu", "avd", "name").splitlines():
                        execute(*dev.adb, "emu", "kill", check=False, timeout=10)
                try:
                    proc.wait(timeout=30)
                except subprocess.TimeoutExpired:
                    proc.terminate()
                    proc.wait(timeout=15)
            shutil.rmtree(home, ignore_errors=True)


def build(sha, folder):
    source = folder / "app"
    if not git("ls-tree", "--name-only", sha, "composeApp"):
        raise Problem("Target must be a Yamibo App revision, not a benchmark revision")
    with isolated_checkout(source, sha):
        wrapper = ["gradlew.bat"] if os.name == "nt" else ["bash", "gradlew"]
        if os.name == "nt":
            wrapper[0] = str(source / wrapper[0])
        with (folder / "build.log").open("wb") as log:
            execute(
                *wrapper,
                ":composeApp:assembleDebug",
                "--max-workers=2",
                "--console=plain",
                timeout=1800,
                cwd=source,
                log=log,
            )
        output = source / "composeApp/build/outputs/apk/debug"
        meta = read(output / "output-metadata.json")
        apk = folder / "app.apk"
        shutil.copyfile(output / meta["elements"][0]["outputFile"], apk)
        return apk, meta["applicationId"]
