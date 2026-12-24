"""Tests for how end-to-end runs of several checkouts share the one emulator a machine may have.

Each checkout is a copy of the scripts in a throwaway repository, over the fake SDK of test_dev_e2e
and a private queue, so nothing starts a real emulator or touches the real locks. A gated run tests
until it is let through, with its emulator up, and one gated at its build builds until then.
"""

import hashlib
import json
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

# How scripts from before the line wait: with the turn, until no emulator is up.
OLD_WAIT = r"""
echo has the turn
while compgen -G "$FETCH_PROC/*/cmdline" >/dev/null; do sleep 0.02; done
"""

KEPT_WAIT = "Waiting for another emulator to stop (fetch-e2e-"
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
    def __init__(self, test: "EmulatorTurnsTest", name: str):
        self.test = test
        self.root = test.tmp / name
        self.runs = 0
        for file in ("dev.sh", "e2e.py", "build-memory.py"):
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
class EmulatorTurnsTest(unittest.TestCase):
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
            "FETCH_TEST_SLOTS": "1",
            "FETCH_PROC": str(self.proc),
            "FETCH_E2E_KVM": str(self.tmp / "kvm"),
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

    # FET-114: the second run of A waited for B, and B for the emulator that A had kept.
    def test_a_checkout_uses_its_kept_emulator_while_another_run_waits_for_it(self):
        self.passes(self.a.e2e("--keep"))
        kept = self.emulators()
        waiting = self.b.e2e()
        self.says(waiting, KEPT_WAIT)

        again = self.a.e2e("--keep")
        self.passes(again)
        self.assertIn("Using the emulator kept by an earlier run", again.output)
        self.assertEqual(self.emulators(), kept)
        self.assertIsNone(waiting.process.poll())

        # Which leaves alone the APKs of the one that waits.
        self.assertEqual(len(self.apks()), 2)
        self.passes(self.a.e2e("--stop"))
        self.passes(waiting)
        self.assertEqual(self.started(), ["a", "b"])
        self.assert_nothing_is_left()

    def test_a_forgotten_emulator_is_ended_for_a_run_that_waits(self):
        self.passes(self.a.e2e("--keep"))
        run = self.b.e2e(**SHORT)
        self.passes(run)
        self.assertIn("Stopped an emulator that no run was using", run.output)
        self.assertIn(f"kept in {self.a.root}", run.output)

        # Its checkout just starts another.
        self.passes(self.a.e2e())
        self.assertEqual(self.started(), ["a", "b", "a"])
        self.assert_nothing_is_left()

    def test_an_emulator_in_use_is_left_alone_and_ended_at_the_next_pause_of_a_long_wait(self):
        self.passes(self.a.e2e("--keep"))
        kept = self.emulators()
        using = self.a.e2e("--keep", gated=True)
        self.reaches_tests(using)
        # Its five minutes are long, its fifteen are not.
        waiting = self.b.e2e(**SHORT)
        self.says(waiting, f"Waiting for e2e in {self.a.root} since ")
        since = time.monotonic()
        self.wait_until(lambda: time.monotonic() - since > 1.6, "both limits pass")
        self.assertEqual(self.emulators(), kept)

        self.passes(using)
        self.passes(waiting)
        self.assertNotIn(KEPT_WAIT, waiting.output)
        self.assert_nothing_is_left()

    def test_runs_get_the_emulator_in_the_order_they_came(self):
        first = self.a.e2e(gated=True)
        self.reaches_tests(first)
        second = self.b.e2e("--keep", gated=True)
        self.says(second, f"Waiting for e2e in {self.a.root} since ")
        third = self.c.e2e(**SHORT)
        self.says(third, f"Queued for an emulator behind e2e in {self.b.root} since ")
        self.assertIn(f"now: e2e in {self.a.root} since ", third.output)

        self.passes(first)
        self.reaches_tests(second)
        # Behind the one that waits already, though it was here first.
        fourth = self.a.e2e()
        self.says(fourth, f"Queued for an emulator behind e2e in {self.c.root} since ")
        for run in (second, third, fourth):
            self.passes(run)
        self.assertEqual(self.started(), ["a", "b", "c", "a"])
        self.assert_nothing_is_left()

    def test_a_run_killed_in_line_lets_the_next_one_move_up(self):
        using = self.a.e2e(gated=True)
        self.reaches_tests(using)
        first = self.b.e2e()
        self.says(first, "Waiting for e2e in ")
        second = self.c.e2e()
        self.says(second, "Queued for an emulator behind ")
        first.kill()
        self.says(second, f"Waiting for e2e in {self.a.root} since ")

        self.passes(using)
        self.passes(second)
        self.assertEqual(self.started(), ["a", "c"])
        self.assert_nothing_is_left()

    def test_the_emulator_of_a_killed_run_does_not_hold_up_the_others(self):
        for args in ((), ("--keep",)):
            with self.subTest(args):
                killed = self.a.e2e(*args, gated=True)
                self.reaches_tests(killed)
                waiting = self.b.e2e(**SHORT)
                self.says(waiting, "Waiting for e2e in ")
                killed.kill()
                # Only one that is to stay up outlives its run, and then it counts as kept.
                self.wait_until(lambda: self.bury() or len(self.emulators()) == len(args), "it ends with its run")
                self.passes(waiting)
                self.assertEqual("Stopped an emulator that no run was using" in waiting.output, bool(args))
                self.assert_nothing_is_left()

    def test_emulators_that_are_not_a_kept_one_are_never_ended(self):
        # One by hand, one that only has the name, and one whose run takes turns somewhere else.
        elsewhere = "fetch-e2e-0123456789"
        for avd, recorded in (("by-hand", False), (elsewhere, False), (elsewhere, True)):
            with self.subTest(avd=avd, recorded=recorded):
                other = self.by_hand(avd)
                if recorded:
                    started = (self.proc / str(other.pid) / "stat").read_text().rpartition(")")[2].split()[19]
                    # Any process that is there will do for its run.
                    record = {"pid": other.pid, "serial": "emulator-5554", "started": started, "user": [other.pid, started]}
                    home = self.cache / "fetch-e2e" / elsewhere.removeprefix("fetch-e2e-")
                    home.mkdir(parents=True)
                    (home / "emulator.json").write_text(json.dumps(record))
                # Both limits are over by its second look, a second after the first.
                run = self.b.e2e(FETCH_E2E_MINUTE="0.02")
                self.says(run, f"Waiting for another emulator to stop ({avd}, process {other.pid}")
                self.assertNotIn("It is stopped once", run.output)
                since = time.monotonic()
                self.wait_until(lambda: time.monotonic() - since > 1.3, "it looks again")
                self.assertIsNone(other.poll())

                shutil.rmtree(self.proc / str(other.pid))
                self.passes(run)
                self.assert_nothing_is_left()

    def test_a_kept_emulator_is_given_up_for_a_run_of_older_scripts(self):
        self.passes(self.a.e2e("--keep"))
        old = subprocess.Popen(
            ["flock", str(self.turn / "fetch-emulator.lock"), "bash", "-c", OLD_WAIT],
            env=self.env,
            stdout=subprocess.PIPE,
            text=True,
            start_new_session=True,
        )
        self.addCleanup(old.stdout.close)
        self.addCleanup(old.wait)
        self.addCleanup(lambda: old.poll() is None and os.killpg(old.pid, signal.SIGKILL))
        self.assertEqual(old.stdout.readline(), "has the turn\n")

        again = self.a.e2e()
        self.passes(again)
        self.assertIn("Stopping the emulator kept by an earlier run", again.output)
        self.assertEqual(old.wait(timeout=20), 0)
        self.assertEqual(self.started(), ["a", "a"])
        self.assert_nothing_is_left()

    # --- Building first (FET-115) ---

    def test_a_run_that_waits_to_build_leaves_the_emulator_to_others(self):
        for name, env, told in (
            ("for memory", {"FETCH_BUILD_MEMORY_MB": "90000"}, "This e2e would have "),
            ("in its build", {}, None),
        ):
            with self.subTest(name):
                waiting = self.a.run("e2e", gated="BUILD", FETCH_TEST_SLOTS="2", **env)
                self.says(waiting, told) if told else self.builds(waiting)
                self.passes(self.b.e2e(FETCH_TEST_SLOTS="2"))
                self.assertIsNone(waiting.process.poll())
                self.assertEqual(self.held() & {"fetch-emulator.lock", "fetch-emulator-queue.lock"}, set())
                waiting.kill_all()

    def test_others_build_while_a_run_tests_or_queues(self):
        testing = self.a.e2e(gated=True)
        self.reaches_tests(testing)
        # With one slot for all of them.
        queued = self.b.e2e()
        self.says(queued, f"Waiting for e2e in {self.a.root} since ")
        for checkout in (self.a, self.b, self.c):
            self.passes(checkout.run("test"))
        self.passes(testing)
        self.passes(queued)
        self.assert_nothing_is_left()

    def test_a_run_tests_what_it_built(self):
        testing = self.a.e2e(gated=True)
        self.reaches_tests(testing)
        queued = self.b.e2e(FAKE_BUILD="first")
        self.says(queued, f"Waiting for e2e in {self.a.root} since ")

        # Another build in that checkout, whose sources and scripts are then another branch's.
        self.passes(self.b.run("build", FAKE_BUILD="newer"))
        shutil.rmtree(self.b.root / "app/build/outputs")
        for script in (self.b.root / "scripts").iterdir():
            script.write_text("exit 1\n")
        (self.tmp / "installed.log").unlink()
        self.passes(testing)
        self.passes(queued)
        self.assertEqual((self.tmp / "installed.log").read_text(), "dev/debug first\nandroidTest/dev/debug first\n")
        self.assert_nothing_is_left()

    def test_a_second_run_of_a_checkout_waits_for_the_first(self):
        first = self.a.e2e(gated=True)
        self.reaches_tests(first)
        second, stop = self.a.e2e(), self.a.e2e("--stop")
        for run in (second, stop):
            self.says(run, f"Waiting for another end-to-end run in {self.a.root}.")
        for run in (first, second, stop):
            self.passes(run)
        self.assert_nothing_is_left()

    def test_a_run_killed_in_any_phase_leaves_nothing_behind(self):
        in_the_way = self.by_hand("by-hand")
        entry = self.proc / str(in_the_way.pid)

        def for_memory(run: Run):
            """Has the turn and waits for its emulator's memory."""
            self.says(run, "Waiting for another emulator to stop")
            self.set_available(3)
            entry.rename(self.tmp / "aside")
            self.says(run, "This emulator would have 3.0 of 7.0 GB:")

        for phase, gated, reach in (
            ("building", "BUILD", self.builds),
            ("in line", None, lambda run: self.says(run, "Waiting for another emulator to stop")),
            ("for memory", None, for_memory),
            ("testing", "TEST", self.reaches_tests),
        ):
            for sent in (signal.SIGTERM, signal.SIGKILL):
                with self.subTest(phase, sent=sent.name):
                    if phase == "testing" and entry.exists():
                        entry.rename(self.tmp / "aside")
                    run = self.a.run("e2e", gated=gated)
                    reach(run)
                    self.assertEqual(len(self.apks()), 0 if phase == "building" else 2)
                    run.process.send_signal(sent)
                    run.process.wait(timeout=20)
                    self.set_available(60)
                    # The kernel ends what it started, a moment later.
                    self.wait_until(lambda: not self.held(), "its locks are free")
                    if (self.tmp / "aside").exists() and phase != "testing":
                        (self.tmp / "aside").rename(entry)
                    if sent == signal.SIGKILL:
                        # Nobody was left to delete the APKs. The next run does, of any checkout.
                        self.wait_until(lambda: self.bury() or len(self.emulators()) <= 1, "its emulator ends")
                        self.passes(self.b.e2e("--stop"))
                    self.assertEqual(self.apks(), [])

    # --- Memory ---

    def test_an_emulator_does_not_start_on_the_memory_of_a_build(self):
        slots = {"FETCH_TEST_SLOTS": "3"}
        testing = self.a.e2e(gated=True, **slots)
        self.reaches_tests(testing)
        queued = self.b.e2e(**slots)
        self.says(queued, f"Waiting for e2e in {self.a.root} since ")
        building = self.c.build(**slots)
        self.builds(building)

        # Enough for an emulator, but not beside the 10 GB that the build may come to.
        self.set_available(16)
        self.passes(testing)
        self.says(queued, "This emulator would have 6.0 of 7.0 GB:")
        self.assertIn(f"10.0 GB will go to test in {self.c.root} since ", queued.output)
        self.assertEqual(self.started(), ["a"])
        self.passes(building)
        self.passes(queued)
        self.assert_nothing_is_left()

    def test_a_build_does_not_start_on_the_memory_of_an_emulator(self):
        testing = self.a.e2e(gated=True)
        self.reaches_tests(testing)
        self.set_available(18)
        building = self.b.run("test")
        self.says(building, "This test would have 13.0 of 14.0 GB:")
        self.assertIn("5.0 GB may yet go to the emulator fetch-e2e-", building.output)
        self.passes(testing)
        self.passes(building)

    def test_a_build_that_waits_ends_a_forgotten_emulator(self):
        self.passes(self.a.e2e("--keep"))
        self.set_available(18)
        building = self.b.run("test", **SHORT)
        self.passes(building)
        self.assertIn("Stopped an emulator that no run was using", building.output)
        self.assert_nothing_is_left()

    def test_a_kept_emulator_makes_room_for_its_own_checkouts_build(self):
        self.passes(self.a.e2e("--keep"))
        self.set_available(18)
        run = self.a.e2e()
        self.passes(run)
        self.assertIn("Stopped the emulator kept by an earlier run: this build needs its memory.", run.output)
        self.assertEqual(self.started(), ["a", "a"])
        self.assert_nothing_is_left()


if __name__ == "__main__":
    unittest.main()
