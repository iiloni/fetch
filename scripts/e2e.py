"""Runs Fetch's end-to-end tests (app/src/androidTest) on an emulator of its own.

`./scripts/dev.sh e2e` runs this once it may build. It builds Fetch Dev and its tests, creates an
emulator and installs them, runs every test in a fresh process with cleared data, collects
evidence of failures and takes everything down again, also when it is interrupted.

With FETCH_TURN_DIR, the shared queue's directory, it takes turns with other checkouts: it builds,
puts the APKs aside, gives up its place among the builds (the descriptors FETCH_BUILD_LOCKS) and only
then queues for the emulator, so that nobody waits for an emulator that waits for a build, nor for a
build slot that waits for tests. Without it nobody else is there, as on GitHub, and the emulator boots
while the app builds. On GitHub the emulator and its system image are not there yet either, and are
installed beside the build first.

It only ever talks to the emulator it started. A phone may well be connected at the same time,
and the tests clear Fetch Dev's data, so every adb command goes through Emulator.adb, which names
the serial, and nothing is sent before the emulator behind that serial has said that it is ours.
Gradle only assembles here: its connected tests would run on every attached device.
"""

import argparse
import contextlib
import ctypes
import fcntl
import hashlib
import heapq
import importlib.util
import itertools
import json
import math
import os
import re
import shutil
import signal
import socket
import statistics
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
TEST_PACKAGE = "org.iloni.fetch.e2e."
ABI = "x86_64"
# Other apps for Fetch to find, which only the tests have.
LINK_APPS = ["org.iloni.fetch.linkapps.owner", "org.iloni.fetch.linkapps.browser"]
GRADLE_TASKS = [":app:assembleDevDebug", ":app:assembleDevDebugAndroidTest", ":linkapps:assembleDebug"]
APKS = [
    ROOT / "app/build/outputs/apk/dev/debug",
    ROOT / "app/build/outputs/apk/androidTest/dev/debug",
    ROOT / "linkapps/build/outputs/apk/owner/debug",
    ROOT / "linkapps/build/outputs/apk/browser/debug",
]
REPORTS = ROOT / "app/build/reports/e2e"

IMAGE = os.environ.get("FETCH_E2E_IMAGE") or f"system-images;android-36;google_apis;{ABI}"
# ANGLE over SwiftShader: the host's GPU is no use to a headless emulator, and the older
# swiftshader_indirect crashes on some hosts.
GPU = os.environ.get("FETCH_E2E_GPU") or "swangle"

# A phone, in the Compact tier. The tests resize it themselves. It usually has half of these pixels at half the
# density, so as many dp: the emulator draws in software, and that is most of its work. FetchDriver.px converts.
DISPLAY = {"hw.lcd.density": 420, "hw.lcd.height": 2400, "hw.lcd.width": 1080}

# The one test that needs the network. It installs uBlock Origin from addons.mozilla.org, so it runs only
# with --ublock-upgrade, never with the others, and all others stay offline. Its steps, in their order, and
# whether each goes on with the data of the one before.
UPGRADE_TEST = "org.iloni.fetch.e2e.UBlockUpgradeTest"
UPGRADE_STEPS = {
    "aFileWithAnotherHashIsRefusedAndAdsShow": False,
    "thePreviousReleaseBlocks": False,
    "thePreviousReleaseBlocksWhileTheUpgradeWaitsForARestart": True,
    "theUpgradeBlocksAfterARestart": True,
    "theUpgradeBlocksAfterAnotherRestart": True,
    "aFreshInstallBlocks": False,
}
PIN = "core/engine/src/main/kotlin/org/iloni/fetch/core/engine/extensions/UBlockOrigin.kt"

# The ports adb looks for emulators on: an even one for the console, the next for adb.
PORTS = range(5554, 5586, 2)
# Its software graphics never give back what an app that was stopped had: a round of the tests adds
# 2 to 3 GB. One that has grown past this makes room for a new one before the next round.
# Another round has to fit under its limit too (EMULATOR_MB and SWAP_MB in memory-limit.py).
MAX_EMULATOR_MB = 5_000
# One round can be long enough to reach its limit, where it has one. So there it is also replaced between
# two tests once it has less than this left: above 6 GB, by the usual limit. Tests were seen to add up to
# 25 MB a second, so one may take two minutes; most take 10 to 30 seconds.
ROOM_FOR_A_TEST_MB = 3 * 1024

# How many runners GitHub splits the full set over (e2e.yml).
RUNNERS = 4
# How many tests each of them has at most in a run of some tests, up to that many runners.
TESTS_PER_RUNNER = 12

# The lock beside those of the shared queue that the run whose turn it is with the emulator holds, for
# builds to leave its emulator the memory (build-memory.py). The companion repos only use numbered ones.
EMULATOR_SLOT = "slot-emulator.lock"
# What the note in a slot has in it once no build is to be expected from its run. Older versions of these
# scripts put it in the slot they built in, and leave a build's memory to any other `e2e` in a slot.
BUILT = "(built)"

AVD_PREFIX = "fetch-e2e-"

# Where Linux shows what a kernel that ended had kept in memory.
PSTORE = "/sys/fs/pstore"
# In REPORTS, with a number. e2e.yml uploads the reports of a run that passed too if there is one.
LOST_FOLDER = "lost-emulator"
# How many of the kernel's last lines the run's log has. A panic says what it was in the first of about 40.
LAST_LINES = 45

# Seconds.
POLL = 0.2
BOOT_TIMEOUT = 300
INSTALL_TIMEOUT = 300
# Of the emulator and its system image, a download of 2 GB, which takes GitHub's runners one minute.
SDK_TIMEOUT = 600
ADB_TIMEOUT = 60
TEST_TIMEOUT = 480
# How long the repeats of failed tests may take, and until when after the run began another may start,
# before e2e.yml's limit of 90 minutes ends the job without a result.
REPEATS_TIMEOUT = float(os.environ.get("FETCH_E2E_REPEATS") or 20 * 60)
REPEATS_END = 75 * 60
CLEANUP_TIMEOUT = 60
# How long an emulator that adb has lost may take to answer again. One that Android restarted takes about 10.
ANSWER_TIMEOUT = float(os.environ.get("FETCH_E2E_ANSWER") or 60)

# An emulator may be lost once during a test, which then runs again on a new one. If it happens again, that test has
# failed: something in it may bring the phone down.
LOSSES_OF_A_TEST = 2
# And this many end the run. Each costs it up to three minutes, and by chance it is one in 130 emulators. One that froze
# counts as two: it is only noticed once the test's time is up, and four of those would take the job's 45 minutes.
LOSSES_OF_A_RUN = 4

# A kept emulator is its checkout's own for as long as nobody else wants one. While another run waits,
# it is ended once unused for UNUSED, enough to change a test and run it again, or at its next pause
# once that run has waited WAITED in all, however often it is used. Starting another costs a minute.
# Script tests have shorter minutes, and look around more often than once a second.
MINUTE = float(os.environ.get("FETCH_E2E_MINUTE") or 60)
LOOK = float(os.environ.get("FETCH_LOOK") or 1)
UNUSED = 5 * MINUTE
WAITED = 15 * MINUTE
# The first in line holds the turn only for moments while it looks around. Longer is another's turn.
PATIENCE = 5


class Failure(Exception):
    """Something that ends the run, told to the user without a traceback."""


class Lost(Failure):
    """The emulator is gone, or has restarted, and with it what was running on it. After [bury] comes another."""

    # What the test had said until then, and what it came to if that was known already.
    output = ""
    result: "Result | None" = None
    # How many of LOSSES_OF_A_RUN it is.
    counts_as = 1


def say(message: str):
    print(message, flush=True)


def tool(*path: str) -> Path:
    return SDK.joinpath(*path)


def image_directory() -> Path:
    return SDK.joinpath(*IMAGE.split(";"))


def cache_directory() -> Path:
    """For the files of all runs, on disk: `/tmp` is held in memory on some hosts."""
    return Path(os.environ.get("XDG_CACHE_HOME") or Path.home() / ".cache") / "fetch-e2e"


def avd_name(root: Path | str) -> str:
    return AVD_PREFIX + hashlib.sha256(str(root).encode()).hexdigest()[:10]


def state_directory() -> Path:
    """This checkout's emulator."""
    return cache_directory() / avd_name(ROOT).removeprefix(AVD_PREFIX)


def remove(directory: Path):
    shutil.rmtree(directory, ignore_errors=True)
    try:
        directory.parent.rmdir()
    except OSError:
        pass  # Another run has files in there, or nobody ever had.


def dies_with_parent():
    """Runs in a child before it starts: Linux ends it should this script be killed outright."""
    if sys.platform == "linux":
        pr_set_pdeathsig = 1
        ctypes.CDLL(None).prctl(pr_set_pdeathsig, signal.SIGKILL)


def script(name: str):
    """Another of the scripts beside this one."""
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location(Path(name).stem.replace("-", "_"), ROOT / "scripts" / name)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


# Now, as the checkout may have other scripts by the time of its turn with the emulator.
limits = script("memory-limit.py")


# --- Processes -----------------------------------------------------------------------------


def started_at(pid: int) -> str | None:
    """When [pid] started, which tells it from a later process with the same number."""
    try:
        return (PROC / str(pid) / "stat").read_text().rpartition(")")[2].split()[19]
    except (OSError, IndexError):
        return None


def is_there(pid: int) -> bool:
    try:
        os.kill(pid, 0)
    except OSError:
        return False
    return True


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
        self.name = f"{AVD_PREFIX}{self.home.name}"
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
        # Whether tests may reach the network. Such an emulator is for one run and never kept.
        self.is_online = False
        # Whether it has all of DISPLAY's pixels, for `--full-size`.
        self.is_full_size = False
        # Whether the device at [serial] said that it is this emulator.
        self.is_verified = False
        # Of the kernel that runs on it, once it is up. Another means that Android has restarted.
        self.boot_id: str | None = None
        # The test it runs or ran last, the one it is about to run, and the last on the emulator before it.
        self.test: str | None = None
        self.next_test: str | None = None
        self.earlier_test: str | None = None
        # Whether it was lost, and there is no other yet ([renew]).
        self.is_buried = False
        # Those of this run that were lost before it, for outcome.json.
        self.lost: list[dict] = []
        self.losses = 0
        self.limit = limits.Limit("the emulator", limits.EMULATOR_MB)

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
        # An older version of this script knew no other size.
        self.is_full_size = record.get("fullSize", True)
        self.limit = limits.Limit.of_process("the emulator", pid)
        return True

    def is_in_use(self) -> bool:
        """Whether its run is still there: a second look, for a run with another DEV_TURN_DIR."""
        if self.kept_at is not None or not self.user:
            return False
        pid, started = self.user
        return started is not None and started_at(pid) == started

    def start(self, keep: bool):
        self.discard()
        self.earlier_test = self.next_test or self.test or self.earlier_test
        self.boot_id = self.test = self.next_test = None
        self.is_buried = False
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
            **{name: str(value if self.is_full_size else value // 2) for name, value in DISPLAY.items()},
            "hw.ramSize": "3072",
            "image.sysdir.1": f"{IMAGE.replace(';', '/')}/",
            "tag.id": IMAGE.split(";")[2],
        }
        (avd / "config.ini").write_text("".join(f"{key}={value}\n" for key, value in settings.items()))

        port = free_port()
        self.serial = f"emulator-{port}"
        command = [str(tool("emulator", "emulator")), "-avd", self.name, "-port", str(port), "-gpu", GPU]
        command += ["-no-window", "-no-audio", "-no-boot-anim", "-no-snapshot", "-no-metrics"]
        if self.is_online:
            # The host's own may be one that only the host can ask.
            command += ["-dns-server", "8.8.8.8"]

        self.user = [os.getpid(), started_at(os.getpid())]

        def before_it_runs():
            # In the emulator's own process, so there is never one without a word of whose it is.
            self.pid = os.getpid()
            self.started = started_at(self.pid)
            self.note()
            if not keep:
                dies_with_parent()

        self.limit = limits.Limit("the emulator", limits.EMULATOR_MB)
        REPORTS.mkdir(parents=True, exist_ok=True)
        with (REPORTS / "emulator.log").open("wb") as log:
            self.process = subprocess.Popen(
                # Which becomes the emulator, in the same process.
                self.limit.wrap(command),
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
        record |= {"root": str(ROOT), "user": self.user, "kept": kept_at, "fullSize": self.is_full_size}
        # At once: with half a record, after a run that was killed, nobody would know it for ours.
        new = self.record.with_suffix(".new")
        new.write_text(json.dumps(record))
        new.replace(self.record)

    def adb(self, *arguments: str, timeout: float = ADB_TIMEOUT, check: bool = True) -> str:
        """Runs an adb command on this emulator and no other device, and returns what it printed."""
        if not self.is_verified:
            raise Failure("Refusing to use adb: no emulator of this run has been verified.")
        try:
            output = self._adb(*arguments, timeout=timeout, check=check)
        except Failure:
            self.fail_if_lost()
            raise
        # Before a test is made to answer for an emulator that is gone.
        try:
            self.fail_if_ended()
        except Lost as lost:
            lost.output = output.decode(errors="replace")
            raise
        return output.decode(errors="replace")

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
        self.limit.group = limits.limited_group_of(self.pid)
        self.note()
        return True

    def fail_if_ended(self):
        """Fails if Linux ended the emulator to free memory, or it stopped by itself."""
        is_running = self.is_running()
        # While that memory is freed, its process is still there.
        if (not is_running or self.limit.group) and (told := self.limit.explain()):
            raise Failure(told)
        if not is_running:
            log = (REPORTS / "emulator.log").read_text(errors="replace") if self.process else ""
            # One that never came up would not the next time either.
            kind = Lost if self.boot_id else Failure
            raise kind("The emulator stopped by itself.\n" + "\n".join(log.splitlines()[-15:]))

    def fail_if_lost(self):
        """Fails if the emulator ended, does not answer any more, or has restarted since it was up."""
        self.fail_if_ended()
        if not self.boot_id:
            return
        deadline = time.monotonic() + ANSWER_TIMEOUT
        while not (boot_id := self.read_boot_id()):
            self.fail_if_ended()
            if time.monotonic() > deadline:
                frozen = Lost(f"The emulator has not answered for {ANSWER_TIMEOUT:.0f} s.")
                frozen.counts_as = 2
                raise frozen
            time.sleep(POLL)
        if boot_id != self.boot_id:
            raise Lost("Android restarted by itself.")

    def read_boot_id(self) -> str | None:
        told = self._adb("shell", "cat /proc/sys/kernel/random/boot_id", timeout=10, check=False).decode(errors="replace")
        return told.strip() if re.fullmatch(r"[0-9a-f-]{36}\s*", told) else None

    def save_last_words(self, folder: Path):
        """Saves to [folder] what an Android that has restarted still knows of its end. Never fails for want of it."""

        def ask(command: str) -> bytes:
            return self._adb("shell", command, timeout=20, check=False)

        if not self.is_running() or not self.read_boot_id():
            return
        self._adb("root", check=False)
        # Which starts adb's end of it anew.
        deadline = time.monotonic() + 30
        while ask("id -u").strip() != b"0" and time.monotonic() < deadline:
            time.sleep(POLL)
        # The memory that a restart leaves alone, where the kernel keeps its last messages.
        for name in re.findall(r"^[\w.-]+$", ask(f"ls {PSTORE}").decode(errors="replace"), re.MULTILINE):
            if "ramoops" in name:
                (folder / f"{name}.txt").write_bytes(self._adb("exec-out", f"cat {PSTORE}/{name}", timeout=20, check=False))
        # Android's log of before, which it keeps there too, and of its start since.
        (folder / "logcat-before.txt").write_bytes(ask("logcat -L -d -b all"))
        (folder / "logcat.txt").write_bytes(ask("logcat -d -b all"))
        # Last, as Android only works it out some way into its start.
        reason = "for name in sys.boot.reason sys.boot.reason.last ro.boot.bootreason; do echo $name: $(getprop $name); done"
        deadline = time.monotonic() + 30
        while not re.search(rb": \S", told := ask(reason)) and time.monotonic() < deadline:
            time.sleep(POLL)
        (folder / "boot-reason.txt").write_bytes(told)

    def is_running(self) -> bool:
        if self.process is not None:
            return self.process.poll() is None
        # Until the process is gone: it has no command line any more while its memory is freed.
        return self.pid is not None and started_at(self.pid) == self.started

    def is_bloated(self) -> bool:
        # Under a limit, with what was moved to swap, which that leaves only little of.
        fields = ("VmRSS", "VmSwap") if self.limit.group else ("VmRSS",)
        return sum(memory_mb(f"{self.pid}/status", held) or 0 for held in fields) > MAX_EMULATOR_MB

    def is_booted(self) -> bool:
        self.fail_if_ended()
        if not self.is_verified and not self.verify():
            return False
        if self.shell("getprop sys.boot_completed", timeout=10, check=False) != "1":
            return False
        self.boot_id = self.read_boot_id()
        return self.boot_id is not None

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
        remove(self.home)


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
    """Gradle, building the app and its tests, and the APKs of that build.

    The APKs are this run's own copies, taken before anything else may build here: until they are
    installed, the checkout can change and be built again. Their directory is named for the process of
    the run, so that a later one can delete what a killed one left.
    """

    def __init__(self, is_debuggable: bool = False):
        delete_leftovers()
        self.directory = cache_directory() / f"apks-{os.getpid()}-{started_at(os.getpid())}"
        self.apks: list[Path] = []
        command = [str(ROOT / "gradlew"), "-p", str(ROOT), *GRADLE_TASKS, f"-Pfetch.abi={ABI}"]
        # Android ignores what it compiled of an app that is debuggable ([compile_fetch]).
        self.is_debuggable = is_debuggable
        if not is_debuggable:
            command.append("-Pfetch.notDebuggable")
        self.limit = limits.BuildLimit()
        self.process = subprocess.Popen(
            self.limit.wrap(command),
            # Which Gradle's daemon notes as whose build it is.
            cwd=ROOT,
            stdin=subprocess.DEVNULL,
            # Nothing it is asked to do needs a device. Should that change, not the phone.
            env={**os.environ, "ANDROID_SERIAL": "emulator-none"},
            start_new_session=True,
            preexec_fn=dies_with_parent,
        )

    def is_done(self) -> bool:
        if self.apks:
            return True
        status = self.process.poll()
        if status:
            raise Failure("\n".join(["The build failed.", *filter(None, [self.limit.explain()])]))
        if status == 0:
            self.take_apks()
        return status == 0

    def take_apks(self):
        self.directory.mkdir(parents=True)
        for number, output in enumerate(APKS):
            copy = self.directory / f"{number}.apk"
            # Takes no space where the file system can share it, which GNU's cp asks for.
            if subprocess.run(["cp", "--", str(built_apk(output)), str(copy)]).returncode != 0:
                raise Failure(f"Could not copy the APKs to {self.directory}.")
            self.apks.append(copy)

    def stop(self):
        """Ends the build if it still runs, and deletes the copies."""
        if self.process.poll() is None:
            # The client passes its end on to the daemon, which cancels the build.
            os.killpg(self.process.pid, signal.SIGTERM)
            try:
                self.process.wait(timeout=20)
            except subprocess.TimeoutExpired:
                os.killpg(self.process.pid, signal.SIGKILL)
                self.process.wait()
        remove(self.directory)


class Installation:
    """sdkmanager, installing the packages of the emulator that this machine does not have."""

    def __init__(self, packages: list[str]):
        self.begun = time.monotonic()
        # Its progress is hundreds of lines, of interest only if it fails.
        self.log = REPORTS / "sdkmanager.log"
        with self.log.open("wb") as log:
            self.process = subprocess.Popen(
                [str(tool("cmdline-tools", "latest", "bin", "sdkmanager")), *packages],
                stdin=subprocess.DEVNULL,
                stdout=log,
                stderr=subprocess.STDOUT,
                start_new_session=True,
                preexec_fn=dies_with_parent,
            )

    def is_done(self) -> bool:
        status = self.process.poll()
        if status is None and time.monotonic() - self.begun < SDK_TIMEOUT:
            return False
        # It may also leave a package out and call that a success.
        if status != 0 or missing_packages():
            told = re.split(r"[\r\n]+", self.log.read_text(errors="replace").strip())
            raise Failure("Could not install the emulator.\n" + "\n".join(told[-15:]))
        return True

    def stop(self):
        if self.process.poll() is None:
            os.killpg(self.process.pid, signal.SIGKILL)
            self.process.wait()


def delete_leftovers(has_turn: bool = False):
    """Deletes the files of runs that were killed, from any checkout.

    Those of emulators only with the turn, as no other run can be about to start one then.
    """
    for directory in cache_directory().glob("apks-*-*"):
        _, pid, started = directory.name.split("-")
        if not (is_there(int(pid)) and str(started_at(int(pid))) == started):
            remove(directory)
    if has_turn:
        for record in cache_directory().glob("*/emulator.json"):
            emulator = Emulator(record.parent)
            if not emulator.find():
                emulator.discard()


class Result:
    def __init__(self, test: str, seconds: float, problem: str | None):
        self.test = test
        self.seconds = seconds
        self.problem = problem


def built_apk(directory: Path) -> Path:
    """The APK Gradle wrote to [directory], if it is Fetch Dev's, its tests' or one of theirs."""
    metadata = json.loads((directory / "output-metadata.json").read_text())
    if metadata["applicationId"] not in (APP, TESTS, *LINK_APPS):
        raise Failure(f"Refusing to install {metadata['applicationId']}: only {APP} is for testing.")
    return directory / metadata["elements"][0]["outputFile"]


def prepare(emulator: Emulator):
    """What a test should not have to deal with, once per boot."""
    for command in (
        # Another app's crash or slow start is not to cover Fetch.
        "settings put global hide_error_dialogs 1",
        # Offline for good: a page's own server is on the emulator, and uBlock Origin's install and
        # anything else that would go online fails at once, the same way every time.
        f"cmd connectivity airplane-mode {'disable' if emulator.is_online else 'enable'}",
        "svc power stayon true",
        "locksettings set-disabled true",
        # The system's own animations. Fetch's stay on: without them it takes other paths.
        "settings put global window_animation_scale 0",
        "settings put global transition_animation_scale 0",
        "settings put secure immersive_mode_confirmations confirmed",
        "wm dismiss-keyguard",
    ):
        emulator.shell(command)
    network = r"Active default network: " + (r"\d" if emulator.is_online else "none")
    await_true(
        f"The emulator did not go {'online' if emulator.is_online else 'offline'}.",
        lambda: re.search(network, emulator.shell("dumpsys connectivity")) is not None,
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


def tests_on(emulator: Emulator, build: Build, keep: bool) -> list[str]:
    while True:
        try:
            return list_tests(emulator)
        except Lost as lost:
            bury(emulator, lost)
            renew(emulator, build, keep)


def tests_in_sources() -> list[str]:
    """The tests as the sources have them, for what has to be known before there is a build."""
    tests = []
    for source in sorted((ROOT / "app/src/androidTest").rglob("*.kt")):
        text = source.read_text()
        package = re.search(r"^package (\S+)", text, re.MULTILINE)
        name = None
        for found in re.finditer(r"^(?:\w+ )*class (\w+)|^\s*@Test\b.*?\bfun (\w+)", text, re.MULTILINE | re.DOTALL):
            name = found[1] or name
            if found[2] and package:
                tests.append(f"{package[1]}.{name}#{found[2]}")
    return tests


def is_upgrade_step(test: str) -> bool:
    return test.startswith(f"{UPGRADE_TEST}#")


def matching(tests: list[str], names: list[str], origin: str = "There are") -> list[str]:
    """Those of [tests] that any of [names] is part of, or all without names. Each name has to match one.

    Never the steps of the upgrade test, which this run could not give what they need.
    """
    steps = [test for test in tests if is_upgrade_step(test)]
    tests = [test for test in tests if not is_upgrade_step(test)]
    for name in names:
        if not any(name.lower() in test.lower() for test in tests) and any(name.lower() in step.lower() for step in steps):
            raise Failure(
                f"{name!r} is a test that needs the network, and this run is offline. Run it by itself, with "
                "./scripts/dev.sh e2e --ublock-upgrade or, on GitHub, "
                "gh workflow run e2e.yml --ref <branch> -f ublock_upgrade=true."
            )
    unknown = [name for name in names if not any(name.lower() in test.lower() for test in tests)]
    if unknown:
        listed = "\n".join(f"  {test}" for test in tests)
        raise Failure(f"No test matches {' or '.join(map(repr, unknown))}. {origin}:\n{listed}")
    return [test for test in tests if not names or any(name.lower() in test.lower() for name in names)]


def matching_in_sources(names: list[str]) -> list[str]:
    """As [matching], before there is a build. Sources without any test leave it to the build's own list."""
    tests = tests_in_sources()
    return matching(tests, names, "The sources have") if tests else []


def runners_for(chosen: int, repeat: int, tests: int) -> int:
    """How many of GitHub's runners share [repeat] rounds of the [chosen] ones of all [tests].

    Each spends minutes on its setup, so a few tests stay on one. Repeats are less urgent and would soon
    take every runner, which other repositories need too: they get only as many as keep each from having
    more to run than in the full set.
    """
    if not tests:
        return RUNNERS
    is_targeted = repeat == 1 and chosen < tests
    each = TESTS_PER_RUNNER if is_targeted else math.ceil(tests / RUNNERS)
    return min(RUNNERS, math.ceil(chosen * repeat / each))


def plan(options: argparse.Namespace):
    """Prints the shards that [options] are worth, as an output of a step in e2e.yml."""
    if options.ublock_upgrade:
        # Its steps depend on each other, so they are never split.
        print("shards=[1]")
        return
    chosen = len(matching_in_sources(options.filter))
    count = runners_for(chosen, options.repeat, len(matching_in_sources([])))
    print(f"{chosen * options.repeat} to run, on {count} of {RUNNERS} runners.", file=sys.stderr)
    print(f"shards={list(range(1, count + 1))}")


def share(
    tests: list[str], repeat: int, shard: tuple[int, int] | None, times: dict[str, int] | None = None
) -> list[tuple[int, str]]:
    """What to run, by round: every test [repeat] times, or the part of that which is [shard]'s.

    Every shard works this out for itself, so it goes by nothing but what is the same for all of them: the
    tests, and the [times] they took before, which the run's `plan` hands to each. The longest goes first, each
    to the shard that has the least to do until then. So whatever the times say, each run is one shard's, and no
    shard is without one while another has two. A test without a time counts as an average one, and without any
    times they are dealt out in the order of their names, as those of a class take about as long as each other.
    Only whole numbers, whose sum does not depend on the order in which a shard's build lists its tests.
    """
    runs = [(number, test) for test in (sorted(tests) if shard else tests) for number in range(1, repeat + 1)]
    if shard:
        index, count = shard
        times = times or {}
        known = [times[test] for test in tests if test in times]
        average = sum(known) // len(known) if known else 1
        due = {run: times.get(run[1], average) for run in runs}
        loads = [(0, number) for number in range(1, count + 1)]
        mine = set()
        # Which keeps the order of runs that take equally long.
        for run in sorted(runs, key=lambda run: -due[run]):
            load, number = heapq.heappop(loads)
            if number == index:
                mine.add(run)
            heapq.heappush(loads, (load + due[run], number))
        runs = [run for run in runs if run in mine]
    return sorted(runs, key=lambda run: run[0])


def known_times() -> dict[str, int]:
    """How many milliseconds each test took in the last full run on main, as the workflow says (scripts/e2e-main.py).

    Only an even split depends on them, so what makes no sense is left out rather than an error.
    """
    try:
        told = json.loads(os.environ.get("FETCH_E2E_TIMES") or "{}")
    except ValueError:
        told = None
    if not isinstance(told, dict):
        say("The times of the tests cannot be read. Splitting them by their number.")
        return {}
    return {
        f"{TEST_PACKAGE}{test}": round(seconds * 1000)
        for test, seconds in told.items()
        if isinstance(seconds, (int, float)) and 0.001 <= seconds <= TEST_TIMEOUT
    }


def previous_release():
    """The uBlock Origin that main pinned before this checkout's: on a branch that moves the pin, what main
    has, and otherwise what the pin's history has."""
    bump = script("ublock-bump.py")

    def pin_at(commit: str):
        try:
            return bump.pinned_release(git("show", f"{commit}:{PIN}"))
        except (Failure, bump.BumpError):
            return None  # No such branch, or from before the pin was written like this.

    try:
        current = bump.pinned_release((ROOT / PIN).read_text())
    except bump.BumpError as error:
        raise Failure(str(error)) from error
    for commit in ["origin/main", *git("log", "--first-parent", "--format=%H", "--", PIN).split()]:
        pin = pin_at(commit)
        if pin and bump.version_key(pin.version) < bump.version_key(current.version):
            return pin, current
    raise Failure(
        f"No uBlock Origin older than {current.version} is in this checkout's history of {PIN}. "
        "A shallow clone has none: run git fetch --unshallow."
    )


def git(*arguments: str) -> str:
    result = subprocess.run(["git", "-C", str(ROOT), *arguments], capture_output=True, text=True, timeout=60)
    if result.returncode != 0:
        raise Failure(f"git {' '.join(arguments)} failed:\n{result.stderr.strip()}")
    return result.stdout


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


def run_test(
    emulator: Emulator, test: str, evidence: Path, arguments: dict[str, str] | None = None, keeps_data: bool = False
) -> Result:
    """Runs [test] alone, in a new process of a Fetch that has never been used, unless it [keeps_data]."""
    start = time.monotonic()
    emulator.next_test = test
    # A restart that nothing has met yet, which the test would otherwise have to answer for.
    emulator.fail_if_lost()
    installed = installed_at(emulator)
    # Before the clean-up, which a test that fails to start may have to be explained by.
    emulator.adb("logcat", "-c", check=False)
    # Another test may have been stopped with the display resized.
    for command in ("wm size reset", "wm density reset", *([] if keeps_data else [f"pm clear {APP}"])):
        emulator.shell(command)
    if left := await_cleanup(emulator):
        keep_steps(test, time.monotonic() - start, left, "")
        collect(emulator, "", evidence)
        return Result(test, time.monotonic() - start, left)
    # Asked at the first download, by a dialog that is Android's and not what is tested.
    emulator.shell(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")
    given = "".join(f" -e {name} '{value}'" for name, value in (arguments or {}).items())
    if not arguments:
        # The runner would wait up to two seconds for Fetch to close, which is stopped below anyway. The steps of an
        # upgrade, which alone are given something, keep that time: one leaves its data to the next.
        given = " -e waitForActivitiesToComplete false"
    emulator.test, emulator.next_test = test, None
    output = emulator.shell(f"am instrument -w -r -e class '{test}'{given} {RUNNER}", timeout=TEST_TIMEOUT, check=False)
    problem = problem_in(output)
    try:
        # Before the test has to answer for it, and before it leaves anything: it will run again.
        if problem:
            emulator.fail_if_lost()
        if is_replaced := installed_at(emulator) != installed:
            emulator.fail_if_lost()
    except Lost as lost:
        lost.output = output
        raise
    keep_steps(test, time.monotonic() - start, problem, output)
    if is_replaced:
        # What is installed now is not this checkout's build, so nothing after this would count.
        raise Failure(f"Something else installed {APP} on {emulator.serial} during {test}. Run the tests again.")
    try:
        if problem:
            collect(emulator, output, evidence)
        emulator.shell(f"am force-stop {APP}")
    except Lost as lost:
        # Too late to change what the test came to.
        lost.result = Result(test, time.monotonic() - start, problem)
        raise
    return Result(test, time.monotonic() - start, problem)


def keep_steps(test: str, seconds: float, problem: str | None, output: str):
    """Adds a line to steps.jsonl, of all tests: how long each step took (Steps.kt), also where the test passed."""
    steps = []
    for _, values in statuses(output):
        try:
            steps += [json.loads(values["step"])] if "step" in values else []
        except ValueError:
            pass  # Cut off, with the test.
    kept = {"test": test.removeprefix(TEST_PACKAGE), "seconds": round(seconds, 1), "passed": not problem, "steps": steps}
    with (REPORTS / "steps.jsonl").open("a") as file:
        file.write(json.dumps(kept) + "\n")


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


class Outcome:
    """What a run came to, in outcome.json: scripts/e2e-main.py makes one verdict of all shards'."""

    def __init__(self, shard: tuple[int, int] | None, planned: int, repeat_failed: int | None, lost: list[dict]):
        self.shard = shard or (1, 1)
        self.planned = planned
        self.repeat_failed = repeat_failed or 0
        self.results: list[Result] = []
        # By failed test, the error of each repeat, or null where it passed.
        self.repeats: dict[str, list[str | None]] = {}
        self.finished = False
        # The emulator's own list, which goes on growing.
        self.lost = lost

    def write(self):
        failures = {}
        for result in self.results:
            if result.problem:
                failures.setdefault(result.test, shorten(result.problem))
        content = {
            "shard": self.shard,
            "planned": self.planned,
            "ran": len(self.results),
            "repeatFailed": self.repeat_failed,
            # False until the last repeat is over, so that a run which breaks off is no pass.
            "finished": self.finished,
            # For later runs to share the tests by. One that failed has waited in vain for something.
            "times": self.times(),
            # Also of a run that passes. Every one that was lost, when, and what the kernel said last.
            "lost": self.lost,
            "failed": [
                {"test": test, "error": error, "repeats": self.repeats.get(test, [])} for test, error in failures.items()
            ],
        }
        (REPORTS / "outcome.json").write_text(json.dumps(content, indent=2))

    def times(self) -> dict[str, float]:
        passed: dict[str, list[float]] = {}
        for result in self.results:
            if not result.problem:
                passed.setdefault(result.test.removeprefix(TEST_PACKAGE), []).append(result.seconds)
        return {test: round(statistics.median(seconds), 1) for test, seconds in passed.items()}


def shorten(problem: str) -> str:
    return "\n".join(problem.splitlines()[:12])[:2000]


def bring_up(emulator: Emulator, build: Build, keep: bool):
    """[set_up], on another emulator if this one is lost meanwhile."""
    while True:
        try:
            return set_up(emulator, build)
        except Lost as lost:
            bury(emulator, lost)
            fail_if_too_many(emulator)
            emulator.start(keep=keep)


def renew(emulator: Emulator, build: Build, keep: bool):
    fail_if_too_many(emulator)
    emulator.stop()
    emulator.start(keep=keep)
    bring_up(emulator, build, keep)


def bury(emulator: Emulator, lost: Lost):
    """Ends a lost emulator, keeps what it left in a folder of its own and says so."""
    number = len(emulator.lost) + 1
    folder = REPORTS / f"{LOST_FOLDER}.{number}"
    folder.mkdir(parents=True, exist_ok=True)
    tests = (emulator.next_test, emulator.test, emulator.earlier_test)
    before, during, earlier = (test and test.removeprefix(TEST_PACKAGE) for test in tests)
    if before:
        when = f"between {during} and {before}" if during else f"before {before}"
    elif during:
        when = f"{'after' if lost.result else 'during'} {during}"
    else:
        when = f"while it was set up, after {earlier}" if earlier else "before the first test"
    say(f"  LOST the emulator {when}. {lost}")
    try:
        emulator.save_last_words(folder)
    except (Failure, OSError) as error:
        say(f"      Its last words could not be saved: {error}")
    if "INSTRUMENTATION_" in lost.output:
        (folder / "instrumentation.txt").write_text(lost.output)
    emulator.stop()
    if (log := REPORTS / "emulator.log").exists():
        shutil.copy(log, folder)
    cause, told = last_words(folder)
    emulator.is_buried = True
    emulator.losses += lost.counts_as
    emulator.lost.append({"when": when, "test": during or before or earlier, "what": str(lost).splitlines()[0], "cause": cause})
    say("\n".join(f"      {line}" for line in [cause, *told, f"All of it: {folder}"]))


def fail_if_too_many(emulator: Emulator):
    """Before another is started: with the last one, a run may still finish."""
    if emulator.losses >= LOSSES_OF_A_RUN:
        raise Failure(
            f"Lost {len(emulator.lost)} emulators in this run, the last {emulator.lost[-1]['when']}. That is no accident "
            "any more, so it ends here and does not run the tests that are left."
        )


# What the kernel calls its own end: the error, and the panic that may follow and may say no more than that there was one.
KERNELS_END = (r"(?:kernel BUG|BUG|Unable to handle|general protection fault|Oops)\b.*", r"Kernel panic - .*")


def last_words(folder: Path) -> tuple[str, list[str]]:
    """Why Android restarted, in a line, and the kernel's last lines, by what [Emulator.save_last_words] left in [folder]."""

    def read(name: str) -> list[str]:
        file = folder / name
        return [line.rstrip() for line in file.read_text(errors="replace").splitlines()] if file.exists() else []

    # Cut to what follows its level and time.
    said = [re.sub(r"^(?:<\d+>)?\[\s*[\d.]+\]\s*", "", line) for line in read("console-ramoops-0.txt") if line.strip()]
    ends = (next(filter(None, (re.search(end, line) for line in said)), None) for end in KERNELS_END)
    if found := [end[0][:200] for end in ends if end]:
        return "; ".join(found), said[-LAST_LINES:]
    reason = next((line.partition(": ")[2] for line in read("boot-reason.txt") if line.partition(": ")[2]), "")
    if said:
        return f"The kernel named no cause. Its last message: {said[-1][:200]}. Boot reason: {reason or 'none'}", said[-LAST_LINES:]
    return "The kernel left no messages." + (f" Boot reason: {reason}" if reason else ""), []


def tell_lost(lost: list[dict]):
    """Once more at the end of the run, where it is seen, however the tests went."""
    if not lost:
        return
    many = f"{len(lost)} emulator{'s' if len(lost) > 1 else ''}"
    say(f"Lost {many} in this run:")
    say("\n".join(f"  {loss['when']}: {loss['what']} {loss['cause']}" for loss in lost))
    if os.environ.get("GITHUB_ACTIONS"):
        # On the run's page, also if it passed.
        say(f"::warning title=Lost {many}::" + "; ".join(f"{loss['when']}: {loss['cause']}" for loss in lost))


def set_up(emulator: Emulator, build: Build):
    """Waits for the emulator and the build, if that still runs, and installs Fetch, its tests and their apps."""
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
    # It may have restarted while the build went on.
    emulator.fail_if_lost()
    say(f"Installing after {time.monotonic() - begun:.0f} s.")
    for apk in build.apks:
        emulator.adb("install", "-r", "-t", str(apk), timeout=INSTALL_TIMEOUT)
    if not build.is_debuggable:
        compile_fetch(emulator)
    close_error_dialogs(emulator)
    say(f"Installed after {time.monotonic() - begun:.0f} s.")


def compile_fetch(emulator: Emulator):
    """Has Android compile Fetch and the tests, once rather than bit by bit in every test, each of which starts them anew."""
    for package in (APP, TESTS):
        told = emulator.shell(f"cmd package compile -m speed -f {package}", timeout=INSTALL_TIMEOUT, check=False)
        if told != "Success":
            # The tests are as good without, and only take longer.
            say(f"Android did not compile {package}: {told or 'no answer'}")


def run_all(emulator: Emulator, build: Build, options: argparse.Namespace, expected: int, begun: float) -> bool:
    """Runs what [options] ask for, of which the sources had [expected] when the run began, at [begun]."""
    repeat, shard = options.repeat, options.shard
    chosen = matching(tests_on(emulator, build, options.keep), options.filter)
    times = known_times() if shard else {}
    runs = share(chosen, repeat, shard, times)
    if shard:
        total = len(chosen) * repeat
        if 0 < expected < min(total, shard[1]):
            # Those shards have passed without looking further, so this must not.
            raise Failure(
                f"There are {total} tests to run, but only {expected} by the sources, so shards after "
                f"{expected} left theirs out. tests_in_sources in scripts/e2e.py has to find them all."
            )
        known = sum(test in times for test in chosen)
        by = f", shared by the time that {known} of them took before" if known else ""
        say(f"Shard {shard[0]} of {shard[1]} runs {len(runs)} of {total}{by}.")
    outcome = Outcome(shard, len(runs), options.repeat_failed, emulator.lost)
    try:
        outcome.write()
        passed = run_chosen(emulator, build, options, outcome, runs)
        if not passed and options.repeat_failed:
            passed = repeat_failed(emulator, build, options, outcome, begun + REPEATS_END)
        outcome.finished = True
    finally:
        # Also of a run that ends for the emulators it lost.
        outcome.write()
    return passed


def run_chosen(
    emulator: Emulator, build: Build, options: argparse.Namespace, outcome: Outcome, runs: list[tuple[int, str]]
) -> bool:
    repeat, results = options.repeat, outcome.results
    for round_number, in_round in itertools.groupby(runs, key=lambda run: run[0]):
        if repeat > 1:
            say(f"Round {round_number} of {repeat}")
            if results:
                restart_if_bloated(emulator, build, options.keep)
        for _, test in in_round:
            if results:
                replace_if_nearly_full(emulator, build, options.keep)
            label = test.removeprefix(TEST_PACKAGE)
            folder = label.replace("#", ".") + (f".{round_number}" if repeat > 1 else "")
            result = run_despite_losses(emulator, build, options.keep, test, REPORTS / folder)
            results.append(result)
            tell(result, label, REPORTS / folder)
            write_report(results)
            outcome.write()
    return summary(results)


def run_despite_losses(emulator: Emulator, build: Build, keep: bool, test: str, evidence: Path) -> Result:
    """[run_test], from its beginning on a new emulator if this one is lost, but only once for each test of a run.

    One that is lost before the test begins says nothing about it, and only counts for the run.
    """
    while True:
        # Only now, as the last test needs no other.
        if emulator.is_buried:
            renew(emulator, build, keep)
        begun = time.monotonic()
        try:
            return run_test(emulator, test, evidence)
        except Lost as lost:
            bury(emulator, lost)
            if lost.result:
                return lost.result
            label = test.removeprefix(TEST_PACKAGE)
            times = sum(loss["when"] == f"during {label}" for loss in emulator.lost)
            if emulator.lost[-1]["when"] == f"during {label}" and times >= LOSSES_OF_A_TEST:
                problem = f"The emulator was lost during this test, {times} times in this run. {emulator.lost[-1]['cause']}"
                result = Result(test, time.monotonic() - begun, problem)
                keep_steps(test, result.seconds, problem, lost.output)
                shutil.copytree(REPORTS / f"{LOST_FOLDER}.{len(emulator.lost)}", evidence, dirs_exist_ok=True)
                return result


def repeat_failed(
    emulator: Emulator, build: Build, options: argparse.Namespace, outcome: Outcome, end: float
) -> bool:
    """Repeats each failed test on a new emulator, and returns whether all of them passed every time.

    In rounds of all of them, so that when a change broke many tests, each has failed again long before
    the time is up. A test whose repeats did not all fit is no pass.
    """
    tests = list(dict.fromkeys(result.test for result in outcome.results if result.problem))
    outcome.repeats = {test: [] for test in tests}
    say(f"Repeating {len(tests)} failed, {options.repeat_failed} times each, on a new emulator.")
    end = min(end, time.monotonic() + REPEATS_TIMEOUT)
    renew(emulator, build, options.keep)
    for number in range(1, options.repeat_failed + 1):
        if number > 1:
            restart_if_bloated(emulator, build, options.keep)
        for index, test in enumerate(tests):
            if time.monotonic() > end:
                say(f"Stopped in round {number} of {options.repeat_failed}: no time is left for more.")
                return False
            if number > 1 or index > 0:
                replace_if_nearly_full(emulator, build, options.keep)
            label = test.removeprefix(TEST_PACKAGE)
            evidence = REPORTS / f"{label.replace('#', '.')}.again.{number}"
            result = run_despite_losses(emulator, build, options.keep, test, evidence)
            outcome.repeats[test].append(shorten(result.problem) if result.problem else None)
            outcome.write()
            tell(result, f"{label}, again {number} of {options.repeat_failed}", evidence)
    for test, problems in outcome.repeats.items():
        failed = len(problems) - problems.count(None)
        say(f"{test}: " + (f"failed again, {failed} of {len(problems)} times" if failed else "passed every time, so it is flaky"))
    return not any(problem for problems in outcome.repeats.values() for problem in problems)


def run_upgrade(emulator: Emulator, build: Build, repeat: int, releases: tuple) -> bool:
    """Runs the steps of UPGRADE_TEST, the first of [releases] being the one to upgrade from."""
    previous, current = releases
    given = {"previousVersion": previous.version, "previousUrl": previous.url, "previousSha256": previous.sha256}
    in_build = {test for test in list_tests(emulator) if is_upgrade_step(test)}
    if in_build != {f"{UPGRADE_TEST}#{step}" for step in UPGRADE_STEPS}:
        raise Failure(f"UPGRADE_STEPS in scripts/e2e.py has other steps than {UPGRADE_TEST}: {sorted(in_build)}")
    results = []
    for number in range(1, repeat + 1):
        say(f"uBlock Origin {previous.version} to {current.version}, round {number} of {repeat}")
        if results:
            restart_if_bloated(emulator, build, keep=False)
        broken = None
        for step, keeps_data in UPGRADE_STEPS.items():
            test = f"{UPGRADE_TEST}#{step}"
            folder = REPORTS / (f"UBlockUpgradeTest.{step}" + (f".{number}" if repeat > 1 else ""))
            if not keeps_data:
                broken = None
                if results:
                    replace_if_nearly_full(emulator, build, keep=False)
            if broken:
                result = Result(test, 0, f"Not run: it goes on from {broken}, which failed.")
            else:
                result = run_test(emulator, test, folder, given, keeps_data)
                # Of each step: a later one may fail for what this one did.
                folder.mkdir(parents=True, exist_ok=True)
                (folder / "logcat.txt").write_text(emulator.adb("logcat", "-d", check=False))
                told = emulator.adb("logcat", "-d", "-v", "raw", "-s", "UBlockUpgradeTest", check=False)
                say("\n".join(f"      {line}" for line in told.splitlines() if not line.startswith("-----")))
            if result.problem:
                broken = broken or step
            results.append(result)
            tell(result, step, folder)
            write_report(results)
    return summary(results)


def restart_if_bloated(emulator: Emulator, build: Build, keep: bool):
    if emulator.is_bloated():
        say("The emulator has grown too large. Starting a new one.")
        renew(emulator, build, keep)


def replace_if_nearly_full(emulator: Emulator, build: Build, keep: bool):
    """Between two tests. Each starts with a cleared Fetch anyway, and the new emulator gets the same APKs."""
    left = emulator.limit.left_mb()
    if left is not None and left < ROOM_FOR_A_TEST_MB:
        say(
            f"The emulator has grown to within {max(left, 0) / 1024:.1f} GB of its memory limit, as it does with every "
            "test. Starting a new one for the tests that are left."
        )
        renew(emulator, build, keep)


def tell(result: Result, label: str, evidence: Path):
    say(f"  {'FAILED' if result.problem else 'passed'}  {label} ({result.seconds:.0f} s)")
    if result.problem:
        say("\n".join(f"      {line}" for line in result.problem.splitlines()[:12]))
        say(f"      Evidence: {evidence}")


def summary(results: list[Result]) -> bool:
    failed = sum(1 for result in results if result.problem)
    say(f"{len(results) - failed} of {len(results)} passed." + (f" Reports: {REPORTS}" if failed else ""))
    return failed == 0


def give_up_build_slot():
    """Lets others build, here and elsewhere: dev.sh took these locks for this run's build."""
    for lock in os.environ.get("FETCH_BUILD_LOCKS", "").split():
        os.close(int(lock))


def bring_emulator(emulator: Emulator, keep: bool, slot: "EmulatorSlot | None" = None, memory=None):
    """Takes up the emulator this checkout kept, or starts one."""
    if emulator.find():
        if not emulator.is_bloated():
            say(f"Using the emulator kept by an earlier run ({emulator.serial}).")
            emulator.user = [os.getpid(), started_at(os.getpid())]
            emulator.note()
            return
        say("The emulator kept by an earlier run has grown too large. Starting a new one.")
        emulator.stop()
    if slot and not memory.wait_for_emulator(slot):
        raise Failure("Nothing was tested.")
    # Whoever starts adb's server passes on its open files, locks included; this has none.
    subprocess.run([str(tool("platform-tools", "adb")), "start-server"], check=True, timeout=ADB_TIMEOUT)
    emulator.start(keep=keep)
    say(f"Starting an emulator ({emulator.serial}).")


def run(options: argparse.Namespace) -> int:
    begun = time.monotonic()
    emulator = Emulator()
    emulator.is_online = options.ublock_upgrade
    if emulator.find() and (emulator.is_online or emulator.is_full_size != options.full_size):
        # Before queueing, so that it gives this run no place ahead of the line.
        what = "is offline" if emulator.is_online else "has a display of another size"
        say(f"Stopping the emulator kept by an earlier run, which {what}.")
        emulator.stop()
    queue = Path(os.environ["FETCH_TURN_DIR"]) if os.environ.get("FETCH_TURN_DIR") else None
    # Before anything else: the checkout may have other scripts by the time of its turn.
    memory = memory_check() if queue else None
    releases = previous_release() if options.ublock_upgrade else None
    if not queue:
        emulator.find()
        if others := {pid: avd for pid, avd in running_emulators().items() if pid != emulator.pid}:
            raise Failure(f"Another emulator is running ({describe(others)}); only one may at a time.")
    # Set last, as looking for one that was kept says what that has.
    emulator.is_full_size = options.full_size
    shutil.rmtree(REPORTS, ignore_errors=True)
    REPORTS.mkdir(parents=True)
    # Now, as the checkout may have changed since `check`, and may again once it is built.
    expected = len(matching_in_sources(options.filter)) * options.repeat
    if options.shard and 0 < expected < options.shard[0]:
        say(f"Nothing to do for shard {options.shard[0]} of {options.shard[1]}: there are fewer tests to run than shards.")
        return 0
    build = slot = installation = None
    # Since when the emulator is this run's to use, and to stop.
    turn = None if queue else begun
    finished = False
    try:
        if queue:
            build = Build(is_debuggable=options.full_size)
            while not build.is_done():
                time.sleep(POLL)
            give_up_build_slot()
            say(f"Built after {time.monotonic() - begun:.0f} s, and gave up the build slot. Next, the emulator.")
            wait_for_emulators(queue)
            turn = time.monotonic()
            slot = EmulatorSlot(queue)
            bring_emulator(emulator, options.keep, slot, memory)
        else:
            build = Build(is_debuggable=options.full_size)
            if missing_packages():
                say("Installing the emulator.")
                # All of them, as that also brings one that is there up to date.
                installation = Installation(list(emulator_packages()))
                while not installation.is_done():
                    build.is_done()  # Which ends the run if the build has failed.
                    time.sleep(POLL)
                say(f"Installed the emulator after {time.monotonic() - begun:.0f} s.")
            bring_emulator(emulator, options.keep)
        bring_up(emulator, build, options.keep)
        if slot:
            slot.note(is_starting=False)
        if releases:
            try:
                passed = run_upgrade(emulator, build, options.repeat, releases)
            except Lost as lost:
                # Its steps go on with what the ones before left on that emulator.
                bury(emulator, lost)
                raise Failure("The upgrade's steps cannot go on without the emulator they began on. Run them again.") from lost
        else:
            passed = run_all(emulator, build, options, expected, begun)
        finished = True
        return 0 if passed else 1
    finally:
        ignore_signals()
        if installation:
            installation.stop()
        if build:
            build.stop()
        if turn is None:
            pass  # An emulator that this checkout kept stays as it is.
        elif options.keep and finished and not emulator.is_buried:
            emulator.note(kept_at=time.time())
            say(
                f"{emulator.serial} is kept for the next run, unless other checkouts wait for one too long. "
                "Stop it with ./scripts/dev.sh e2e --stop."
            )
        else:
            emulator.stop()
        delete_leftovers(has_turn=bool(queue) and turn is not None)
        tell_lost(emulator.lost)
        if emulator.lost and not (REPORTS / "outcome.json").exists():
            # It ended before it knew its tests.
            Outcome(options.shard, 0, options.repeat_failed, emulator.lost).write()
        now = time.monotonic()
        used = f", {now - turn:.0f} s of them with the emulator" if queue and turn is not None else ""
        say(f"Finished after {now - begun:.0f} s{used}.")


# --- Taking turns --------------------------------------------------------------------------
#
# Two locks. Whoever uses an emulator that Fetch started has the turn, from before it starts or takes
# one up until the run is over (fetch-emulator.lock, which older versions of these scripts take too).
# Those who want the turn stand in line for it (fetch-emulator-queue.lock), and only the first in line
# reaches for it.
#
# A run that wants the turn has built, and holds nothing that a build or its queue waits for. With the
# turn it may still wait for memory, which builds in progress give back; those that wait themselves
# leave it that memory for a while only (build-memory.py).
#
# A kept emulator is as good as a lock: nobody else can go on while it is up. So that no two runs wait
# for each other,
# - nobody has the turn while waiting for an emulator to go away, so a checkout can use the one it kept
#   ahead of the line, and
# - nobody stands in line with an emulator up: a run that cannot use the one it kept gives it up first.
#
# The kernel drops the locks of a run that is killed, and with the turn it is certain that no run is
# using a kept emulator, whatever happened to the one that did.
TURN = "fetch-emulator.lock"
LINE = "fetch-emulator-queue.lock"
# Under which dev.sh has builds take their last look at the memory.
MEMORY = "fetch-memory.lock"


def open_lock(path: Path) -> int:
    """For reading too: who has a lock is noted in its file. Nothing this script starts inherits it."""
    return os.open(path, os.O_RDWR | os.O_CREAT, 0o666)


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
    """Notes in the file of [lock] who has it."""
    write(lock, f"{os.getpid()} e2e in {ROOT} since {time.strftime('%H:%M')}")


def write(lock: int, note: str):
    # In place: the file is the lock.
    os.ftruncate(lock, 0)
    os.pwrite(lock, note.encode(), 0)


def holder(lock: int) -> str | None:
    """Who signed [lock], if that run is still there. Older versions of this script do not sign."""
    pid, _, note = os.pread(lock, 4096, 0).decode(errors="replace").partition(" ")
    return note if pid.isdigit() and is_there(int(pid)) else None


class EmulatorSlot:
    """What tells builds to leave this run's emulator its memory, while it is this run's turn."""

    def __init__(self, directory: Path):
        self.lock = open_lock(directory / EMULATOR_SLOT)
        self.memory = open_lock(directory / MEMORY)
        # build-memory.py leaves it out when it counts for this run.
        os.environ["FETCH_SLOT_LOCK"] = str(directory / EMULATOR_SLOT)
        self.take()
        self.note(is_starting=False)

    def take(self):
        fcntl.flock(self.lock, fcntl.LOCK_EX)

    def give_up(self):
        fcntl.flock(self.lock, fcntl.LOCK_UN)

    def note(self, is_starting: bool):
        """Only for older scripts beside this one, which set a build's memory aside while it is starting."""
        write(self.lock, f"e2e {'' if is_starting else BUILT + ' '}in {ROOT} since {time.strftime('%H:%M')}\n")

    @contextlib.contextmanager
    def looking(self):
        """Keeps builds from taking their last look at the memory meanwhile."""
        fcntl.flock(self.memory, fcntl.LOCK_EX)
        try:
            yield
        finally:
            fcntl.flock(self.memory, fcntl.LOCK_UN)


def memory_check():
    """scripts/build-memory.py, which is built on this script."""
    sys.modules.setdefault("e2e", sys.modules[__name__])
    return script("build-memory.py")


def emulator_of_fetch(pid: int, avd: str) -> Emulator | None:
    """The emulator in process [pid], if an end-to-end run of any checkout started it."""
    if not (match := re.fullmatch(rf"{AVD_PREFIX}([0-9a-f]{{10}})", avd)):
        return None
    emulator = Emulator(cache_directory() / match[1])
    return emulator if emulator.find() and emulator.pid == pid else None


def describe(emulators: dict[int, str]) -> str:
    found = []
    for pid, avd in emulators.items():
        ours = emulator_of_fetch(pid, avd)
        found.append(f"{avd}, process {pid}" + (f", kept in {ours.root}" if ours and ours.root else ""))
    return "; ".join(found)


class Unused:
    """For how long emulators that end-to-end runs left up have not been used."""

    def __init__(self):
        # Since when one has been seen without a run, where its checkout did not note it.
        self.seen: dict[tuple[int, str | None], float] = {}

    def seconds(self, emulators: dict[int, str]) -> float | None:
        """For all of [emulators], or None if one is in use or was not started by an end-to-end run."""
        kept = [emulator_of_fetch(pid, avd) for pid, avd in emulators.items()]
        if not all(kept) or any(emulator.is_in_use() for emulator in kept):
            return None
        return min(self.of_one(emulator) for emulator in kept)

    def of_one(self, emulator: Emulator) -> float:
        if emulator.kept_at is not None:
            return time.time() - emulator.kept_at
        return time.monotonic() - self.seen.setdefault((emulator.pid, emulator.started), time.monotonic())

    @staticmethod
    def stop(emulators: dict[int, str]) -> str:
        """Ends [emulators], for a run that has the turn. Returns what to say of it."""
        described = describe(emulators)
        for emulator in [emulator_of_fetch(pid, avd) for pid, avd in emulators.items()]:
            if emulator:
                emulator.stop()
        return f"Stopped an emulator that no run was using ({described})."

    def end_forgotten(self, directory: Path) -> str | None:
        """Ends what has been unused for UNUSED, for a build that waits for memory."""

        def is_forgotten(emulators: dict[int, str]) -> bool:
            return bool(emulators) and (self.seconds(emulators) or 0) >= UNUSED

        if not is_forgotten(running_emulators()):
            return None
        turn = open_lock(directory / TURN)
        try:
            # Once more with the turn, which a run may have taken in between.
            if try_lock(turn) and is_forgotten(emulators := running_emulators()):
                return self.stop(emulators)
        finally:
            os.close(turn)
        return None


def wait_for_emulators(directory: Path):
    """Waits for this run's turn with the emulator, and until none is up but one this checkout kept."""
    begun = time.monotonic()
    # Held until this process ends.
    turn = open_lock(directory / TURN)
    mine = Emulator()
    if mine.find():
        if try_lock(turn, PATIENCE):
            if running_emulators().keys() == {mine.pid}:
                sign(turn)
                return
            fcntl.flock(turn, fcntl.LOCK_UN)
        say("Stopping the emulator kept by an earlier run, as another run or emulator is in its way, and queueing.")
        mine.stop()

    line = open_lock(directory / LINE)
    if not try_lock(line):
        has_it = holder(turn) or describe(running_emulators()) or "another Fetch run"
        ahead = holder(line) or "another Fetch run"
        say(f"Queued for an emulator behind {ahead}. Only one may run at a time; now: {has_it}.")
        fcntl.flock(line, fcntl.LOCK_EX)
    sign(line)
    reach_for_turn(turn, begun)
    os.close(line)


def reach_for_turn(turn: int, begun: float):
    """Takes the turn for the first in line, who has waited since [begun]."""
    told = None
    unused = Unused()
    while True:
        if not try_lock(turn):
            say(f"Waiting for {holder(turn) or 'another Fetch run'} to finish with its emulator.")
            # Blocking, so that whoever has it cannot take it again and again.
            fcntl.flock(turn, fcntl.LOCK_EX)
            unused = Unused()
            told = None
        others = running_emulators()
        if not others:
            sign(turn)
            return
        idle = unused.seconds(others)
        if idle is not None and (idle >= UNUSED or time.monotonic() - begun >= WAITED):
            say(unused.stop(others))
            continue
        fcntl.flock(turn, fcntl.LOCK_UN)
        if told != others:
            until = (
                f" It is stopped once unused for {UNUSED / MINUTE:.0f} minutes, or after its run once this one "
                f"has waited {WAITED / MINUTE:.0f}."
                if idle is not None
                else ""
            )
            say(f"Waiting for another emulator to stop ({describe(others)}); only one may run at a time.{until}")
            told = others
        time.sleep(LOOK)


# --- What dev.sh calls ---------------------------------------------------------------------


def emulator_packages() -> dict[str, Path]:
    """What the emulator needs of the SDK, each package with a path that is there once it is installed."""
    return {
        "emulator": tool("emulator", "emulator"),
        "platform-tools": tool("platform-tools", "adb"),
        IMAGE: image_directory(),
    }


def missing_packages() -> list[str]:
    return [package for package, path in emulator_packages().items() if not path.exists()]


def check_host():
    """Fails before any waiting if this machine cannot run the emulator at all."""
    # A runner on GitHub is new each time, and `run` installs them.
    if os.environ.get("GITHUB_ACTIONS") != "true" and (missing := missing_packages()):
        packages = " ".join(f"'{package}'" for package in missing)
        raise Failure(f"The emulator is not all there. Install the rest with: sdkmanager {packages}")
    if sys.platform == "linux" and not os.access(KVM, os.R_OK | os.W_OK):
        raise Failure(f"The emulator needs KVM: {KVM} is missing or not yours to use.")


def stop_kept():
    delete_leftovers()
    emulator = Emulator()
    found = emulator.find()
    emulator.stop()
    say("Stopped the emulator." if found else "No emulator of this checkout is running.")


def positive(text: str) -> int:
    if not text.isdigit() or int(text) == 0:
        raise argparse.ArgumentTypeError(f"{text!r} is not a positive number")
    return int(text)


def shard_of(text: str) -> tuple[int, int]:
    match = re.fullmatch(r"([0-9]+)/([0-9]+)", text)
    if not match or not 1 <= int(match[1]) <= int(match[2]):
        raise argparse.ArgumentTypeError(f"{text!r} is not a shard such as 2/4")
    return int(match[1]), int(match[2])


def names_in(text: str) -> list[str]:
    names = [name.strip() for name in text.split(",") if name.strip()]
    if text and not names:
        # Not everything, which is what no filter at all asks for.
        raise argparse.ArgumentTypeError(f"{text!r} names no test")
    return names


def parse(arguments: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(prog="./scripts/dev.sh e2e", description="Runs the end-to-end tests.")
    parser.add_argument(
        "filter",
        nargs="?",
        type=names_in,
        default="",
        help="only tests whose Class#name contains this, or any of several names separated by commas",
    )
    parser.add_argument("--keep", action="store_true", help="leave the emulator up for the next run")
    parser.add_argument("--stop", action="store_true", help="stop an emulator left up by --keep, and run nothing")
    parser.add_argument("--repeat", type=positive, default=1, metavar="N", help="run the tests N times over")
    parser.add_argument(
        "--repeat-failed",
        type=positive,
        metavar="N",
        help="run each test that failed N times more, and pass if it then passes every time",
    )
    parser.add_argument("--shard", type=shard_of, metavar="I/N", help="run only the Ith of N equal parts of all that")
    parser.add_argument(
        "--full-size",
        action="store_true",
        help="on a display with all of a phone's pixels, and with a Fetch that is debuggable and not compiled, as "
        "GitHub does once a week: twice as slow",
    )
    parser.add_argument(
        "--ublock-upgrade",
        action="store_true",
        help="run only the test of uBlock Origin's upgrade, which needs the network: from the release that "
        "main pinned before to this checkout's",
    )
    options = parser.parse_args(arguments)
    if options.ublock_upgrade and (
        options.filter or options.keep or options.repeat_failed or options.shard not in (None, (1, 1))
    ):
        parser.error("--ublock-upgrade runs one test, on one runner: it takes no filter, --keep, --repeat-failed or --shard")
    return options


def ignore_signals():
    """Another Ctrl+C is not to leave anything behind."""
    for number in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        signal.signal(number, signal.SIG_IGN)


def terminated(number, _frame):
    ignore_signals()
    raise SystemExit(128 + number)


def main() -> int:
    step, options = sys.argv[1], parse(sys.argv[2:])
    signal.signal(signal.SIGTERM, terminated)
    signal.signal(signal.SIGHUP, terminated)
    try:
        if step == "plan":
            plan(options)
        elif step == "check":
            if not options.stop:
                check_host()
                matching_in_sources(options.filter)
                if options.ublock_upgrade:
                    previous_release()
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
