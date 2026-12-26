"""Several checkouts whose end-to-end runs share one made-up machine, for the tests of their turns.

Each checkout is a copy of the scripts in a throwaway repository, over the fake SDK of test_dev_e2e
and a private queue, so nothing starts a real emulator or touches the real locks. A gated run tests
until it is let through, with its emulator up, and one gated at its build builds until then.
"""

import hashlib
import os
import re
import shutil
import signal
import subprocess
import tempfile
import time
import unittest
from pathlib import Path

import test_dev_e2e as fakes
from fake_memory import FETCH_SETTINGS

FAKE_JAVA = """#!/usr/bin/env bash
echo "    java.specification.version = 21" >&2
"""

# Says so if it is not alone.
FAKE_EMULATOR = fakes.FAKE_EMULATOR.replace(
    "if os.environ.get",
    """if list(Path(os.environ["FETCH_PROC"]).glob("*/cmdline")):
    Path(os.environ["FAKE_LOG"], "two-emulators").touch()
if os.environ.get""",
    1,
)

# Limits of half a second unused and a second and a half waited.
SHORT = {"FETCH_E2E_MINUTE": "0.1"}


class Run:
    def __init__(self, checkout: "Checkout", number: int, args: tuple[str, ...], gated: str | None, env: dict[str, str]):
        self.log = checkout.root / f"run-{number}.log"
        self.gate = checkout.root / f"gate-{number}"
        if gated:
            env = {**env, f"FAKE_{gated}_GATE": str(self.gate)}
        with self.log.open("w") as output:
            self.process = subprocess.Popen(
                [str(checkout.root / "scripts/dev.sh"), *args],
                env=env,
                stdin=subprocess.DEVNULL,
                stdout=output,
                stderr=subprocess.STDOUT,
                start_new_session=True,
            )

    @property
    def output(self) -> str:
        return self.log.read_text()

    def is_at_gate(self) -> bool:
        return Path(f"{self.gate}.reached").exists()

    def kill(self):
        """Ends dev.sh, or the run in its place, and nothing it started."""
        self.process.kill()
        self.process.wait()

    def kill_all(self):
        try:
            os.killpg(self.process.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        self.process.wait()


class Checkout:
    def __init__(self, test: "CheckoutsTest", name: str):
        self.test = test
        self.root = test.tmp / name
        self.runs = 0
        for file in ("dev.sh", "e2e.py", "build-memory.py", "memory-limit.py"):
            fakes.EndToEndTest.executable(self.root / "scripts" / file, (fakes.SCRIPTS / file).read_text())
        fakes.EndToEndTest.executable(self.root / "gradlew", fakes.FAKE_GRADLEW)
        (self.root / "settings.gradle.kts").write_text(FETCH_SETTINGS)
        subprocess.run(["git", "init", "-q", str(self.root)], check=True)

    def e2e(self, *args: str, gated: bool = False, **env: str) -> Run:
        return self.run("e2e", *args, gated="TEST" if gated else None, **env)

    def build(self, *args: str, **env: str) -> Run:
        """Builds until it is let through, `dev.sh test` unless told otherwise."""
        return self.run(*(args or ("test",)), gated="BUILD", **env)

    def run(self, *args: str, gated: str | None = None, **env: str) -> Run:
        self.runs += 1
        run = Run(self, self.runs, args, gated, {**self.test.env, **env})
        self.test.addCleanup(run.kill_all)
        return run


@unittest.skipUnless(fakes.HAS_FLOCK, "without flock there are no turns")
class CheckoutsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, ignore_errors=True)
        sdk = self.tmp / "sdk"
        executable = fakes.EndToEndTest.executable
        executable(sdk / "emulator/emulator", FAKE_EMULATOR)
        executable(sdk / "platform-tools/adb", fakes.FAKE_ADB)
        (sdk / "system-images/android-36/google_apis/x86_64").mkdir(parents=True)
        executable(self.tmp / "bin/java", FAKE_JAVA)
        self.proc = self.tmp / "proc"
        self.proc.mkdir()
        # Which locks are held is real, as those of the private queue are.
        if Path("/proc/locks").exists():
            (self.proc / "locks").symlink_to("/proc/locks")
            (self.proc / "self").mkdir()
            (self.proc / "self/mountinfo").symlink_to("/proc/self/mountinfo")
        self.set_available(60)
        (self.tmp / "kvm").touch()
        self.cache = self.tmp / "cache"
        self.turn = self.tmp / "turn"
        self.env = {
            **os.environ,
            "PATH": f"{self.tmp / 'bin'}{os.pathsep}{os.environ['PATH']}",
            "ANDROID_HOME": str(sdk),
            "XDG_CACHE_HOME": str(self.cache),
            "DEV_TURN_DIR": str(self.turn),
            # Only test_memory_limit.py asks systemd for anything.
            "FETCH_MEMORY_LIMIT_MB": "0",
            "FETCH_TEST_SLOTS": "1",
            "FETCH_PROC": str(self.proc),
            "FETCH_E2E_KVM": str(self.tmp / "kvm"),
            "FETCH_LOOK": "0.1",
            "FAKE_LOG": str(self.tmp),
            "FAKE_PHONE": fakes.PHONE,
        }
        for name in ("JAVA_HOME", "FETCH_E2E_IMAGE", "FETCH_E2E_GPU", "FETCH_E2E_MINUTE", "FETCH_BUILD_MEMORY_MB", "GITHUB_ACTIONS"):
            self.env.pop(name, None)
        self.addCleanup(self.end_emulators)
        self.a, self.b, self.c = (Checkout(self, name) for name in "abc")

    def set_available(self, gb: float):
        new = self.proc / "meminfo.new"
        new.write_text(f"MemTotal: {32 * 2**20} kB\nMemAvailable: {int(gb * 2**20)} kB\n")
        new.replace(self.proc / "meminfo")

    def end_emulators(self):
        for entry in self.proc.glob("[0-9]*"):
            try:
                os.kill(int(entry.name), signal.SIGKILL)
            except ProcessLookupError:
                pass

    def bury(self):
        """Takes killed processes out of the fake /proc, as the kernel does with the real one."""
        for entry in self.proc.glob("[0-9]*"):
            try:
                state = Path("/proc", entry.name, "stat").read_text().rpartition(")")[2].split()[0]
            except OSError:
                state = "Z"
            if state == "Z":
                shutil.rmtree(entry, ignore_errors=True)

    def emulators(self) -> list[int]:
        return [int(path.parent.name) for path in self.proc.glob("*/cmdline")]

    def started(self) -> list[str]:
        """The checkouts that started an emulator, one after the other."""
        log = self.tmp / "emulator.log"
        names = re.findall(r"-avd (\S+)", log.read_text()) if log.exists() else []
        return [self.owner(name) for name in names]

    def owner(self, avd: str) -> str:
        roots = {hashlib.sha256(str(root).encode()).hexdigest()[:10]: root.name for root in map(self.tmp.joinpath, "abc")}
        return roots[avd.removeprefix("fetch-e2e-")]

    def wait_until(self, condition, what: str, seconds: float = 20):
        deadline = time.monotonic() + seconds
        while not condition():
            if time.monotonic() > deadline:
                logs = "\n".join(f"{log.parent.name}/{log.name}:\n{log.read_text()}" for log in self.tmp.glob("?/run-*.log"))
                self.fail(f"timed out: {what}\n{logs}")
            time.sleep(0.02)

    def says(self, run: Run, text: str):
        self.wait_until(lambda: text in run.output, f"{run.log.parent.name} says {text!r}")

    def reaches_tests(self, run: Run):
        self.wait_until(run.is_at_gate, f"{run.log.parent.name} tests")

    def builds(self, run: Run):
        self.wait_until(run.is_at_gate, f"{run.log.parent.name} builds")

    def passes(self, run: Run):
        run.gate.touch()
        self.wait_until(lambda: run.process.poll() is not None, f"{run.log.parent.name} finishes")
        self.assertEqual(run.process.returncode, 0, run.output)

    def assert_nothing_is_left(self):
        self.assertFalse((self.tmp / "two-emulators").exists(), "two emulators were up at once")
        self.assertEqual(self.emulators(), [])
        self.assertEqual(self.held(), set())
        self.assertFalse((self.cache / "fetch-e2e").exists())

    def held(self) -> set[str]:
        locks = [*self.turn.glob("*.lock"), *self.tmp.glob("?/.git/fetch-*.lock")]
        return {lock.name for lock in locks if subprocess.run(["flock", "-n", str(lock), "true"]).returncode}

    def apks(self) -> list[Path]:
        return [*self.cache.glob("fetch-e2e/apks-*/*.apk")]

    def by_hand(self, avd: str) -> subprocess.Popen:
        """An emulator that no end-to-end run started."""
        process = subprocess.Popen(["sleep", "60"], start_new_session=True)
        self.addCleanup(process.wait)
        self.addCleanup(process.kill)
        entry = self.proc / str(process.pid)
        entry.mkdir()
        (entry / "stat").write_text(f"{process.pid} (qemu) S " + " ".join(str(n) for n in range(4, 30)))
        (entry / "cmdline").write_text(f"/sdk/emulator/qemu/qemu-system-x86_64-headless\0-avd\0{avd}\0")
        return process
