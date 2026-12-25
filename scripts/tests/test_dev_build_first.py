"""Tests for how end-to-end runs build before they queue for the emulator, and for whom memory is left."""

import shutil
import signal
import unittest

from fake_checkouts import SHORT, CheckoutsTest, Run


class BuildFirstTest(CheckoutsTest):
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
        apks = ("app/dev", "app/androidTest/dev", "linkapps/owner", "linkapps/browser")
        self.assertEqual((self.tmp / "installed.log").read_text(), "".join(f"{apk} first\n" for apk in apks))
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
                    self.assertEqual(len(self.apks()), 0 if phase == "building" else 4)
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
