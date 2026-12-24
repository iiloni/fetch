"""Runs Fetch's end-to-end tests (app/src/androidTest) on an emulator of its own.

`./scripts/dev.sh e2e` runs this after taking its turns. It creates an emulator, builds and
installs Fetch Dev and its tests, runs every test in a fresh process with cleared data, collects
evidence of failures and takes everything down again, also when it is interrupted.

It only ever talks to the emulator it started. A phone may well be connected at the same time,
and the tests clear Fetch Dev's data, so every adb command goes through Emulator.adb, which names
the serial, and nothing is sent before the emulator behind that serial has said that it is ours.
Gradle only assembles here: its connected tests would run on every attached device.
"""

import argparse
import ctypes
import fcntl
import hashlib
import json
import os
import re
import shutil
import signal
import socket
import subprocess
import sys
import time
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
SDK = Path(os.environ.get("ANDROID_HOME") or Path.home() / "Android/Sdk")
# Script tests point these at processes and a device of their own.
PROC = Path(os.environ.get("FETCH_PROC") or "/proc")
KVM = Path(os.environ.get("FETCH_E2E_KVM") or "/dev/kvm")

# Always the separate Fetch Dev app, as `dev.sh android` installs.
APP = "org.iloni.fetch.dev"
TESTS = f"{APP}.test"
RUNNER = f"{TESTS}/androidx.test.runner.AndroidJUnitRunner"
ABI = "x86_64"
GRADLE_TASKS = [":app:assembleDevDebug", ":app:assembleDevDebugAndroidTest"]
APKS = [ROOT / "app/build/outputs/apk/dev/debug", ROOT / "app/build/outputs/apk/androidTest/dev/debug"]
REPORTS = ROOT / "app/build/reports/e2e"

IMAGE = os.environ.get("FETCH_E2E_IMAGE") or f"system-images;android-36;google_apis;{ABI}"
# ANGLE over SwiftShader: the host's GPU is no use to a headless emulator, and the older
# swiftshader_indirect crashes on some hosts.
GPU = os.environ.get("FETCH_E2E_GPU") or "swangle"

# The ports adb looks for emulators on: an even one for the console, the next for adb.
PORTS = range(5554, 5586, 2)
# Its software graphics never give back what an app that was stopped had: a round of the tests adds
# 2 to 3 GB. One that has grown past this makes room for a new one before the next round.
MAX_EMULATOR_MB = 5_000

# What a run adds to its name in its slot once it will not build any more (build-memory.py).
BUILT = "(built)"

# Seconds.
POLL = 0.2
BOOT_TIMEOUT = 300
INSTALL_TIMEOUT = 300
ADB_TIMEOUT = 60
TEST_TIMEOUT = 480
CLEANUP_TIMEOUT = 60

# A kept emulator is its checkout's own for as long as nobody else wants one. While another run waits,
# it is ended once unused for UNUSED, enough to change a test and run it again, or at its next pause
# once that run has waited WAITED in all, however often it is used. Starting another costs a minute.
# Script tests have shorter minutes.
MINUTE = float(os.environ.get("FETCH_E2E_MINUTE") or 60)
UNUSED = 5 * MINUTE
WAITED = 15 * MINUTE
# The first in line holds the turn only for moments while it looks around. Longer is another's turn.
PATIENCE = 5


class Failure(Exception):
    """Something that ends the run, told to the user without a traceback."""


def say(message: str):
    print(message, flush=True)


def tool(*path: str) -> Path:
    return SDK.joinpath(*path)


def image_directory() -> Path:
    return SDK.joinpath(*IMAGE.split(";"))


def state_directory() -> Path:
    """This checkout's emulator, on disk: `/tmp` is held in memory on some hosts."""
    cache = Path(os.environ.get("XDG_CACHE_HOME") or Path.home() / ".cache")
    return cache / "fetch-e2e" / hashlib.sha256(str(ROOT).encode()).hexdigest()[:10]


def dies_with_parent():
    """Runs in a child before it starts: Linux ends it should this script be killed outright."""
    if sys.platform == "linux":
        pr_set_pdeathsig = 1
        ctypes.CDLL(None).prctl(pr_set_pdeathsig, signal.SIGKILL)


# --- Processes -----------------------------------------------------------------------------


def started_at(pid: int) -> str | None:
    """When [pid] started, which tells it from a later process with the same number."""
    try:
        return (PROC / str(pid) / "stat").read_text().rpartition(")")[2].split()[19]
    except (OSError, IndexError):
        return None


def running_emulators() -> dict[int, str]:
    """Every Android emulator on this machine, whoever started it: its AVD's name by process."""
    found = {}
    for directory in PROC.iterdir():
        if not directory.name.isdigit():
            continue
        try:
            command = (directory / "cmdline").read_bytes().decode(errors="replace").split("\0")
        except OSError:
            continue
        program = Path(command[0])
        if not program.name.startswith("qemu-system-") or "emulator" not in program.parts:
            continue
        avd = next((after for flag, after in zip(command, command[1:]) if flag == "-avd"), None)
        found[int(directory.name)] = avd or next((a[1:] for a in command if a.startswith("@")), "unknown")
    return found


def memory_mb(file: str, field: str) -> int | None:
    """What the kernel's [file] under /proc says of [field]."""
    try:
        match = re.search(rf"^{field}:\s+(\d+) kB", (PROC / file).read_text(), re.MULTILINE)
    except OSError:
        return None
    return int(match[1]) // 1024 if match else None


# --- The emulator --------------------------------------------------------------------------


class Emulator:
    """The one emulator a checkout may start, by default this one, and the only way to adb."""

    def __init__(self, home: Path | None = None):
        self.home = home or state_directory()
        self.name = f"fetch-e2e-{self.home.name}"
        self.record = self.home / "emulator.json"
        self.pid: int | None = None
        self.started: str | None = None
        # The checkout it belongs to, the run that last used it as its process and when that started,
        # and when that run left it up. Unknown for one kept by an older version of this script, and
        # the time also after a run that was killed.
        self.root: str | None = None
        self.user: list | None = None
        self.kept_at: float | None = None
        self.process: subprocess.Popen | None = None
        self.serial: str | None = None
        # Whether the device at [serial] said that it is this emulator.
        self.is_verified = False

    def find(self) -> bool:
        """Takes up the emulator an earlier run kept, if it still runs."""
        try:
            record = json.loads(self.record.read_text())
            pid, serial, started = record["pid"], record["serial"], record["started"]
        except (OSError, ValueError, KeyError):
            return False
        if started_at(pid) != started or running_emulators().get(pid) != self.name:
            return False
        self.pid, self.serial, self.started = pid, serial, started
        self.root, self.user, self.kept_at = record.get("root"), record.get("user"), record.get("kept")
        return True

    def is_in_use(self) -> bool:
        """Whether its run is still there: a second look, for a run with another DEV_TURN_DIR."""
        if self.kept_at is not None or not self.user:
            return False
        pid, started = self.user
        return started is not None and started_at(pid) == started

    def start(self, keep: bool):
        self.discard()
        avd = self.home / "avd" / f"{self.name}.avd"
        avd.mkdir(parents=True)
        (self.home / "tmp").mkdir()
        (self.home / "avd" / f"{self.name}.ini").write_text(f"path={avd}\ntarget={IMAGE.split(';')[1]}\n")
        settings = {
            "abi.type": ABI,
            "disk.dataPartition.size": "4G",
            "fastboot.forceColdBoot": "yes",
            "hw.camera.back": "none",
            "hw.camera.front": "none",
            "hw.cpu.arch": ABI,
            "hw.cpu.ncore": "4",
            "hw.gpu.enabled": "yes",
            "hw.keyboard": "yes",
            # A phone, in the Compact tier. The tests resize it themselves.
            "hw.lcd.density": "420",
            "hw.lcd.height": "2400",
            "hw.lcd.width": "1080",
            "hw.ramSize": "3072",
            "image.sysdir.1": f"{IMAGE.replace(';', '/')}/",
            "tag.id": IMAGE.split(";")[2],
        }
        (avd / "config.ini").write_text("".join(f"{key}={value}\n" for key, value in settings.items()))

        port = free_port()
        self.serial = f"emulator-{port}"
        command = [str(tool("emulator", "emulator")), "-avd", self.name, "-port", str(port), "-gpu", GPU]
        command += ["-no-window", "-no-audio", "-no-boot-anim", "-no-snapshot", "-no-metrics"]

        self.user = [os.getpid(), started_at(os.getpid())]

        def before_it_runs():
            # In the emulator's own process, so there is never one without a word of whose it is.
            self.pid = os.getpid()
            self.started = started_at(self.pid)
            self.note()
            if not keep:
                dies_with_parent()

        REPORTS.mkdir(parents=True, exist_ok=True)
        with (REPORTS / "emulator.log").open("wb") as log:
            self.process = subprocess.Popen(
                command,
                stdin=subprocess.DEVNULL,
                stdout=log,
                stderr=subprocess.STDOUT,
                env={
                    **os.environ,
                    "ANDROID_HOME": str(SDK),
                    "ANDROID_SDK_ROOT": str(SDK),
                    "ANDROID_AVD_HOME": str(self.home / "avd"),
                    "TMPDIR": str(self.home / "tmp"),
                },
                # Out of reach of Ctrl+C, which this script answers itself.
                start_new_session=True,
                preexec_fn=before_it_runs,
            )
        self.pid = self.process.pid
        self.started = started_at(self.pid)

    def note(self, kept_at: float | None = None):
        """Leaves word of this emulator for later runs to find, in this checkout and others."""
        record = {"pid": self.pid, "serial": self.serial, "started": self.started}
        record |= {"root": str(ROOT), "user": self.user, "kept": kept_at}
        # At once: with half a record, after a run that was killed, nobody would know it for ours.
        new = self.record.with_suffix(".new")
        new.write_text(json.dumps(record))
        new.replace(self.record)

    def adb(self, *arguments: str, timeout: float = ADB_TIMEOUT, check: bool = True) -> str:
        """Runs an adb command on this emulator and no other device, and returns what it printed."""
        if not self.is_verified:
            raise Failure("Refusing to use adb: no emulator of this run has been verified.")
        return self._adb(*arguments, timeout=timeout, check=check).decode(errors="replace")

    def _adb(self, *arguments: str, timeout: float = ADB_TIMEOUT, check: bool = True) -> bytes:
        if not re.fullmatch(r"emulator-\d+", self.serial or ""):
            raise Failure(f"Refusing to use adb: {self.serial!r} is not an emulator.")
        try:
            result = subprocess.run(
                [str(tool("platform-tools", "adb")), "-s", self.serial, *arguments],
                stdin=subprocess.DEVNULL,
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                timeout=timeout,
            )
        except subprocess.TimeoutExpired as error:
            if check:
                raise Failure(f"adb {' '.join(arguments)} did not finish within {timeout:.0f} s.") from error
            return error.stdout or b""
        if check and result.returncode != 0:
            raise Failure(f"adb {' '.join(arguments)} failed:\n{result.stdout.decode(errors='replace').strip()}")
        return result.stdout

    def shell(self, command: str, **options) -> str:
        return self.adb("shell", command, **options).replace("\r\n", "\n").strip()

    def verify(self) -> bool:
        """Whether the device at our serial is up and is ours. Only asks the emulator's console."""
        answer = self._adb("emu", "avd", "name", timeout=10, check=False).decode(errors="replace").split()
        if not answer or "OK" not in answer:
            return False
        if answer[0] != self.name:
            raise Failure(f"{self.serial} is another emulator ({answer[0]}); not touching it.")
        self.is_verified = True
        self.started = started_at(self.pid)
        self.note()
        return True

    def is_running(self) -> bool:
        if self.process is not None:
            return self.process.poll() is None
        # Until the process is gone: it has no command line any more while its memory is freed.
        return self.pid is not None and started_at(self.pid) == self.started

    def is_bloated(self) -> bool:
        return (memory_mb(f"{self.pid}/status", "VmRSS") or 0) > MAX_EMULATOR_MB

    def is_booted(self) -> bool:
        if not self.is_running():
            log = (REPORTS / "emulator.log").read_text(errors="replace") if self.process else ""
            raise Failure("The emulator stopped by itself.\n" + "\n".join(log.splitlines()[-15:]))
        if not self.is_verified and not self.verify():
            return False
        return self.shell("getprop sys.boot_completed", timeout=10, check=False) == "1"

    def stop(self):
        """Ends the emulator and deletes its files."""
        if self.pid is not None and self.is_running():
            for sent, patience in ((signal.SIGTERM, 20), (signal.SIGKILL, 10)):
                try:
                    os.killpg(self.pid, sent)
                except ProcessLookupError:
                    break
                deadline = time.monotonic() + patience
                while self.is_running() and time.monotonic() < deadline:
                    time.sleep(POLL)
                if not self.is_running():
                    break
        self.pid = self.process = None
        self.is_verified = False
        self.discard()

    def helpers(self) -> list[int]:
        """The processes this emulator started, by the temporary directory only it was given."""
        ours = f"TMPDIR={self.home / 'tmp'}".encode()
        found = []
        for directory in PROC.iterdir():
            try:
                if directory.name.isdigit() and ours in (directory / "environ").read_bytes().split(b"\0"):
                    found.append(int(directory.name))
            except OSError:
                continue  # Another user's, or gone.
        return found

    def discard(self):
        """Deletes the files of an emulator that has ended, and what it started besides."""
        # Its network simulator stays for a few seconds, and writes to those files as it ends.
        for sent, patience in ((signal.SIGTERM, 5), (signal.SIGKILL, 5)):
            for pid in self.helpers():
                try:
                    os.kill(pid, sent)
                except ProcessLookupError:
                    pass
            deadline = time.monotonic() + patience
            while (left := self.helpers()) and time.monotonic() < deadline:
                time.sleep(POLL)
            if not left:
                break
        shutil.rmtree(self.home, ignore_errors=True)
        try:
            self.home.parent.rmdir()
        except OSError:
            pass  # Another checkout's emulator is in there, or nothing ever was.


def free_port() -> int:
    """A console port no emulator has, by adb's list and by trying it."""
    listed = subprocess.run(
        [str(tool("platform-tools", "adb")), "devices"],
        stdin=subprocess.DEVNULL,
        capture_output=True,
        text=True,
        timeout=ADB_TIMEOUT,
    ).stdout
    for port in PORTS:
        if f"emulator-{port}\t" in listed:
            continue
        try:
            for number in (port, port + 1):
                with socket.socket() as probe:
                    probe.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                    probe.bind(("127.0.0.1", number))
        except OSError:
            continue
        return port
    raise Failure("Every emulator port is taken.")


# --- A run ---------------------------------------------------------------------------------


class Build:
    """Gradle, building the app and its tests while the emulator boots."""

    def __init__(self, serial: str):
        command = [str(ROOT / "gradlew"), "-p", str(ROOT), *GRADLE_TASKS, f"-Pfetch.abi={ABI}"]
        self.process = subprocess.Popen(
            command,
            # Which Gradle's daemon notes as whose build it is.
            cwd=ROOT,
            stdin=subprocess.DEVNULL,
            # Nothing it is asked to do needs a device. Should that change, not the phone.
            env={**os.environ, "ANDROID_SERIAL": serial},
            start_new_session=True,
            preexec_fn=dies_with_parent,
        )

    def is_done(self) -> bool:
        status = self.process.poll()
        if status:
            raise Failure("The build failed.")
        return status == 0

    def stop(self):
        if self.process.poll() is None:
            # The client passes its end on to the daemon, which cancels the build.
            os.killpg(self.process.pid, signal.SIGTERM)
            try:
                self.process.wait(timeout=20)
            except subprocess.TimeoutExpired:
                os.killpg(self.process.pid, signal.SIGKILL)
                self.process.wait()


class Result:
    def __init__(self, test: str, seconds: float, problem: str | None):
        self.test = test
        self.seconds = seconds
        self.problem = problem


def built_apk(directory: Path) -> Path:
    """The APK Gradle wrote to [directory], if it is Fetch Dev's or its tests'."""
    metadata = json.loads((directory / "output-metadata.json").read_text())
    if metadata["applicationId"] not in (APP, TESTS):
        raise Failure(f"Refusing to install {metadata['applicationId']}: only {APP} is for testing.")
    return directory / metadata["elements"][0]["outputFile"]


def prepare(emulator: Emulator):
    """What a test should not have to deal with, once per boot."""
    for command in (
        # Another app's crash or slow start is not to cover Fetch.
        "settings put global hide_error_dialogs 1",
        # Offline for good: a page's own server is on the emulator, and uBlock Origin's install and
        # anything else that would go online fails at once, the same way every time.
        "cmd connectivity airplane-mode enable",
        "svc power stayon true",
        "locksettings set-disabled true",
        # The system's own animations. Fetch's stay on: without them it takes other paths.
        "settings put global window_animation_scale 0",
        "settings put global transition_animation_scale 0",
        "settings put secure immersive_mode_confirmations confirmed",
        "wm dismiss-keyguard",
    ):
        emulator.shell(command)
    await_true(
        "The emulator did not go offline.",
        lambda: "Active default network: none" in emulator.shell("dumpsys connectivity"),
        timeout=60,
    )


def close_error_dialogs(emulator: Emulator):
    """Closes what came up before [prepare]: booting beside a build, the launcher may be too slow."""

    def closed() -> bool:
        windows = emulator.shell("dumpsys window windows")
        stuck = set(re.findall(r"Application (?:Not Responding|Error): ([\w.]+)", windows))
        for package in stuck:
            emulator.shell(f"am force-stop {package}")
        return not stuck

    await_true("Android's error dialogs do not close.", closed, timeout=60)


def await_true(otherwise: str, condition, timeout: float):
    deadline = time.monotonic() + timeout
    while not condition():
        if time.monotonic() > deadline:
            raise Failure(otherwise)
        time.sleep(POLL)


def statuses(output: str) -> list[tuple[int, dict[str, str]]]:
    """The status blocks of `am instrument -r`, each with its code."""
    blocks, values, key = [], {}, None
    for line in output.replace("\r\n", "\n").splitlines():
        if line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            blocks.append((int(line.split(": ")[1]), values))
            values, key = {}, None
        elif match := re.match(r"INSTRUMENTATION_(?:STATUS|RESULT): (\w+)=(.*)", line):
            key = match[1]
            values[key] = match[2]
        elif line.startswith("INSTRUMENTATION_"):
            key = None
        elif key:
            values[key] += "\n" + line
    # What comes last without a code says how the run as a whole ended.
    return blocks + ([(0, values)] if values else [])


def list_tests(emulator: Emulator) -> list[str]:
    output = emulator.shell(f"am instrument -w -r -e log true {RUNNER}", timeout=TEST_TIMEOUT)
    tests = [f"{values['class']}#{values['test']}" for code, values in statuses(output) if code == 1]
    if not tests:
        raise Failure(f"Could not list the tests:\n{output}")
    return tests


def problem_in(output: str) -> str | None:
    """What went wrong in the run of one test, or null if it passed."""
    blocks = statuses(output)
    codes = [code for code, values in blocks if "test" in values and code != 1]
    if codes == [0]:
        return None
    for _, values in blocks:
        if "stack" in values:
            return values["stack"].strip()
    for _, values in blocks:
        if "shortMsg" in values:
            return f"{values['shortMsg']} {values.get('longMsg', '')}".strip()
    return "The test did not finish."


def installed_at(emulator: Emulator) -> str:
    """Where Android put Fetch Dev, which is another place after each install."""
    return emulator.shell(f"pm path {APP}", check=False)


def leftovers(emulator: Emulator) -> list[str]:
    """Fetch's tasks that Android still has, being removed or not, each with the activities in it."""
    found, is_fetchs = [], False
    for line in emulator.shell("dumpsys activity activities").splitlines():
        if task := re.match(r"\s*\* (Task\{.*)", line):
            if is_fetchs := re.search(rf"\b[AI]=(?:\d+:)?{re.escape(APP)}[\s/}}]", task[1]) is not None:
                found.append(task[1])
        elif is_fetchs and (activity := re.match(r"\s*\* Hist\s+#\d+: (.*)", line)):
            found.append(f"  {activity[1]}")
    return found


def await_cleanup(emulator: Emulator) -> str | None:
    """Waits until nothing of the last test is left, and returns what still is if that takes too long.

    Clearing Fetch's data has Android remove its task, and with it what other apps had opened there,
    such as the share sheet. If one of those is slow to close, Android gives up on it after a second
    and kills whatever process Fetch has by then, which would be the next test's.
    """
    begun = time.monotonic()
    waited = False
    while left := leftovers(emulator):
        if time.monotonic() - begun > CLEANUP_TIMEOUT:
            return "\n".join([f"Not started: after {CLEANUP_TIMEOUT} s Android still had this of the test before:", *left])
        waited = True
        time.sleep(POLL)
    if waited:
        say(f"  Waited {time.monotonic() - begun:.1f} s for what the test before had open to close.")
    return None


def run_test(emulator: Emulator, test: str, evidence: Path) -> Result:
    """Runs [test] alone, in a new process of a Fetch that has never been used."""
    start = time.monotonic()
    installed = installed_at(emulator)
    # Before the clean-up, which a test that fails to start may have to be explained by.
    emulator.adb("logcat", "-c", check=False)
    # Another test may have been stopped with the display resized.
    for command in ("wm size reset", "wm density reset", f"pm clear {APP}"):
        emulator.shell(command)
    if left := await_cleanup(emulator):
        collect(emulator, "", evidence)
        return Result(test, time.monotonic() - start, left)
    # Asked at the first download, by a dialog that is Android's and not what is tested.
    emulator.shell(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")
    output = emulator.shell(f"am instrument -w -r -e class '{test}' {RUNNER}", timeout=TEST_TIMEOUT, check=False)
    problem = problem_in(output)
    if installed_at(emulator) != installed:
        # What is installed now is not this checkout's build, so nothing after this would count.
        raise Failure(f"Something else installed {APP} on {emulator.serial} during {test}. Run the tests again.")
    if problem:
        collect(emulator, output, evidence)
    emulator.shell(f"am force-stop {APP}")
    return Result(test, time.monotonic() - start, problem)


def collect(emulator: Emulator, output: str, evidence: Path):
    evidence.mkdir(parents=True, exist_ok=True)
    (evidence / "instrumentation.txt").write_text(output)
    (evidence / "logcat.txt").write_text(emulator.adb("logcat", "-d", check=False))
    # FetchDriver writes these as the test fails, with Fetch still on screen.
    emulator.adb("pull", f"/sdcard/Android/data/{APP}/files/e2e/.", str(evidence), check=False)
    if not (evidence / "screenshot.png").exists():
        (evidence / "screenshot-after.png").write_bytes(emulator._adb("exec-out", "screencap", "-p", check=False))


def write_report(results: list[Result]):
    """The results as JUnit XML, which CI and editors read."""
    suite = ElementTree.Element(
        "testsuite",
        name="e2e",
        tests=str(len(results)),
        failures=str(sum(1 for result in results if result.problem)),
        time=f"{sum(result.seconds for result in results):.1f}",
    )
    for result in results:
        name, _, method = result.test.partition("#")
        case = ElementTree.SubElement(suite, "testcase", classname=name, name=method, time=f"{result.seconds:.1f}")
        if result.problem:
            ElementTree.SubElement(case, "failure", message=result.problem.splitlines()[0]).text = result.problem
    ElementTree.ElementTree(suite).write(REPORTS / "results.xml", encoding="utf-8", xml_declaration=True)


def bring_up(emulator: Emulator, build: Build):
    """Waits for the emulator and the build, which run side by side, and installs Fetch and its tests."""
    begun = time.monotonic()
    booted = built = False
    while not (booted and built):
        built = built or build.is_done()
        if not booted:
            if booted := emulator.is_booted():
                say(f"The emulator is up after {time.monotonic() - begun:.0f} s.")
                prepare(emulator)
            elif time.monotonic() - begun > BOOT_TIMEOUT:
                raise Failure(f"The emulator did not start within {BOOT_TIMEOUT} s.")
        time.sleep(POLL)
    say(f"Built after {time.monotonic() - begun:.0f} s. Installing.")
    for directory in APKS:
        emulator.adb("install", "-r", "-t", str(built_apk(directory)), timeout=INSTALL_TIMEOUT)
    close_error_dialogs(emulator)
    say(f"Installed after {time.monotonic() - begun:.0f} s.")


def run_all(emulator: Emulator, build: Build, options: argparse.Namespace) -> bool:
    wanted, repeat = options.filter, options.repeat
    tests = list_tests(emulator)
    chosen = [test for test in tests if wanted.lower() in test.lower()]
    if not chosen:
        raise Failure(f"No test matches {wanted!r}. There are:\n" + "\n".join(f"  {test}" for test in tests))
    results = []
    for round_number in range(1, repeat + 1):
        if repeat > 1:
            say(f"Round {round_number} of {repeat}")
            if round_number > 1 and emulator.is_bloated():
                say("The emulator has grown too large. Starting a new one.")
                emulator.stop()
                emulator.start(keep=options.keep)
                bring_up(emulator, build)
        for test in chosen:
            label = test.removeprefix("org.iloni.fetch.e2e.")
            folder = label.replace("#", ".") + (f".{round_number}" if repeat > 1 else "")
            result = run_test(emulator, test, REPORTS / folder)
            results.append(result)
            say(f"  {'FAILED' if result.problem else 'passed'}  {label} ({result.seconds:.0f} s)")
            if result.problem:
                say("\n".join(f"      {line}" for line in result.problem.splitlines()[:12]))
                say(f"      Evidence: {REPORTS / folder}")
            write_report(results)
    failed = sum(1 for result in results if result.problem)
    say(f"{len(results) - failed} of {len(results)} passed." + (f" Reports: {REPORTS}" if failed else ""))
    return failed == 0


def note_built():
    """Tells runs waiting for memory that this one's build is over, and its daemon free to take over."""
    if slot := os.environ.get("FETCH_SLOT_LOCK"):
        # Written in place: the file is the lock.
        lock = Path(slot)
        lock.write_text(lock.read_text().replace("e2e in ", f"e2e {BUILT} in ", 1))


def run(options: argparse.Namespace) -> int:
    begun = time.monotonic()
    emulator = Emulator()
    build = None
    kept = emulator.find()
    if others := {pid: avd for pid, avd in running_emulators().items() if pid != emulator.pid}:
        raise Failure(f"Another emulator is running ({describe(others)}); only one may at a time.")
    if kept and emulator.is_bloated():
        say("The emulator kept by an earlier run has grown too large. Starting a new one.")
        emulator.stop()
        kept = False
    shutil.rmtree(REPORTS, ignore_errors=True)
    REPORTS.mkdir(parents=True)
    finished = False
    try:
        if kept:
            say(f"Using the emulator kept by an earlier run ({emulator.serial}).")
            emulator.user = [os.getpid(), started_at(os.getpid())]
            emulator.note()
        else:
            # Whoever starts adb's server passes on its open files, locks included; this has none.
            subprocess.run([str(tool("platform-tools", "adb")), "start-server"], check=True, timeout=ADB_TIMEOUT)
            emulator.start(keep=options.keep)
            say(f"Starting an emulator ({emulator.serial}) while Fetch Dev builds.")
        build = Build(emulator.serial)
        bring_up(emulator, build)
        note_built()
        passed = run_all(emulator, build, options)
        finished = True
        return 0 if passed else 1
    finally:
        # Another Ctrl+C is not to leave the emulator behind.
        for ignored in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
            signal.signal(ignored, signal.SIG_IGN)
        if build:
            build.stop()
        if options.keep and finished:
            emulator.note(kept_at=time.time())
            say(
                f"{emulator.serial} is kept for the next run, unless other checkouts wait for one too long. "
                "Stop it with ./scripts/dev.sh e2e --stop."
            )
        else:
            emulator.stop()
        say(f"Finished after {time.monotonic() - begun:.0f} s.")


# --- Taking turns --------------------------------------------------------------------------
#
# Two locks, on descriptors dev.sh opens: this process takes them, dev.sh keeps them. Whoever uses an
# emulator that Fetch started has the turn, from before it starts or takes one up until the run is over
# (fetch-emulator.lock, which older versions of these scripts take too). Those who want the turn stand in
# line for it (fetch-emulator-queue.lock), and only the first in line reaches for it.
#
# A kept emulator is as good as a lock: nobody else can go on while it is up. So that no two runs wait
# for each other,
# - nobody has the turn while waiting for an emulator to go away, so a checkout can use the one it kept
#   ahead of the line, and
# - nobody stands in line with an emulator up: a run that cannot use the one it kept gives it up first.
#
# The kernel drops the locks of a run that is killed, and with the turn it is certain that no run is
# using a kept emulator, whatever happened to the one that did.
TURN = 5
LINE = 7


def try_lock(lock: int, patience: float = 0) -> bool:
    deadline = time.monotonic() + patience
    while True:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            return True
        except BlockingIOError:
            if time.monotonic() >= deadline:
                return False
        time.sleep(0.05)


def sign(lock: int):
    """Notes in the file of [lock] who has it: dev.sh, whose process the run goes on in."""
    os.ftruncate(lock, 0)
    os.pwrite(lock, f"{os.getppid()} e2e in {ROOT} since {time.strftime('%H:%M')}".encode(), 0)


def holder(lock: int) -> str | None:
    """Who signed [lock], if that run is still there. Older versions of this script do not sign."""
    pid, _, note = os.pread(lock, 4096, 0).decode(errors="replace").partition(" ")
    try:
        os.kill(int(pid), 0)
    except (OSError, ValueError):
        return None
    return note


def emulator_of_fetch(pid: int, avd: str) -> Emulator | None:
    """The emulator in process [pid], if an end-to-end run of any checkout started it."""
    if not (match := re.fullmatch(r"fetch-e2e-([0-9a-f]{10})", avd)):
        return None
    emulator = Emulator(state_directory().parent / match[1])
    return emulator if emulator.find() and emulator.pid == pid else None


def describe(emulators: dict[int, str]) -> str:
    found = []
    for pid, avd in emulators.items():
        ours = emulator_of_fetch(pid, avd)
        found.append(f"{avd}, process {pid}" + (f", kept in {ours.root}" if ours and ours.root else ""))
    return "; ".join(found)


def wait_for_emulators():
    """Waits for this run's turn with the emulator, and until none is up but one this checkout kept."""
    # Not to stand in line for a run that is gone.
    dies_with_parent()
    begun = time.monotonic()
    mine = Emulator()
    if mine.find():
        if try_lock(TURN, PATIENCE):
            if running_emulators().keys() == {mine.pid}:
                sign(TURN)
                return
            fcntl.flock(TURN, fcntl.LOCK_UN)
        say("Stopping the emulator kept by an earlier run, as another run or emulator is in its way, and queueing.")
        mine.stop()

    if not try_lock(LINE):
        has_it = holder(TURN) or describe(running_emulators()) or "another Fetch run"
        ahead = holder(LINE) or "another Fetch run"
        say(f"Queued for an emulator behind {ahead}. Only one may run at a time; now: {has_it}.")
        fcntl.flock(LINE, fcntl.LOCK_EX)
    sign(LINE)

    told = None
    # Since when an emulator has been seen without a run, where its checkout did not note it.
    seen: dict[tuple[int, str | None], float] = {}

    def unused(emulator: Emulator) -> float:
        if emulator.kept_at is not None:
            return time.time() - emulator.kept_at
        return time.monotonic() - seen.setdefault((emulator.pid, emulator.started), time.monotonic())

    while True:
        if not try_lock(TURN):
            say(f"Waiting for {holder(TURN) or 'another Fetch run'} to finish with its emulator.")
            # Blocking, so that whoever has it cannot take it again and again.
            fcntl.flock(TURN, fcntl.LOCK_EX)
            seen.clear()
            told = None
        others = running_emulators()
        if not others:
            sign(TURN)
            return
        kept = [emulator_of_fetch(pid, avd) for pid, avd in others.items()]
        may_end = all(kept) and not any(emulator.is_in_use() for emulator in kept)
        if may_end:
            idle = min(unused(emulator) for emulator in kept)
            if idle >= UNUSED or time.monotonic() - begun >= WAITED:
                say(f"Stopping an emulator that no run is using ({describe(others)}).")
                for emulator in kept:
                    emulator.stop()
                continue
        fcntl.flock(TURN, fcntl.LOCK_UN)
        if told != others:
            until = (
                f" It is stopped once unused for {UNUSED / MINUTE:.0f} minutes, or after its run once this one "
                f"has waited {WAITED / MINUTE:.0f}."
                if may_end
                else ""
            )
            say(f"Waiting for another emulator to stop ({describe(others)}); only one may run at a time.{until}")
            told = others
        time.sleep(1)


# --- What dev.sh calls ---------------------------------------------------------------------


def check_host():
    """Fails before any waiting if this machine cannot run the emulator at all."""
    for path, package in (
        (tool("emulator", "emulator"), "emulator"),
        (tool("platform-tools", "adb"), "platform-tools"),
        (image_directory(), IMAGE),
    ):
        if not path.exists():
            raise Failure(f"{path} is missing. Install it with: sdkmanager '{package}'")
    if sys.platform == "linux" and not os.access(KVM, os.R_OK | os.W_OK):
        raise Failure(f"The emulator needs KVM: {KVM} is missing or not yours to use.")


def stop_kept():
    emulator = Emulator()
    found = emulator.find()
    emulator.stop()
    say("Stopped the emulator." if found else "No emulator of this checkout is running.")


def positive(text: str) -> int:
    if not text.isdigit() or int(text) == 0:
        raise argparse.ArgumentTypeError(f"{text!r} is not a positive number")
    return int(text)


def parse(arguments: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(prog="./scripts/dev.sh e2e", description="Runs the end-to-end tests.")
    parser.add_argument("filter", nargs="?", default="", help="only tests whose Class#name contains this")
    parser.add_argument("--keep", action="store_true", help="leave the emulator up for the next run")
    parser.add_argument("--stop", action="store_true", help="stop an emulator left up by --keep, and run nothing")
    parser.add_argument("--repeat", type=positive, default=1, metavar="N", help="run the tests N times over")
    return parser.parse_args(arguments)


def terminated(number, _frame):
    raise SystemExit(128 + number)


def main() -> int:
    step, options = sys.argv[1], parse(sys.argv[2:])
    signal.signal(signal.SIGTERM, terminated)
    signal.signal(signal.SIGHUP, terminated)
    try:
        if step == "check":
            if not options.stop:
                check_host()
        elif step == "wait":
            wait_for_emulators()
        elif options.stop:
            stop_kept()
        else:
            return run(options)
    except Failure as failure:
        print(failure, file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("Interrupted.", file=sys.stderr)
        return 130
    return 0


if __name__ == "__main__":
    sys.exit(main())
