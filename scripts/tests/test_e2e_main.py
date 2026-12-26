"""Tests for scripts/e2e-main.py: what a full end-to-end run on main is, what it came to and how that is told."""

import contextlib
import importlib.util
import io
import json
import os
import subprocess
import sys
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path
from unittest import mock

SCRIPT = Path(__file__).resolve().parents[1] / "e2e-main.py"
spec = importlib.util.spec_from_file_location("e2e_main", SCRIPT)
e2e_main = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = e2e_main
spec.loader.exec_module(e2e_main)
commit_runs = e2e_main.commit_runs

TEST = "org.iloni.fetch.e2e.PageTest#two"
SHA = "a" * 40


def failed(*repeats, test=TEST):
    return {"test": test, "error": "the page is black", "repeats": list(repeats)}


def shard(number, *failures, count=2, planned=3, ran=None, finished=True, repeat_failed=10):
    return {
        "shard": [number, count], "planned": planned, "ran": planned if ran is None else ran, "finished": finished,
        "repeatFailed": repeat_failed, "failed": list(failures),
    }


def full_run(id, state, event="schedule", created="2026-12-26T09:17:00Z", is_running=False, sha=SHA):
    return commit_runs.FullRun(id, sha, "main", event, created, f"https://run/{id}", state, is_running or state == "running")


class PlanTest(unittest.TestCase):
    def plan(self, event, ref="refs/heads/main", kind="branch", answer=None, **inputs):
        environment = {"GITHUB_EVENT_NAME": event, "GITHUB_REF": ref, "GITHUB_REF_TYPE": kind, **inputs}
        return e2e_main.plan(environment, answer or self.fail)[0]

    def test_a_scheduled_run_does_what_the_earlier_runs_say(self):
        for what, mode in (("skip", "skip"), ("run", "full")):
            self.assertEqual(self.plan("schedule", answer=lambda: commit_runs.Answer(what, "why")), mode)

    def test_a_scheduled_run_that_gets_no_answer_runs(self):
        for error in (subprocess.CalledProcessError(1, "gh"), KeyError("workflow_runs"), RuntimeError("anything")):
            self.assertEqual(self.plan("schedule", answer=mock.Mock(side_effect=error)), "full")

    def test_a_run_by_hand_is_never_skipped(self):
        self.assertEqual(self.plan("workflow_dispatch", FILTER="", UPGRADE=""), "full")
        self.assertEqual(self.plan("workflow_dispatch", "refs/tags/v1.0.0", "tag"), "full")

    def test_chosen_tests_and_other_branches_are_no_full_run(self):
        self.assertEqual(self.plan("workflow_dispatch", FILTER="PageTest"), "chosen")
        self.assertEqual(self.plan("workflow_dispatch", FILTER=" "), "chosen")
        self.assertEqual(self.plan("workflow_dispatch", UPGRADE="yes"), "chosen")
        self.assertEqual(self.plan("workflow_dispatch", "refs/heads/feat/x"), "chosen")

    def test_the_command_runs_when_github_cannot_be_read(self):
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / "output"
            environment = {
                "PATH": folder, "GITHUB_EVENT_NAME": "schedule", "GITHUB_REF": "refs/heads/main", "GITHUB_OUTPUT": str(output),
                "GITHUB_REPOSITORY": "o/r", "GITHUB_RUN_ID": "7", "GITHUB_SHA": SHA,
            }
            result = subprocess.run([sys.executable, "-I", str(SCRIPT), "plan"], env=environment, capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(output.read_text(), "mode=full\n")


class JudgeTest(unittest.TestCase):
    def judge(self, *outcomes, result="success"):
        return e2e_main.judge(list(outcomes), result)

    def test_all_passed(self):
        verdict = self.judge(shard(1), shard(2))
        self.assertEqual(verdict, {"result": "passed", "tests": [], "problems": []})

    def test_a_test_that_passes_all_ten_repeats_is_a_flake(self):
        verdict = self.judge(shard(1), shard(2, failed(*[None] * 10)))
        self.assertEqual((verdict["result"], verdict["problems"]), ("flake", []))
        self.assertEqual((verdict["tests"][0]["repeats"], verdict["tests"][0]["failedAgain"]), (10, 0))

    def test_a_test_that_fails_one_repeat_has_failed(self):
        verdict = self.judge(shard(1), shard(2, failed(*[None] * 9, "black again")), result="failure")
        self.assertEqual(verdict["result"], "failed")
        self.assertEqual((verdict["tests"][0]["failedAgain"], verdict["tests"][0]["errorAgain"]), (1, "black again"))

    def test_one_failure_among_flakes_or_a_broken_shard_is_a_failure(self):
        flake = failed(*[None] * 10, test="A#a")
        self.assertEqual(self.judge(shard(1, flake), shard(2, failed("again")), result="failure")["result"], "failed")
        self.assertEqual(self.judge(shard(1, finished=False), shard(2, failed("again")), result="failure")["result"], "failed")

    def test_whatever_is_missing_is_unclear(self):
        flake = failed(*[None] * 10)
        for name, outcomes in {
            "no shard": [],
            "a missing shard": [shard(1)],
            "a shard that broke off": [shard(1), shard(2, ran=1)],
            "repeats that broke off": [shard(1), shard(2, finished=False)],
            "too few repeats": [shard(1), shard(2, failed(*[None] * 9))],
            "no repeats": [shard(1), shard(2, failed())],
            "repeats that nobody asked for": [shard(1), shard(2, failed(), repeat_failed=0)],
            "a shard without tests": [shard(1), shard(2, planned=0)],
            "shards of two runs": [shard(1), shard(2, flake, count=4)],
        }.items():
            with self.subTest(name):
                verdict = self.judge(*outcomes)
                self.assertEqual(verdict["result"], "unclear")
                self.assertTrue(verdict["problems"])

    def test_shards_that_github_calls_failed_do_not_pass(self):
        for result in ("failure", "cancelled", "skipped", ""):
            self.assertEqual(self.judge(shard(1), shard(2), result=result)["result"], "unclear")


class VerdictTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.addCleanup(os.chdir, os.getcwd())
        os.chdir(self.folder)

    def write(self, *outcomes):
        for number, outcome in enumerate(outcomes, 1):
            place = self.folder / "outcomes" / f"e2e-outcome-{number}"
            place.mkdir(parents=True)
            (place / "outcome.json").write_text(outcome if isinstance(outcome, str) else json.dumps(outcome))

    def verdict(self, result="success", runs=()):
        environment = {
            "GITHUB_SHA": SHA, "GITHUB_REPOSITORY": "o/r", "GITHUB_RUN_ID": "7", "RESULT": result,
            "GITHUB_STEP_SUMMARY": str(self.folder / "summary.md"),
        }
        full_runs = mock.Mock(side_effect=runs) if isinstance(runs, Exception) else mock.Mock()
        if not isinstance(runs, Exception):
            full_runs.return_value.newest_first.return_value = list(runs)
        printed = io.StringIO()
        merges = [{"commit": "b" * 40, "subject": "feat: something (FET-1)"}]
        with mock.patch.dict(os.environ, environment), mock.patch.object(commit_runs, "FullRuns", full_runs), \
                mock.patch.object(commit_runs.Commits, "contains", return_value=True), \
                mock.patch.object(e2e_main, "merges_between", return_value=merges), contextlib.redirect_stdout(printed):
            code = e2e_main.verdict_command(self.folder / "outcomes")
        return code, json.loads((self.folder / "verdict.json").read_text()), printed.getvalue()

    def test_a_failure_names_its_tests_errors_and_the_merges_since_the_last_pass(self):
        self.write(shard(1), shard(2, failed("black again", None)))
        code, verdict, printed = self.verdict("failure", [full_run(7, "running"), full_run(5, "failed"), full_run(3, "passed")])
        self.assertEqual((code, verdict["result"], verdict["since"]["run"]), (1, "failed", 3))
        self.assertEqual((verdict["schemaVersion"], verdict["commit"], verdict["run"]), (1, SHA, 7))
        summary = (self.folder / "summary.md").read_text()
        for text in (TEST, "failed again in 1 of 2 repeats", "black again", "feat: something (FET-1)", "https://run/3"):
            self.assertIn(text, summary)
        self.assertIn("::error title=Failed again::PageTest#two", printed)

    def test_a_flake_is_green_and_still_seen(self):
        self.write(shard(1), shard(2, failed(*[None] * 10)))
        code, verdict, printed = self.verdict()
        self.assertEqual((code, verdict["result"]), (0, "flake"))
        self.assertIn("passed all 10 repeats", (self.folder / "summary.md").read_text())
        self.assertIn("::warning ", printed)

    def test_no_or_unreadable_results_are_red(self):
        self.assertEqual(self.verdict()[:1], (1,))
        self.write(shard(1), "{", shard(2))
        code, verdict, _ = self.verdict()
        self.assertEqual((code, verdict["result"]), (1, "unclear"))
        self.assertIn("e2e-outcome-2", " ".join(verdict["problems"]))

    def test_the_verdict_stands_when_the_earlier_runs_cannot_be_read(self):
        self.write(shard(1), shard(2, failed("again")))
        code, verdict, _ = self.verdict("failure", RuntimeError("no answer"))
        self.assertEqual((code, verdict["result"], verdict["merges"]), (1, "failed", None))
        self.assertIn("no answer", " ".join(verdict["problems"]))

    def test_an_error_cannot_end_its_block(self):
        self.assertTrue(e2e_main.code("a\n```\nb").startswith("````text\n"))


class MergesTest(unittest.TestCase):
    def test_they_are_mains_own_commits(self):
        with tempfile.TemporaryDirectory() as folder:
            def git(*args):
                command = ["git", "-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "commit.gpgsign=false", *args]
                return subprocess.run(command, cwd=folder, check=True, capture_output=True, text=True).stdout.strip()

            git("init", "-q")
            for subject in ("one", "two\twith a tab", "three"):
                git("commit", "-q", "--allow-empty", "-m", subject)
            commits = commit_runs.Commits(folder)
            found = e2e_main.merges_between(commits, git("rev-parse", "HEAD~2"), git("rev-parse", "HEAD"))
            self.assertEqual([merge["subject"] for merge in found], ["three", "two\twith a tab"])
            self.assertIsNone(e2e_main.merges_between(commits, "f" * 40, "HEAD"))


class LatestTest(unittest.TestCase):
    NOW = datetime(2026, 12, 26, 12, 0, tzinfo=timezone.utc)

    def latest(self, *runs, verdicts=None, now=NOW):
        commits = mock.Mock()
        commits.contains.side_effect = lambda commit, earlier: commit == earlier
        answer = e2e_main.latest(list(runs), (verdicts or {}).get, now, "o/r", commits)
        return answer, e2e_main.latest_as_text(answer)

    def told(self, result, run):
        return {
            "result": result, "commit": SHA, "run": run, "url": f"https://run/{run}", "finished": "then", "problems": [],
            "tests": [], "since": None, "merges": None,
        }

    def test_it_is_the_newest_run_that_ended(self):
        runs = [full_run(4, "running"), full_run(3, "failed"), full_run(2, "passed")]
        answer, text = self.latest(*runs, verdicts={3: self.told("failed", 3), 2: self.told("passed", 2)})
        self.assertEqual((answer["verdict"]["run"], answer["running"]), (3, "https://run/4"))
        self.assertIn("Failed again", text)
        self.assertIn("in progress: https://run/4", text)

    def test_what_stops_releases_is_told_though_the_last_run_passed(self):
        older = full_run(4, "passed", event="workflow_dispatch", sha="b" * 40)
        answer, text = self.latest(older, full_run(3, "failed"))
        self.assertEqual((answer["verdict"]["result"], answer["stopsReleases"]), ("passed", "https://run/3"))
        self.assertIn("Nothing can be released", text)
        self.assertIsNone(self.latest(full_run(4, "passed"), full_run(3, "failed"))[0]["stopsReleases"])

    def test_a_failed_run_that_is_run_again_is_both(self):
        answer, _ = self.latest(full_run(3, "failed", is_running=True), verdicts={3: self.told("failed", 3)})
        self.assertEqual((answer["verdict"]["result"], answer["running"]), ("failed", "https://run/3"))

    def test_a_skipped_run_leaves_the_one_before_as_the_last_result(self):
        answer, text = self.latest(full_run(3, "other"), full_run(2, "passed"), verdicts={2: self.told("flake", 2)})
        self.assertEqual((answer["verdict"]["result"], answer["lastScheduled"]["wasSkipped"]), ("flake", True))
        self.assertIn("had nothing new to test", text)

    def test_a_cancelled_run_and_a_missing_account_are_no_pass(self):
        self.assertEqual(self.latest(full_run(3, "unfinished"), full_run(2, "passed"))[0]["verdict"]["result"], "unclear")
        self.assertEqual(self.latest(full_run(3, "failed"))[0]["verdict"]["result"], "unclear")
        # An artifact from before a rerun that failed.
        self.assertEqual(self.latest(full_run(3, "failed"), verdicts={3: self.told("passed", 3)})[0]["verdict"]["result"], "unclear")
        # The job passed, so only the account of it is gone, as after 90 days.
        self.assertEqual(self.latest(full_run(3, "passed"))[0]["verdict"]["result"], "passed")

    def test_a_schedule_that_has_stopped_is_told(self):
        run = full_run(3, "passed")
        self.assertFalse(self.latest(run)[0]["isOverdue"])
        answer, text = self.latest(run, now=datetime(2026, 12, 27, 9, 0, tzinfo=timezone.utc))
        self.assertTrue(answer["isOverdue"])
        self.assertIn("OVERDUE", text)
        # Runs by hand do not show that the schedule works.
        self.assertTrue(self.latest(full_run(4, "passed", event="workflow_dispatch"))[0]["isOverdue"])

    def test_before_the_first_run(self):
        answer, text = self.latest()
        self.assertIsNone(answer["verdict"])
        self.assertIn("No full run on main has ended yet.", text)


if __name__ == "__main__":
    unittest.main()
