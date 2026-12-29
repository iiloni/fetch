"""Tests for scripts/build-memory.py: what a run may count on, and which daemons it stops.

The machine is made up (fake_memory.py), but for the processes that are stopped, which are `sleep`s
of these tests. test_dev_turns.py has the same check inside dev.sh's queue.
"""

import contextlib
import fcntl
import importlib.util
import io
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
from fake_memory import FETCH_SETTINGS, JAVA, OPTIONS, SWELL_SETTINGS, FakeMachine  # noqa: E402

SCRIPTS = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("build_memory", SCRIPTS / "build-memory.py")
memory = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = memory
spec.loader.exec_module(memory)

# Made up, so that measuring again changes only the test of the real ones.
REAL_LIGHT, REAL_HEAVY = memory.LIGHT, memory.HEAVY
LIGHT = memory.Size(9 * 1024, 4 * 1024)
HEAVY = memory.Size(11 * 1024, 7 * 1024)


@unittest.skipUnless(sys.platform == "linux", "only Linux has /proc")
class BuildMemoryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, ignore_errors=True)
        self.here = self.checkout("here")
        self.set_up_gradle(self.here)
        self.other = self.checkout("other")
        self.foreign = self.tmp / "foreign"
        self.foreign.mkdir()
        self.turn = self.tmp / "turn"
        self.turn.mkdir()
        self.machine = FakeMachine(self.tmp / "machine", available_gb=8)
        environment = {"JAVA_HOME": "/jdk", "FETCH_TURN_DIR": str(self.turn), "FETCH_SLOT_LOCK": ""}
        for name in ("GRADLE_OPTS", "FETCH_BUILD_MEMORY_MB", "FETCH_RUN_SIZE"):
            os.environ.pop(name, None)
        for patch in (
            mock.patch.dict(os.environ, environment),
            mock.patch.object(memory, "PROC", self.machine.proc),
            mock.patch.object(memory.e2e, "PROC", self.machine.proc),
            mock.patch.object(memory, "ROOT", self.here),
            mock.patch.object(memory, "GRADLE_HOME", self.machine.gradle_home),
            mock.patch.object(memory, "POLL", 0.01),
            mock.patch.object(memory, "LIGHT", LIGHT),
            mock.patch.object(memory, "HEAVY", HEAVY),
        ):
            patch.start()
            self.addCleanup(patch.stop)

    def checkout(self, name: str, settings: str = FETCH_SETTINGS) -> Path:
        root = self.tmp / name
        root.mkdir()
        (root / "settings.gradle.kts").write_text(settings)
        return root

    def set_up_gradle(self, root: Path, version: str = "9.9.4"):
        (root / "gradle/wrapper").mkdir(parents=True, exist_ok=True)
        (root / "gradle/wrapper/gradle-wrapper.properties").write_text(
            f"distributionUrl=https\\://services.gradle.org/distributions/gradle-{version}-bin.zip\n"
        )
        (root / "gradle/libs.versions.toml").write_text('[versions]\nkotlin = "2.4.21"\n')
        (root / "gradle.properties").write_text(f"org.gradle.jvmargs={' '.join(OPTIONS)}\norg.gradle.caching=true\n")

    def swell(self) -> Path:
        root = self.checkout("swell", SWELL_SETTINGS)
        self.set_up_gradle(root)
        return root

    def have(self, *arguments: str, for_emulator: bool = False, size: str = "heavy") -> float:
        """What a build here, or an emulator, would have, in GB."""
        settings = memory.Settings(list(arguments))
        with mock.patch.dict(os.environ, FETCH_RUN_SIZE=size):
            return round(memory.count(memory.Machine(), settings, HEAVY.need, for_emulator).have / 1024, 1)

    def emulator(self, pid: int, gb: float, checkout: Path):
        args = ["/sdk/emulator/qemu/qemu-system-x86_64-headless", "-avd", memory.e2e.avd_name(checkout)]
        self.machine.process(pid, args, gb)

    def take_slot(self, number: int | str, note: str):
        lock = (self.turn / f"slot-{number}.lock").open("w")
        self.addCleanup(lock.close)
        fcntl.flock(lock, fcntl.LOCK_EX)
        lock.write(note + "\n")
        lock.flush()
        return lock

    def run_main(self, *arguments: str) -> tuple[int, str]:
        output = io.StringIO()
        with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            status = memory.main(list(arguments))
        return status, output.getvalue()

    def test_an_idle_daemon_and_its_kotlin_daemon_count_as_available(self):
        self.assertEqual(self.have(), 8)
        self.machine.gradle(100, 4, self.other, self.here)
        self.assertEqual(self.have(), 12)
        self.machine.kotlin(101, 3)
        self.assertEqual(self.have(), 15)
        self.assertEqual(self.run_main("check", "test"), (0, ""))

    def test_no_more_than_a_build_grows_to_is_counted(self):
        self.machine.gradle(100, 9, self.here)
        self.machine.kotlin(101, 5)
        self.assertEqual(self.have(), 15)

    def test_a_busy_daemon_does_not_count(self):
        self.machine.gradle(100, 6, self.other, state="busy")
        # Its build may take 1 GB more.
        self.assertEqual(self.have(), 7)
        self.machine.log(100, "idle")
        self.assertEqual(self.have(), 14)

    def test_the_test_workers_of_a_busy_daemon_are_part_of_its_build(self):
        self.machine.gradle(100, 3, self.other, state="busy")
        self.machine.process(102, [JAVA, "worker.org.gradle.process.internal.worker.GradleWorkerMain"], 2, parent=100)
        self.machine.kotlin(101, 1)
        self.assertEqual(self.have(), 7)

    def test_only_a_daemon_this_checkout_would_be_given_counts(self):
        for number, misfit in enumerate(
            (
                {"options": ("-Xmx4g", *OPTIONS[::2])},
                {"options": (*OPTIONS, "-XX:MaxMetaspaceSize=1g")},
                {"version": "8.14.3"},
            )
        ):
            with self.subTest(misfit):
                self.machine.gradle(100 + number, 4, self.here, **misfit)
                self.assertEqual(self.have(), 8)
        for arguments in (["--no-daemon"], ["-Dorg.gradle.jvmargs=-Xmx2g"]):
            with self.subTest(arguments):
                self.machine.gradle(200, 4, self.here)
                self.assertEqual((self.have(), self.have(*arguments)), (12, 8))
        self.machine.kotlin(300, 2, version="2.4.0")
        self.machine.kotlin(301, 2, options=("-Xmx4g",))
        self.assertEqual(self.have(), 12)

    def test_a_kotlin_daemon_with_options_of_its_own(self):
        with (self.here / "gradle.properties").open("a") as file:
            file.write("kotlin.daemon.jvmargs=-Xmx2g -Dany=thing\n")
        self.machine.gradle(100, 1, self.here)
        # One that has Gradle's options, as in checkouts from before.
        self.machine.kotlin(101, 3)
        self.assertEqual(self.have(), 9)
        self.machine.kotlin(102, 2, options=("-Xmx2g", "-XX:+UseParallelGC"))
        self.assertEqual(self.have(), 11)
        for argument in ("-Dkotlin.daemon.jvmargs=-Xmx1g", "-Pkotlin.daemon.jvmargs=-Xmx1g"):
            self.assertEqual(self.have(argument), 8)

    def test_the_users_own_gradle_properties_go_first(self):
        self.machine.gradle(100, 4, self.here)
        (self.machine.gradle_home / "gradle.properties").write_text("org.gradle.jvmargs=-Xmx3g\n")
        self.assertEqual(self.have(), 8)

    def test_a_daemon_another_project_uses_does_not_count(self):
        self.machine.gradle(100, 4, self.foreign, self.here)
        self.assertEqual(self.have(), 8)

    def test_a_daemon_whose_worktrees_are_gone_counts(self):
        self.machine.gradle(100, 4, self.tmp / "merged-and-removed")
        self.assertEqual(self.have(), 12)

    def test_a_daemon_that_cannot_be_read_does_not_count(self):
        self.machine.gradle(100, 4)
        self.assertEqual(self.have(), 8)

    def test_a_kotlin_daemon_in_use_elsewhere_does_not_count(self):
        self.machine.kotlin(101, 3)
        self.assertEqual(self.have(), 11)
        self.machine.connect(101)
        self.assertEqual(self.have(), 8)

    def test_no_kotlin_daemon_counts_while_another_project_may_use_it(self):
        self.machine.kotlin(101, 3)
        self.machine.gradle(100, 4, self.foreign, options=("-Xmx1g",))
        self.assertEqual(self.have(), 11)
        self.machine.log(100, "busy", self.foreign)
        self.assertEqual(self.have(), 8)

    def test_a_checkout_reached_through_a_link_is_one_run(self):
        link = self.tmp / "link"
        link.symlink_to(self.other)
        self.machine.set_available(20)
        self.machine.gradle(100, 6, self.other, state="busy")
        self.take_slot(1, f"check in {link} since 00:10")
        self.assertEqual(self.have(), 19)

    def test_a_lock_of_the_same_number_elsewhere_is_no_slot(self):
        lock = self.turn / "slot-1.lock"
        lock.write_text(f"check in {self.other} since 00:10\n")
        self.assertEqual(memory.building(), {})
        (self.machine.proc / "locks").unlink()
        for device, expected in (("fe:7b", []), (memory.filesystem(self.turn), [self.other.resolve()])):
            (self.machine.proc / "locks").write_text(
                f"1: FLOCK  ADVISORY  WRITE 5 {device}:{lock.stat().st_ino} 0 EOF\n"
            )
            self.assertEqual(list(memory.building()), expected)

    def test_a_run_about_to_build_is_given_the_idle_daemon_first(self):
        self.machine.set_available(20)
        self.machine.gradle(100, 6, self.other)
        self.take_slot(1, f"check in {self.other} since 00:10")
        # 26 in all, less the 7 of the other run.
        self.assertEqual(self.have(), 19)
        self.machine.gradle(101, 5, self.other)
        # With a daemon each. The smaller one is the other's, so this counts the same as in the other order.
        self.assertEqual(self.have(), 24)

    def test_a_building_run_and_its_daemon_are_one(self):
        self.machine.set_available(20)
        self.machine.gradle(100, 6, self.other, state="busy")
        self.take_slot(1, f"check in {self.other} since 00:10")
        self.assertEqual(self.have(), 19)

    def test_slots_of_others_and_this_runs_own_are_left_out(self):
        self.take_slot(1, f"test in {self.foreign} since 00:10")
        self.take_slot(2, f"check in {self.here} since 00:10")
        self.take_slot(3, f"check in {self.other} since 00:10").close()
        with mock.patch.dict(os.environ, FETCH_SLOT_LOCK=str(self.turn / "slot-2.lock")):
            self.assertEqual(self.have(), 8)

    def test_a_build_of_swell_has_what_it_grows_to_set_aside(self):
        self.machine.set_available(20)
        swell = self.swell()
        lock = self.take_slot(1, f"check in {swell} since 00:10")
        self.assertEqual((self.have(), self.have(for_emulator=True)), (13, 13))
        Path(lock.name).write_text(f"test (light) in {swell} since 00:10\n")
        self.assertEqual(self.have(), 16)
        # Once it builds, less what its daemons hold.
        self.machine.gradle(100, 2, swell, state="busy")
        self.machine.kotlin(101, 1)
        self.assertEqual(self.have(), 19)
        # One without a slot, as for trying the app, is not known to be light.
        lock.close()
        self.assertEqual(self.have(), 16)

    def test_swell_is_the_same_app_under_its_old_name(self):
        self.machine.set_available(20)
        self.machine.gradle(100, 6, self.here)
        stale = self.stale()
        for name in ("swell", "audio"):
            with self.subTest(name):
                root = self.checkout(name, f'rootProject.name = "{name}"\n')
                # With another Gradle its run is given no daemon of Fetch's, and none is stopped before it builds.
                self.set_up_gradle(root, version="9.10")
                with self.take_slot(1, f"check in {root} since 00:10"):
                    self.assertEqual((self.have(), self.have(for_emulator=True)), (19, 13))
                    self.assertEqual(self.stopped(), [])
        self.assertEqual(self.stopped(), [stale])

    def test_a_daemon_that_swell_used_counts_unless_a_run_of_swell_is_given_it(self):
        self.machine.set_available(20)
        swell = self.swell()
        self.machine.gradle(100, 6, self.here, swell)
        self.assertEqual(self.have(), 26)
        self.take_slot(1, f"check in {swell} since 00:10")
        self.assertEqual((self.have(), self.have(for_emulator=True)), (19, 19))
        # With another Gradle it is given none of these, and takes its 7 GB beside them.
        self.set_up_gradle(swell, version="9.10")
        self.assertEqual((self.have(), self.have(for_emulator=True)), (19, 13))

    def test_an_end_to_end_run_of_older_scripts_that_has_built_takes_no_more(self):
        lock = self.take_slot(1, f"e2e in {self.other} since 00:10")
        self.assertEqual(self.have(), 1)
        Path(lock.name).write_text(f"e2e (built) in {self.other} since 00:10\n")
        self.assertEqual(self.have(), 8)

    def test_an_emulator_that_is_up_has_what_it_will_grow_to(self):
        self.machine.set_available(20)
        self.emulator(100, 3, self.other)
        self.assertEqual(self.have(), 16)
        # Whoever's turn it is, that is the same one.
        self.take_slot("emulator", f"e2e (built) in {self.other} since 00:10")
        self.assertEqual(self.have(), 16)
        self.emulator(100, 8, self.other)
        self.assertEqual(self.have(), 20)

    def test_an_emulator_about_to_start_is_counted_in_full(self):
        self.machine.set_available(20)
        lock = self.take_slot("emulator", f"e2e (built) in {self.other} since 00:10")
        self.assertEqual(self.have(), 13)
        # Not as a build besides, which is what older scripts take it for.
        Path(lock.name).write_text(f"e2e in {self.other} since 00:10\n")
        self.assertEqual(self.have(), 13)
        # Another one may be left from before.
        self.emulator(100, 4, self.here)
        self.assertEqual(self.have(), 10)
        lock.close()
        self.assertEqual(self.have(), 17)

    def test_an_emulator_leaves_a_build_its_memory_and_takes_over_no_daemon(self):
        self.machine.set_available(20)
        self.machine.gradle(100, 4, self.other)
        self.machine.kotlin(101, 2)
        self.assertEqual((self.have(), self.have(for_emulator=True)), (26, 20))
        # It has 6 GB of its 7 at hand in those daemons.
        self.take_slot(1, f"check in {self.other} since 00:10")
        self.assertEqual(self.have(for_emulator=True), 19)
        self.machine.gradle(100, 3, self.other, state="busy")
        self.assertEqual(self.have(for_emulator=True), 18)

    def slot(self) -> memory.e2e.EmulatorSlot:
        slot = memory.e2e.EmulatorSlot(self.turn)
        self.addCleanup(os.close, slot.lock)
        self.addCleanup(os.close, slot.memory)
        return slot

    def wait_for_emulator(self, slot) -> tuple[bool, str]:
        output = io.StringIO()
        with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            return memory.wait_for_emulator(slot), output.getvalue()

    def test_an_emulator_waits_for_memory_of_its_own(self):
        self.machine.set_available(9)
        slot = self.slot()
        note = self.turn / "slot-emulator.lock"
        self.assertRegex(note.read_text(), rf"^e2e \(built\) in .* since \d\d:\d\d$")
        self.assertEqual(self.wait_for_emulator(slot), (True, ""))
        # For older scripts, which go by a slot's note.
        self.assertRegex(note.read_text(), r"^e2e in .* since \d\d:\d\d$")
        self.machine.set_available(8.9)
        with mock.patch.object(memory, "LIMIT", 0.05):
            enough, output = self.wait_for_emulator(slot)
        self.assertFalse(enough)
        self.assertIn("This emulator would have 8.9 of 9.0 GB:", output)

    def test_builds_leave_a_waiting_emulator_its_memory_for_a_while(self):
        self.machine.set_available(8)
        slot = self.slot()
        os.environ["FETCH_SLOT_LOCK"] = ""
        self.assertEqual(self.have(), 1)
        os.environ["FETCH_SLOT_LOCK"] = str(self.turn / "slot-emulator.lock")
        with mock.patch.object(memory, "PRIORITY", 0), mock.patch.object(memory, "LIMIT", 0.05):
            self.assertFalse(self.wait_for_emulator(slot)[0])
        os.environ["FETCH_SLOT_LOCK"] = ""
        self.assertEqual(self.have(), 8)
        # And again once it starts.
        self.machine.set_available(12)
        self.assertTrue(self.wait_for_emulator(slot)[0])
        self.assertEqual(self.have(), 5)

    def test_a_small_machine_needs_half_of_its_memory(self):
        self.machine.total_gb = 16
        self.machine.set_available(8.1)
        self.assertEqual(self.run_main("wait", "0", "check"), (0, ""))
        self.machine.set_available(7.9)
        self.assertEqual(self.run_main("check", "check")[0], memory.NOT_ENOUGH)
        # Nor does an emulator wait for more.
        self.machine.set_available(8.1)
        self.assertEqual(self.wait_for_emulator(self.slot()), (True, ""))

    def test_a_machine_that_does_not_tell_its_memory_has_enough(self):
        (self.machine.proc / "meminfo").unlink()
        self.assertEqual(self.run_main("wait", "0", "check"), (0, ""))
        self.assertEqual(self.run_main("check", "check"), (0, ""))

    def test_the_need_can_be_set_and_turned_off(self):
        for chosen, status in (("0", 0), ("8000", 0), ("9000", memory.NOT_ENOUGH), ("8 GB", 1)):
            with self.subTest(chosen), mock.patch.dict(os.environ, FETCH_BUILD_MEMORY_MB=chosen):
                self.assertEqual(self.run_main("check", "check")[0], status)

    def test_what_builds_need_covers_what_they_were_measured_to_hold(self):
        # In MB, with the settings in gradle.properties.
        for size, measured in ((REAL_LIGHT, 5584), (REAL_HEAVY, 9036)):
            self.assertGreater(size.run, measured)
            self.assertGreaterEqual(size.need - size.run, 1024)

    def test_a_light_run_needs_less(self):
        self.machine.set_available(10)
        self.assertEqual(self.run_main("check", "test")[0], memory.NOT_ENOUGH)
        with mock.patch.dict(os.environ, FETCH_RUN_SIZE="light"):
            self.assertEqual(self.run_main("check", "test"), (0, ""))

    def test_a_light_run_has_less_set_aside(self):
        self.machine.set_available(20)
        lock = self.take_slot(1, f"test (light) in {self.other} since 00:10")
        self.assertEqual(self.have(), 16)
        # Also once it builds, whatever its daemon held before.
        self.machine.gradle(100, 3, self.other, state="busy")
        self.assertEqual(self.have(), 19)
        self.machine.gradle(100, 6, self.other, state="busy")
        self.assertEqual(self.have(), 20)
        # One that does not say so, as those of older scripts, is counted in full.
        Path(lock.name).write_text(f"test in {self.other} since 00:10\n")
        self.assertEqual(self.have(), 19)

    def test_a_light_run_counts_on_no_more_of_a_daemon_than_it_grows_to(self):
        self.machine.gradle(100, 6, self.here)
        self.assertEqual((self.have(), self.have(size="light")), (14, 12))

    def test_the_run_that_grows_less_may_be_given_the_larger_daemon(self):
        self.machine.set_available(20)
        self.machine.gradle(100, 2, self.other)
        self.machine.gradle(101, 6, self.other)
        lock = self.take_slot(1, f"test (light) in {self.other} since 00:10")
        # The light one has its 4 GB in the larger one, and this one takes over 2.
        self.assertEqual(self.have(), 22)
        self.assertEqual(self.have(for_emulator=True), 18)
        # The other way round: 1 GB more for the heavy one, and 2 to take over.
        Path(lock.name).write_text(f"check in {self.other} since 00:10\n")
        self.assertEqual(self.have(size="light"), 19)

    def test_the_run_that_grows_less_may_be_given_kotlins_daemon_too(self):
        self.machine.set_available(20)
        self.machine.gradle(100, 2, self.other)
        self.machine.gradle(101, 6, self.other)
        self.machine.kotlin(102, 2)
        self.take_slot(1, f"check in {self.other} since 00:10")
        # The heavy one still needs 5 beside Gradle's smaller daemon, and this one takes over its 4.
        self.assertEqual(self.have(size="light"), 19)

    def test_a_chosen_need_changes_nothing_for_others(self):
        self.machine.set_available(20)
        self.take_slot(1, f"check in {self.other} since 00:10")
        for chosen in ("5000", "20000"):
            with mock.patch.dict(os.environ, FETCH_BUILD_MEMORY_MB=chosen):
                self.assertEqual(self.have(), 13)

    def test_waiting_reminds_and_gives_up(self):
        with mock.patch.object(memory, "REMIND", 0):
            status, output = self.run_main("wait", str(memory.LIMIT - 1), "check")
        self.assertEqual(status, 1)
        self.assertIn("This check would have 8.0 of 11.0 GB:\n  8.0 GB is available", output)
        self.assertIn("Still waiting for memory after 60 minutes", output)
        self.assertIn("Gave up after 60 minutes without enough memory for check (8.0 of 11.0 GB):", output)

    # --- Stopping daemons ---

    def sleeper(self) -> subprocess.Popen:
        process = subprocess.Popen(["sleep", "60"])
        self.addCleanup(process.wait)
        self.addCleanup(process.kill)
        return process

    def stale(self, **more) -> int:
        """An idle daemon from before a change of org.gradle.jvmargs."""
        pid = self.sleeper().pid
        self.machine.gradle(pid, 5, self.other, options=("-Xmx4g",), **more)
        return pid

    def stopped(self, prepare=lambda: None, arguments=(), for_emulator=False) -> list[int]:
        """The processes stopped by a run that watches for longer than WATCH."""
        machine, watch = memory.Machine(), memory.Watch(memory.Settings(list(arguments)), for_emulator)
        ended = []
        with mock.patch.object(memory.os, "kill", lambda pid, _: ended.append(pid)):
            with mock.patch.object(memory.time, "monotonic") as clock:
                clock.return_value = 1000
                self.assertIsNone(watch.stop_unusable(machine))
                clock.return_value += memory.WATCH - 1
                machine.look()
                self.assertIsNone(watch.stop_unusable(machine))
                self.assertEqual(ended, [])
                prepare()
                clock.return_value += 2
                machine.look()
                watch.stop_unusable(machine)
        return ended

    def test_an_idle_daemon_that_fits_no_more_is_stopped(self):
        pid = self.stale()
        kotlin = self.sleeper().pid
        self.machine.kotlin(kotlin, 3, options=("-Xmx4g",), parent=pid)
        self.assertEqual(self.stopped(), [pid, kotlin])

    def test_a_daemon_is_really_ended_while_a_run_waits(self):
        process = self.sleeper()
        self.machine.gradle(process.pid, 5, self.other, options=("-Xmx4g",))
        with mock.patch.object(memory, "WATCH", 0), mock.patch.object(memory, "LIMIT", 1):
            _, output = self.run_main("wait", "0", "check")
        self.assertIn(f"Stopped Gradle's idle daemon {process.pid}, which held 5.0 GB", output)
        self.assertEqual(process.wait(timeout=10), -15)

    def test_a_daemon_that_does_anything_is_not_stopped(self):
        for name, wake in {
            "builds again": lambda pid: self.machine.log(pid, "busy", self.other),
            "is connected to": lambda pid: self.machine.connect(pid),
            "is connected to over IPv4": lambda pid: self.machine.connect(pid, "tcp"),
            "uses the CPU": lambda pid: self.machine.gradle(pid, 5, options=("-Xmx4g",), ticks=500),
            "has a worker": lambda pid: self.machine.process(90_000_001, ["java", "worker"], 1, parent=pid),
            "is about to be used": lambda pid: self.take_slot(1, f"check in {self.other} since 00:10"),
            "cannot be read": lambda pid: shutil.rmtree(self.machine.gradle_home / "daemon"),
            "cannot be told": lambda pid: (self.machine.proc / "net/tcp6").unlink(),
        }.items():
            with self.subTest(name):
                pid = self.stale()
                self.assertEqual(self.stopped(lambda: wake(pid)), [])
                self.machine.end(pid)
                with contextlib.suppress(FileNotFoundError):
                    self.machine.end(90_000_001)
                (self.turn / "slot-1.lock").write_text("")

    def test_only_a_daemon_of_fetch_alone_that_does_not_fit_is_stopped(self):
        self.machine.gradle(100, 5, self.here)
        self.machine.gradle(101, 5, self.other, self.foreign, options=("-Xmx4g",))
        self.machine.gradle(102, 5, self.foreign, self.other, options=("-Xmx4g",))
        self.machine.gradle(103, 5, self.tmp / "gone", options=("-Xmx4g",))
        self.machine.gradle(104, 5, options=("-Xmx4g",))
        self.assertEqual(self.stopped(), [])

    def test_a_daemon_that_swell_used_is_not_stopped(self):
        swell = self.swell()
        self.machine.gradle(100, 5, swell, self.other, options=("-Xmx4g",))
        self.machine.gradle(101, 5, self.other, swell)
        self.assertEqual(self.stopped(), [])
        self.assertEqual(self.stopped(for_emulator=True), [])

    def test_no_daemon_is_stopped_that_a_run_of_swell_may_be_given(self):
        swell = self.swell()
        pid = self.stale()
        self.take_slot(1, f"check in {swell} since 00:10")
        self.assertEqual(self.stopped(), [])
        self.assertEqual(self.stopped(for_emulator=True), [])
        # Once it builds, it has another.
        self.machine.gradle(102, 5, swell, state="busy")
        self.assertEqual(self.stopped(), [pid])
        self.assertEqual(self.stopped(for_emulator=True), [pid])

    def test_a_daemon_that_fits_is_stopped_for_an_emulator_alone(self):
        pid, kotlin = self.sleeper().pid, self.sleeper().pid
        self.machine.gradle(pid, 5, self.here)
        self.machine.kotlin(kotlin, 3, parent=pid)
        self.assertEqual(self.stopped(), [])
        self.assertEqual(self.stopped(for_emulator=True), [pid, kotlin])

        # Not while a run in a slot may be given it. Once that builds, it has another.
        lock = self.take_slot(1, f"check in {self.other} since 00:10")
        self.assertEqual(self.stopped(for_emulator=True), [])
        self.machine.gradle(102, 5, self.other, state="busy")
        self.assertEqual(self.stopped(for_emulator=True), [pid])
        lock.close()
        # Nor one that another project uses.
        self.machine.log(pid, "busy", self.foreign)
        self.machine.log(pid, "idle")
        self.assertEqual(self.stopped(for_emulator=True), [])

    def test_nothing_is_stopped_for_a_run_that_picks_its_daemon_itself(self):
        self.stale()
        self.assertEqual(self.stopped(arguments=["-Dorg.gradle.jvmargs=-Xmx1g"]), [])

    def test_a_kotlin_daemon_that_may_be_of_use_is_left(self):
        pid = self.stale()
        self.machine.kotlin(101, 3, parent=pid)
        self.assertEqual(self.stopped(), [pid])
        self.machine.kotlin(101, 3, options=("-Xmx4g",), parent=pid)
        self.machine.gradle(102, 5, self.foreign, state="busy", options=("-Xmx4g",))
        self.assertEqual(self.stopped(), [pid])


if __name__ == "__main__":
    unittest.main()
