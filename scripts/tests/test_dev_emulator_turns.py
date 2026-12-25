"""Tests for how end-to-end runs of several checkouts share the one emulator a machine may have."""

import json
import os
import shutil
import signal
import subprocess
import time
import unittest

from fake_checkouts import SHORT, CheckoutsTest

# How scripts from before the line wait: with the turn, until no emulator is up.
OLD_WAIT = r"""
echo has the turn
while compgen -G "$FETCH_PROC/*/cmdline" >/dev/null; do sleep 0.02; done
"""

KEPT_WAIT = "Waiting for another emulator to stop (fetch-e2e-"


class EmulatorTurnsTest(CheckoutsTest):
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
        self.assertEqual(len(self.apks()), 4)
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
                # Both limits are over by its second look.
                run = self.b.e2e(FETCH_E2E_MINUTE="0.002")
                self.says(run, f"Waiting for another emulator to stop ({avd}, process {other.pid}")
                self.assertNotIn("It is stopped once", run.output)
                since = time.monotonic()
                self.wait_until(lambda: time.monotonic() - since > 0.5, "it looks again")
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


if __name__ == "__main__":
    unittest.main()
