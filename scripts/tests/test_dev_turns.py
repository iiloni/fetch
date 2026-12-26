"""Tests for how `./scripts/dev.sh` takes turns: the shared slot pool and Fetch's own limit.

Each run is a copy of dev.sh in a throwaway repository of its own, whose `gradlew` builds until
it is told to finish. They share a private slot directory and a faked host size, so nothing
touches the real queue.
"""

import fcntl
import os
import shutil
import signal
import subprocess
import tempfile
import time
import unittest
from contextlib import contextmanager
from pathlib import Path

from fake_memory import FETCH_SETTINGS, FakeMachine

SCRIPTS = Path(__file__).resolve().parents[1]
HAS_FLOCK = shutil.which("flock") is not None

# Exits on Ctrl+C with 130, as Gradle does. Without the trap, bash carries on with the loop when a
# SIGINT comes just as a `sleep` ends by itself.
FAKE_GRADLEW = r"""#!/usr/bin/env bash
trap 'exit 130' INT
root=$(cd "$(dirname "$0")" && pwd)
printf '%s\n' "${@:3}" >"$root/arguments"
pwd -P >"$root/started.new"
mv "$root/started.new" "$root/started"
until [[ -e $root/finish ]]; do sleep 0.05; done
"""

# The part of Catch's, Throw's and Bounce's dev.sh that shares the queue.
COMPANION = r"""#!/usr/bin/env bash
root=$(cd "$(dirname "$0")/.." && pwd)
exec 7>>"$DEV_TURN_DIR/queue.lock"
flock 7
while :; do
    for slot in 1 2 3 4; do
        lock="$DEV_TURN_DIR/slot-$slot.lock"
        exec 9>>"$lock"
        if flock -n 9; then
            echo "test in $root since 00:00" >"$lock"
            exec 7>&-
            exec "$root/gradlew"
        fi
        exec 9>&-
    done
    sleep 0.1
done
"""

FAKE_JAVA = """#!/usr/bin/env bash
echo "    java.specification.version = 21" >&2
"""

FAKE_GETCONF = """#!/usr/bin/env bash
echo "$FAKE_CPUS"
"""

FAKE_AWK = r"""#!/usr/bin/env bash
if [[ ${!#} == /proc/meminfo ]]; then
    echo $((32 * 1024 * 1024))
else
    exec "$REAL_AWK" "$@"
fi
"""

# Notes at install which of the locks a build could take are still held.
FAKE_ADB = r"""#!/usr/bin/env bash
case "$1 ${2:-}" in
    "devices -l") printf 'List of devices attached\nphone-1 device\n' ;;
    "shell getprop") echo arm64-v8a ;;
    "install -r")
        for lock in "$DEV_TURN_DIR"/*.lock "$DEV_TURN_DIR"/../*/.git/*.lock; do
            [[ -e $lock ]] || continue
            flock -n "$lock" true || echo "held: ${lock##*/}"
        done
        echo Installed
        ;;
esac
"""

FETCH_WAIT = "Waiting for a free Fetch build slot (at most 2 at once). Active runs:"
SHARED_WAIT = "Waiting for a free dev test slot. Active runs:"
SHARED_QUEUED = "Queued behind earlier runs for a dev test slot."
BUILD_WAIT = "Waiting for the build in progress in "


def executable(path: Path, text: str):
    path.write_text(text)
    path.chmod(0o755)


class Run:
    """One dev.sh (or companion) run in its own checkout."""

    def __init__(self, repo: Path, args: list[str], env: dict[str, str], log: str = "output.log"):
        self.repo = repo
        self.log = repo / log
        with self.log.open("w") as output:
            self.process = subprocess.Popen(
                [str(repo / "scripts/dev.sh"), *args],
                env=env,
                stdin=subprocess.DEVNULL,
                stdout=output,
                stderr=subprocess.STDOUT,
                start_new_session=True,
            )

    @property
    def output(self) -> str:
        return self.log.read_text()

    @property
    def started(self) -> bool:
        return (self.repo / "started").exists()

    def finish(self) -> int:
        (self.repo / "finish").touch()
        return self.process.wait(timeout=20)

    def kill_all(self):
        try:
            os.killpg(self.process.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        self.process.wait()


@unittest.skipUnless(HAS_FLOCK, "without flock there is no slot pool")
class TurnsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, ignore_errors=True)
        self.turn = self.tmp / "turn"
        self.turn.mkdir(mode=0o700)
        bin_dir = self.tmp / "bin"
        bin_dir.mkdir()
        fakes = {"java": FAKE_JAVA, "getconf": FAKE_GETCONF, "awk": FAKE_AWK, "adb": FAKE_ADB}
        for name, text in fakes.items():
            executable(bin_dir / name, text)
        self.env = {
            **os.environ,
            "PATH": f"{bin_dir}{os.pathsep}{os.environ['PATH']}",
            "REAL_AWK": shutil.which("awk"),
            "ANDROID_HOME": str(self.tmp),
            "DEV_TURN_DIR": str(self.turn),
            # Only test_memory_limit.py asks systemd for anything.
            "FETCH_MEMORY_LIMIT_MB": "0",
            "FAKE_CPUS": "16",
        }
        # Memory for four builds, and nothing of the real machine but its locks.
        self.machine = FakeMachine(self.tmp / "machine", available_gb=60)
        self.env |= self.machine.env
        self.runs: list[Run] = []
        for name in ("JAVA_HOME", "ANDROID_SERIAL", "FETCH_TEST_SLOTS", "DEV_TEST_SLOTS", "FETCH_BUILD_MEMORY_MB"):
            self.env.pop(name, None)

    def again(self, run: Run, *args: str) -> Run:
        """Another run in the same checkout, told apart from the first by its own log."""
        other = Run(run.repo, list(args), self.env, log="again.log")
        self.addCleanup(other.kill_all)
        return other

    def start(self, name: str, *args: str, script: str | None = None, **env: str) -> Run:
        repo = self.tmp / name
        (repo / "scripts").mkdir(parents=True, exist_ok=True)
        if script is None:
            for file in ("dev.sh", "build-memory.py", "e2e.py", "memory-limit.py"):
                shutil.copy2(SCRIPTS / file, repo / "scripts" / file)
            (repo / "settings.gradle.kts").write_text(FETCH_SETTINGS)
        else:
            executable(repo / "scripts/dev.sh", script)
        executable(repo / "gradlew", FAKE_GRADLEW)
        subprocess.run(["git", "init", "-q", str(repo)], check=True)
        run = Run(repo, list(args) or ["test"], {**self.env, **env})
        self.addCleanup(run.kill_all)
        self.runs.append(run)
        return run

    def companion(self, name: str) -> Run:
        return self.start(name, script=COMPANION)

    @contextmanager
    def ending_its_runs(self):
        """Ends the runs started inside, however it goes, so that they hold no slot after it."""
        before = len(self.runs)
        try:
            yield
        finally:
            for run in self.runs[before:]:
                run.kill_all()

    def wait_until(self, condition, what: str):
        deadline = time.monotonic() + 20
        while not condition():
            if time.monotonic() > deadline:
                logs = "\n".join(f"{p.parent.name}: {p.read_text()}" for p in self.tmp.glob("*/output.log"))
                self.fail(f"timed out: {what}\n{logs}")
            time.sleep(0.02)

    def building(self, *runs: Run):
        for run in runs:
            self.wait_until(lambda: run.started, f"{run.repo.name} builds")

    def says(self, run: Run, text: str):
        self.wait_until(lambda: text in run.output, f"{run.repo.name} says {text!r}")

    def assert_all_free(self):
        for lock in [*self.turn.glob("*.lock"), *self.tmp.glob("*/.git/fetch-*.lock")]:
            with lock.open("a") as file:
                try:
                    fcntl.flock(file, fcntl.LOCK_EX | fcntl.LOCK_NB)
                except BlockingIOError:
                    self.fail(f"{lock.name} is still held")

    def test_a_third_run_waits_and_takes_over_from_one_that_exits(self):
        first, second = self.start("first"), self.start("second")
        self.building(first, second)
        third = self.start("third")
        self.says(third, FETCH_WAIT)
        self.wait_until(lambda: third.output.count("  Slot ") == 2, "both holders are listed")
        self.assertIn(f"test in {first.repo} since ", third.output)
        self.assertIn(f"test in {second.repo} since ", third.output)
        self.assertFalse(third.started)

        self.assertEqual(first.finish(), 0)
        self.building(third)
        self.assertEqual((second.finish(), third.finish()), (0, 0))
        self.assert_all_free()

    def test_companions_get_free_slots_while_a_run_waits_on_the_limit(self):
        self.building(self.start("first"), self.start("second"))
        third = self.start("third")
        self.says(third, FETCH_WAIT)

        self.building(self.companion("catch"), self.companion("throw"))
        self.assertFalse(third.started)

    def test_runs_use_the_later_slots_when_companions_hold_the_first(self):
        self.building(self.companion("catch"), self.companion("throw"))
        self.building(self.start("first"), self.start("second"))

    def test_a_full_pool_makes_runs_within_the_limit_wait_in_the_shared_queue(self):
        companions = [self.companion(f"companion-{i}") for i in range(4)]
        self.building(*companions)
        run = self.start("first")
        self.says(run, SHARED_WAIT)
        self.assertNotIn(FETCH_WAIT, run.output)

        companions[2].finish()
        self.building(run)

    def test_a_host_with_one_slot_stays_at_one(self):
        first = self.start("first", FAKE_CPUS="8")
        self.building(first)
        second = self.start("second", FAKE_CPUS="8")
        self.says(second, SHARED_WAIT)
        self.assertFalse(second.started)
        self.assertEqual(first.finish(), 0)
        self.building(second)

    def test_the_settings_override_the_limit(self):
        for setting in ("FETCH_TEST_SLOTS", "DEV_TEST_SLOTS"):
            with self.subTest(setting):
                runs = [self.start(f"{setting}-{i}", **{setting: "3"}) for i in range(3)]
                self.building(*runs)
                fourth = self.start(f"{setting}-3", **{setting: "3"})
                self.says(fourth, SHARED_WAIT)
                self.assertFalse(fourth.started)
                for run in (*runs, fourth):
                    self.assertEqual(run.finish(), 0)

    def test_fetch_test_slots_wins_over_dev_test_slots(self):
        slots = {"FETCH_TEST_SLOTS": "1", "DEV_TEST_SLOTS": "3"}
        self.building(self.start("first", **slots))
        second = self.start("second", **slots)
        self.says(second, SHARED_WAIT)
        self.assertFalse(second.started)

    def test_a_killed_build_releases_its_slot(self):
        for sent in (signal.SIGINT, signal.SIGTERM, signal.SIGKILL):
            with self.subTest(sent.name), self.ending_its_runs():
                first, second = self.start(f"{sent.name}-1"), self.start(f"{sent.name}-2")
                self.building(first, second)
                third = self.start(f"{sent.name}-3")
                self.says(third, FETCH_WAIT)

                os.killpg(first.process.pid, sent)
                self.assertNotEqual(first.process.wait(timeout=20), 0)
                self.building(third)
                self.assertEqual((second.finish(), third.finish()), (0, 0))
                self.assert_all_free()

    def test_a_run_killed_in_the_shared_queue_releases_its_turn(self):
        self.building(*(self.companion(f"companion-{i}") for i in range(4)))
        head = self.start("head")
        self.says(head, SHARED_WAIT)
        queued = self.start("queued")
        self.says(queued, SHARED_QUEUED)
        third = self.start("third")
        self.says(third, FETCH_WAIT)

        # Only dev.sh itself: the flock it waits in lives on, still queued.
        queued.process.kill()
        self.says(third, SHARED_QUEUED)

    def test_a_run_waits_for_memory_without_holding_up_the_companions(self):
        self.machine.set_available(7.8)
        run = self.start("first")
        self.says(run, "Waiting for memory, for at most 60 minutes. This test would have 7.8 of 10.0 GB:")
        self.building(*(self.companion(f"companion-{i}") for i in range(4)))
        self.assertFalse(run.started)

        self.machine.set_available(10.1)
        self.says(run, SHARED_WAIT)
        self.assertIn("There is enough memory now (10.1 of 10.0 GB).", run.output)

    def test_two_runs_do_not_count_on_the_same_memory(self):
        self.machine.set_available(16)
        runs = [self.start("first"), self.start("second")]
        self.wait_until(lambda: any(run.started for run in runs), "one builds")
        first, second = sorted(runs, key=lambda run: not run.started)
        # Whether it saw the other in time, or gave its slot back.
        self.says(second, "Waiting for memory")
        self.says(second, f"9.0 GB will go to test in {first.repo} since ")
        self.assertFalse(second.started)

        self.assertEqual(first.finish(), 0)
        self.building(second)
        self.assertEqual(second.finish(), 0)
        self.assert_all_free()

    def test_a_run_from_before_the_memory_check_is_counted_too(self):
        self.machine.set_available(16)
        old = self.companion("old")
        self.building(old)
        (old.repo / "settings.gradle.kts").write_text(FETCH_SETTINGS)
        run = self.start("first")
        self.says(run, f"9.0 GB will go to test in {old.repo} since 00:00")
        self.assertEqual(old.finish(), 0)
        self.building(run)

    def test_memory_gone_by_the_time_of_the_slot_gives_the_slot_back(self):
        companions = [self.companion(f"companion-{i}") for i in range(4)]
        self.building(*companions)
        run = self.start("first")
        self.says(run, SHARED_WAIT)

        self.machine.set_available(9)
        companions[0].finish()
        self.says(run, "The memory went to something else meanwhile; giving the slot back.")
        self.says(run, "Waiting for memory")
        self.building(self.companion("another"))
        self.assertFalse(run.started)

        companions[1].finish()
        self.machine.set_available(20)
        self.building(run)

    def test_gradle_is_told_the_checkout_wherever_a_run_was_started(self):
        run = self.start("first")
        self.building(run)
        self.assertEqual((run.repo / "started").read_text().strip(), str(run.repo.resolve()))

    def with_tests(self, name: str) -> str:
        """Gives the checkout [name] sources of tests, before a run starts in it."""
        for module, file, body in (
            ("app", "TabGroupsTest", "@Test fun works() {}"),
            ("app", "TabGroupsFixture", ""),
            ("core/data", "TabGroupsDaoTest", "@Test fun works() {}"),
            ("core/design", "FetchColorsTest", "@Test fun works() {}"),
            ("core/engine", "TabGroupsFake", ""),
        ):
            path = self.tmp / name / module / "src/test/kotlin" / f"{file}.kt"
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f"class {file} {{ {body} }}\n")
        return name

    def test_only_the_tests_of_the_classes_or_modules_named_are_run(self):
        app, data, design = ":app:testDevDebugUnitTest", ":core:data:testDebugUnitTest", ":core:design:testDebugUnitTest"
        everything = {"testDevDebugUnitTest": [], "testDebugUnitTest": []}
        for number, (arguments, expected) in enumerate((
            ([], everything),
            (["--rerun"], {**everything, "--rerun": []}),
            (["TabGroups", "--rerun"], {app: ["*TabGroups*"], data: ["*TabGroups*"], "--rerun": []}),
            (["*TabGroupsTest.a tab moves*", "FetchColors"], {app: ["*TabGroupsTest.a tab moves*"], design: ["*FetchColors*"]}),
            (["core/data", "TabGroups"], {app: ["*TabGroups*"], data: []}),
        )):
            with self.subTest(arguments):
                run = self.start(self.with_tests(f"run-{number}"), "test", *arguments)
                self.building(run)
                tasks, given = {}, iter((run.repo / "arguments").read_text().splitlines())
                for argument in given:
                    if argument == "--tests":
                        tasks[task].append(next(given))
                    else:
                        task = argument
                        tasks[task] = []
                self.assertEqual(tasks, expected)
                self.assertEqual(run.finish(), 0)

    def test_debug_apks_and_the_tests_of_a_few_classes_wait_for_less(self):
        self.machine.set_available(9.5)
        for number in range(6):
            path = self.tmp / f"many/app/src/test/kotlin/Many{number}Test.kt"
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f"class Many{number}Test {{ @Test fun works() {{}} }}\n")
        for number, (is_light, arguments) in enumerate((
            (True, ["test", "TabGroups", "FetchColors", "--rerun"]),
            (True, ["build"]),
            (True, ["build", "preview", "debug", "--no-build-cache"]),
            (False, ["test"]),
            (False, ["test", "core/data"]),
            (False, ["test", "core/data", "FetchColors"]),
            (False, ["test", "TabGroups", "--rerun", "lintDevDebug"]),
            (False, ["test", "TabGroups", "--tests=*"]),
            # The name of a class, and in the names of many tests.
            (False, ["test", "FetchColors"]),
            (False, ["build", "dev", "debug", "-Dorg.gradle.jvmargs=-Xmx8g"]),
            (False, ["build", "dev", "release"]),
            (False, ["build", "dev", "debug", "lintDevDebug"]),
            (False, ["lint"]),
        )):
            with self.subTest(arguments), self.ending_its_runs():
                name = self.with_tests(f"run-{number}")
                if arguments == ["test", "FetchColors"]:
                    for other in range(5):
                        path = self.tmp / name / f"core/design/src/test/kotlin/Other{other}Test.kt"
                        path.write_text(f"class Other{other}Test {{ @Test fun `shows FetchColors`() {{}} }}\n")
                run = self.start(name, *arguments)
                if is_light:
                    self.building(run)
                    note = f"{arguments[0]} (light) in {run.repo} since "
                    self.assertTrue(any(note in lock.read_text() for lock in self.turn.glob("slot-*.lock")))
                else:
                    self.says(run, f"This {arguments[0]} would have 9.5 of 10.0 GB:")
        with self.ending_its_runs():
            self.says(self.start("many", "test", "Many"), "This test would have 9.5 of 10.0 GB:")

    def test_a_light_run_is_not_marked_while_another_build_in_its_checkout_goes_on(self):
        self.machine.set_available(60)
        android = self.start(self.with_tests("first"), "android")
        self.building(android)
        light = self.again(android, "test", "TabGroups")
        self.wait_until(lambda: BUILD_WAIT in light.output, "it waits for the other build")
        slot = self.turn / "slot-1.lock"
        self.assertIn(f"test in {android.repo} since ", slot.read_text())
        self.assertEqual(android.finish(), 0)
        self.wait_until(lambda: "test (light) in " in slot.read_text(), "it says so once it builds")

    def test_a_name_that_no_test_has_fails_before_any_waiting(self):
        self.machine.set_available(1)
        for number, name in enumerate(("Nothing", "TabGroupsFixture", "org.iloni.fetch.TabGroupsTest")):
            with self.subTest(name):
                run = self.start(self.with_tests(f"run-{number}"), "test", name)
                self.assertEqual(run.process.wait(timeout=20), 2)
                self.assertIn("No test class has '", run.output)
                self.assertNotIn("Waiting", run.output)

    def test_the_tests_of_one_class_queue_like_all_of_them(self):
        self.building(*(self.companion(f"companion-{i}") for i in range(4)))
        run = self.start(self.with_tests("first"), "test", "TabGroups")
        self.says(run, SHARED_WAIT)
        self.assertFalse(run.started)

    def test_a_run_killed_while_it_waits_for_memory_leaves_nothing_behind(self):
        self.machine.set_available(5)
        run = self.start("first")
        self.says(run, "Waiting for memory")
        # Only dev.sh itself. What it waits in notices, and holds no lock until then.
        run.process.kill()
        run.process.wait()
        self.assert_all_free()
        waiting = lambda: subprocess.run(["pgrep", "-f", f"{run.repo}/scripts/build-memory.py"], capture_output=True).stdout
        self.wait_until(lambda: not waiting(), "the wait ends too")

    def test_a_machine_that_does_not_tell_its_memory_builds_at_once(self):
        (self.machine.proc / "meminfo").unlink()
        run = self.start("first")
        self.building(run)
        self.assertNotIn("memory", run.output)

    def test_android_never_waits_for_memory(self):
        self.machine.set_available(1)
        run = self.start("first", "android")
        self.building(run)
        self.assertEqual(run.finish(), 0, run.output)
        self.assertNotIn("memory", run.output)

    def test_android_builds_while_every_slot_is_taken(self):
        self.building(*(self.companion(f"companion-{i}") for i in range(4)))
        self.says(self.start("queued"), SHARED_WAIT)

        run = self.start("first", "android", "--static")
        self.building(run)
        self.assertEqual(run.finish(), 0, run.output)
        self.assertIn("Installed", run.output)
        self.assertNotIn("Waiting", run.output)
        self.assertNotIn("Queued", run.output)

    def test_android_passes_a_run_in_its_checkout_that_is_still_queued(self):
        companions = [self.companion(f"companion-{i}") for i in range(4)]
        self.building(*companions)
        queued = self.start("first")
        self.says(queued, SHARED_WAIT)

        android = self.again(queued, "android")
        self.building(android)
        self.assertNotIn(BUILD_WAIT, android.output)

        # The queued run gets its slot meanwhile, but does not build over android's outputs.
        companions[0].finish()
        self.says(queued, BUILD_WAIT)
        self.assertEqual((android.finish(), queued.finish()), (0, 0))

    def test_android_waits_for_a_build_in_its_checkout(self):
        first = self.start("first")
        self.building(first)
        android = self.again(first, "android")
        self.says(android, BUILD_WAIT)
        self.assertNotIn("Installing", android.output)

        self.assertEqual((first.finish(), android.finish()), (0, 0))
        self.assertIn("Installed", android.output)

    def test_android_holds_the_build_lock_only_while_gradle_builds(self):
        run = self.start("first", "android", "--static")
        self.building(run)
        with (run.repo / ".git/fetch-build.lock").open("a") as lock:
            with self.assertRaises(BlockingIOError):
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)

        self.assertEqual(run.finish(), 0, run.output)
        self.assertIn("Installed", run.output)
        self.assertNotIn("held: ", run.output)


if __name__ == "__main__":
    unittest.main()
