"""Tests for scripts/commit-runs.py: which run counts for a commit, above all where that is unclear."""

import importlib.util
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("commit_runs", ROOT / "scripts" / "commit-runs.py")
commit_runs = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = commit_runs
spec.loader.exec_module(commit_runs)

APP = "app/src/main/kotlin/Main.kt"


class PathsTest(unittest.TestCase):
    def test_what_the_app_does_not_contain(self):
        for path in (
            "docs/ci.md", "docs/code/app.md", "branding/dev/icon.svg", "AGENTS.md", "README.md", ".claude/rules",
            "scripts/tests/test_release.py", "scripts/release.py", "scripts/commit-runs.py", ".github/workflows/ci.yml",
        ):
            self.assertFalse(commit_runs.is_the_apps(path), path)

    def test_everything_else_counts_and_so_does_what_nobody_listed(self):
        for path in (
            APP, "core/engine/build.gradle.kts", "gradle/libs.versions.toml", "gradle.properties", "linkapps/build.gradle.kts",
            "app/src/androidTest/kotlin/PageTest.kt", "app/src/main/assets/notes.md", "THIRD_PARTY_LICENSES/README.md",
            # What builds and runs the tests.
            "scripts/dev.sh", "scripts/e2e.py", "scripts/build-memory.py", ".github/workflows/e2e.yml",
            "scripts/something-new.py", ".github/workflows/something-new.yml", "somewhere/new.txt", "docs.kt", "",
            "docs/two\nlines",
        ):
            self.assertTrue(commit_runs.is_the_apps(path), path)

    def test_every_listed_script_and_workflow_exists(self):
        """A renamed one would count as the app's, which is safe, but its old name must not stay listed."""
        there = subprocess.run(["git", "ls-files"], cwd=ROOT, capture_output=True, text=True).stdout.splitlines()
        listed = commit_runs.OUTSIDE_THE_APP.pattern
        for folder, group, ending in ((r"scripts/", r"scripts/\((ci-.*?)\)\n", ""), (".github/workflows/", r"workflows/\((.*?)\)\\", ".yml")):
            names = re.search(group, listed, re.DOTALL)[1].replace("release\\.(py|sh)", "release\\.py | release\\.sh")
            for name in names.replace("\\", "").split("|"):
                self.assertIn(folder + name.strip() + ending, there)


class Repository(unittest.TestCase):
    """A history of commits, each named after what it changes."""

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.git("init", "-q", "-b", "main")
        self.commits = commit_runs.Commits(self.root)
        self.number = 0

    def git(self, *args):
        identity = ["-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "commit.gpgsign=false"]
        return subprocess.run(["git", *identity, *args], cwd=self.root, check=True, capture_output=True, text=True).stdout.strip()

    def commit(self, path=APP, text=None):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        self.number += 1
        file.write_text(text or str(self.number))
        self.git("add", "-A")
        self.git("commit", "-q", "-m", f"change {path}")
        return self.git("rev-parse", "HEAD")

    def run_of(self, sha, state, id, branch="main", event="schedule"):
        return commit_runs.FullRun(id, sha, branch, event, "2026-12-26T09:17:00Z", f"https://run/{id}", state)


class CommitsTest(Repository):
    def test_the_app_is_the_same_only_if_all_changes_are_outside_it(self):
        one = self.commit()
        docs = self.commit("docs/a.md")
        both = self.commit("docs/a.md")
        app = self.commit()
        self.assertTrue(self.commits.have_the_same_app(one, one))
        self.assertTrue(self.commits.have_the_same_app(one, both))
        # In both directions, as a release may be of an older commit.
        self.assertTrue(self.commits.have_the_same_app(both, docs))
        self.assertFalse(self.commits.have_the_same_app(one, app))
        self.assertFalse(self.commits.have_the_same_app(app, one))

    def test_a_file_moved_out_of_the_app_changes_it(self):
        one = self.commit("app/notes.txt", "the same text\n" * 20)
        (self.root / "docs").mkdir()
        self.git("mv", "app/notes.txt", "docs/notes.txt")
        self.git("commit", "-q", "-m", "move")
        self.assertFalse(self.commits.have_the_same_app(one, self.git("rev-parse", "HEAD")))

    def test_an_unknown_commit_is_neither_the_same_nor_contained(self):
        one, unknown = self.commit(), "f" * 40
        self.assertIsNone(self.commits.changes(unknown, one))
        self.assertFalse(self.commits.have_the_same_app(unknown, one))
        self.assertFalse(self.commits.contains(one, unknown))
        self.assertFalse(self.commits.contains(unknown, one))


def job(name, conclusion="success", attempt=1, id=1):
    return {"name": name, "status": "completed", "conclusion": conclusion, "run_attempt": attempt, "id": id}


class StateTest(unittest.TestCase):
    def state(self, *jobs, conclusion="success", status="completed", event="schedule", title="End-to-end", attempt=1):
        run = {"status": status, "conclusion": conclusion, "event": event, "display_title": title, "run_attempt": attempt}
        return commit_runs.state_of(run, lambda: list(jobs))

    def test_a_full_run_is_what_its_own_job_says(self):
        self.assertEqual(self.state(job("full set")), "passed")
        self.assertEqual(self.state(job("full set", "failure"), conclusion="failure"), "failed")

    def test_a_run_in_progress_is_not_asked(self):
        run = {"status": "queued", "conclusion": None, "event": "schedule"}
        self.assertEqual(commit_runs.state_of(run, self.fail), "running")

    def test_the_last_attempt_counts(self):
        first, second = job("full set", "failure", 1, 5), job("full set", "success", 2, 9)
        self.assertEqual(self.state(second, first), "passed")
        self.assertEqual(self.state(job("full set", "failure", 2, 9), job("full set", "success", 1, 5), conclusion="failure"), "failed")

    def test_a_failure_stands_until_a_later_attempt_has_passed(self):
        failure = job("full set", "failure", 1, 5)
        again = {"status": "in_progress", "conclusion": None, "attempt": 2}
        self.assertEqual(self.state(failure, **again), "failed")
        self.assertEqual(self.state(failure, job("full set", None, 2, 9), **again), "failed")
        self.assertEqual(self.state(failure, job("full set", "cancelled", 2, 9), conclusion="cancelled", attempt=2), "failed")
        self.assertEqual(self.state(failure, conclusion="cancelled", attempt=2), "failed")
        # A pass does not stand in the same way.
        self.assertEqual(self.state(job("full set"), **again), "running")

    def test_a_cancelled_run_never_passes(self):
        for jobs in ((), (job("e2e (1/4)", "cancelled"),), (job("full set", "cancelled"),), (job("full set"),)):
            self.assertEqual(self.state(*jobs, conclusion="cancelled"), "unfinished")

    def test_any_other_result_of_the_job_is_none(self):
        for conclusion in ("skipped", "timed_out", "neutral", None):
            self.assertEqual(self.state(job("full set", conclusion), conclusion="failure"), "unfinished")

    def test_a_run_with_a_filter_or_nothing_to_test_is_no_full_run(self):
        self.assertEqual(self.state(job("plan")), "other")
        chosen = {"event": "workflow_dispatch", "title": "Chosen tests: PageTest"}
        self.assertEqual(self.state(job("e2e"), **chosen), "other")
        self.assertEqual(self.state(job("e2e", "failure"), conclusion="failure", **chosen), "other")
        # Known while it runs, so that no release waits for it.
        self.assertEqual(self.state(status="in_progress", conclusion=None, **chosen), "other")

    def test_a_full_run_whose_plan_failed_is_not_passed_over(self):
        for event in ("schedule", "workflow_dispatch"):
            jobs = (job("plan", "failure"), job("e2e", "failure"))
            self.assertEqual(self.state(*jobs, conclusion="failure", event=event), "unfinished")


class ListTest(unittest.TestCase):
    def setUp(self):
        self.asked = []
        self.answers = {}

    def api(self, *args):
        self.asked.append(args[-1])
        if "/jobs" in args[-1]:
            return [{"jobs": [job("full set")]}]
        return {"workflow_runs": next((runs for part, runs in self.answers.items() if part in args[-1]), [])}

    def run_(self, id, branch="main", event="schedule", status="completed", attempt=1):
        return {
            "id": id, "head_sha": f"{id:040x}", "head_branch": branch, "event": event, "status": status,
            "conclusion": "success", "run_attempt": attempt, "created_at": "2026-12-26T09:17:00Z", "html_url": f"https://run/{id}",
        }

    def test_only_runs_of_main_and_release_tags_count_once_each_and_newest_first(self):
        dispatched = [
            self.run_(5, "v1.2.0-preview", "workflow_dispatch"), self.run_(6, "feat/x", "workflow_dispatch"),
            self.run_(4, event="workflow_dispatch"), self.run_(8, "v1-test", "workflow_dispatch"),
        ]
        self.answers = {"branch=main": [self.run_(3), self.run_(4, event="workflow_dispatch"), self.run_(9, event="push")],
                        "event=workflow_dispatch": dispatched, "head_sha=": [self.run_(1, "v0.1.0", "workflow_dispatch")]}
        runs = commit_runs.FullRuns("o/r", self.api)
        self.assertEqual([run.id for run in runs.newest_first("a" * 40)], [5, 4, 3, 1])
        self.assertEqual([run.id for run in runs.newest_first()], [5, 4, 3])
        self.assertTrue(any(f"head_sha={'a' * 40}" in asked for asked in self.asked))

    def test_the_weekly_runs_at_full_size_are_found_further_back(self):
        title = {"display_title": commit_runs.FULL_SIZE_TITLE}
        usual = [self.run_(id) for id in range(100, 60, -1)]
        self.answers = {"branch=main": [*usual[:5], self.run_(80) | title, *usual[5:], self.run_(9) | title]}
        runs = commit_runs.FullRuns("o/r", self.api).newest_first()
        self.assertEqual([run.id for run in commit_runs.of_size(runs, True)], [80, 9])
        self.assertEqual(len(commit_runs.of_size(runs, False)), 19)
        # The title of a run of chosen tests is another, whatever its size.
        self.assertFalse(commit_runs.is_full_size({"display_title": "Chosen tests: Full size"}))

    def test_an_ended_run_is_read_once_until_it_is_run_again(self):
        self.answers = {"branch=main": [self.run_(3)]}
        runs = commit_runs.FullRuns("o/r", self.api)
        for attempt, reads in ((1, 1), (1, 1), (2, 2)):
            self.answers["branch=main"] = [self.run_(3, attempt=attempt)]
            runs.newest_first()
            self.assertEqual(sum("/jobs" in asked for asked in self.asked), reads)


class IsRunNeededTest(Repository):
    def needed(self, sha, *runs):
        return commit_runs.is_run_needed(sha, list(runs), self.commits).what

    def test_only_a_pass_of_the_same_app_skips_the_run(self):
        one = self.commit()
        docs = self.commit("docs/a.md")
        self.assertEqual(self.needed(docs, self.run_of(one, "passed", 1)), "skip")
        self.assertEqual(self.needed(one, self.run_of(one, "passed", 1)), "skip")
        app = self.commit()
        self.assertEqual(self.needed(app, self.run_of(one, "passed", 1)), "run")

    def test_without_an_earlier_run_it_runs(self):
        self.assertEqual(self.needed(self.commit()), "run")

    def test_after_a_red_or_cancelled_run_it_runs_though_nothing_changed(self):
        one = self.commit()
        for state in ("failed", "unfinished"):
            self.assertEqual(self.needed(one, self.run_of(one, state, 2), self.run_of(one, "passed", 1)), "run")

    def test_runs_that_say_nothing_are_looked_past(self):
        one = self.commit()
        for state in ("other", "running"):
            self.assertEqual(self.needed(one, self.run_of(one, state, 2), self.run_of(one, "passed", 1)), "skip")
            self.assertEqual(self.needed(one, self.run_of(one, state, 2)), "run")

    def test_an_unknown_commit_runs(self):
        self.assertEqual(self.needed(self.commit(), self.run_of("f" * 40, "passed", 1)), "run")

    def test_an_older_commits_pass_does_not_hide_a_failure(self):
        one, two = self.commit(), self.commit()
        # Main failed, and then somebody ran the tests on an older release's tag.
        runs = [self.run_of(one, "passed", 2, "v1.0.0", "workflow_dispatch"), self.run_of(two, "failed", 1)]
        self.assertEqual(self.needed(two, *runs), "run")


class MayReleaseTest(Repository):
    def answer(self, sha, *runs, requested_after=None):
        answer = commit_runs.may_release(sha, list(runs), self.commits, requested_after)
        return answer.what, answer.run and answer.run.id

    def test_a_pass_of_the_commit_or_of_the_same_app_releases(self):
        one = self.commit()
        docs = self.commit("docs/a.md")
        self.assertEqual(self.answer(one, self.run_of(one, "passed", 1)), ("release", 1))
        self.assertEqual(self.answer(docs, self.run_of(one, "passed", 1)), ("release", 1))
        self.assertEqual(self.answer(one, self.run_of(docs, "passed", 1)), ("release", 1))

    def test_an_untested_commit_asks_for_one_run(self):
        one, two = self.commit(), self.commit()
        passed = self.run_of(one, "passed", 1)
        self.assertEqual(self.answer(two, passed), ("request", None))
        self.assertEqual(self.answer(two, passed, requested_after=1), ("wait", None))
        own = lambda state: self.run_of(two, state, 2, "v1.0.0", "workflow_dispatch")  # noqa: E731
        self.assertEqual(self.answer(two, own("running"), passed, requested_after=1), ("wait", 2))
        self.assertEqual(self.answer(two, own("passed"), passed, requested_after=1), ("release", 2))
        for state in ("failed", "unfinished"):
            self.assertEqual(self.answer(two, own(state), passed, requested_after=1), ("refuse", 2))

    def test_a_filtered_run_beside_the_requested_one_does_not_end_the_wait(self):
        one = self.commit()
        # Nor before GitHub lists the requested one.
        chosen = self.run_of(one, "other", 3, "v1.0.0", "workflow_dispatch")
        self.assertEqual(self.answer(one, chosen, requested_after=1), ("wait", None))
        self.assertEqual(self.answer(one, chosen), ("request", None))
        runs = [self.run_of(one, "other", 3, "v1.0.0", "workflow_dispatch"), self.run_of(one, "running", 2, "v1.0.0", "workflow_dispatch")]
        self.assertEqual(self.answer(one, *runs, requested_after=1), ("wait", 2))

    def test_a_cancelled_run_is_no_pass_and_no_failure(self):
        one = self.commit()
        self.assertEqual(self.answer(one, self.run_of(one, "unfinished", 1)), ("request", None))
        self.assertEqual(self.answer(one, self.run_of(one, "unfinished", 2), self.run_of(one, "passed", 1)), ("release", 1))

    def test_nothing_is_released_while_the_last_run_on_main_failed(self):
        good, bad = self.commit(), self.commit()
        docs = self.commit("docs/a.md")
        runs = [self.run_of(bad, "failed", 2), self.run_of(good, "passed", 1)]
        self.assertEqual(self.answer(bad, *runs), ("refuse", 2))
        # Nor what differs from it only in files the app doesn't contain, nor an older commit that passed.
        self.assertEqual(self.answer(docs, *runs), ("refuse", 2))
        self.assertEqual(self.answer(good, *runs), ("refuse", 2))

    def test_a_failed_run_that_is_run_again_is_waited_for(self):
        good, bad = self.commit(), self.commit()
        again = commit_runs.FullRun(2, bad, "main", "schedule", "", "https://run/2", "failed", is_running=True)
        for sha in (good, bad):
            self.assertEqual(self.answer(sha, again, self.run_of(good, "passed", 1)), ("wait", 2))

    def test_a_later_commit_may_be_the_fix_and_has_to_pass_itself(self):
        good, bad, fix = self.commit(), self.commit(), self.commit()
        failed = self.run_of(bad, "failed", 2)
        self.assertEqual(self.answer(fix, failed, self.run_of(good, "passed", 1)), ("request", None))
        self.assertEqual(self.answer(fix, self.run_of(fix, "passed", 3), failed), ("release", 3))
        # Which also settles it for the older commit that passed, but not for the one that failed.
        runs = [self.run_of(fix, "passed", 3), failed, self.run_of(good, "passed", 1)]
        self.assertEqual(self.answer(good, *runs), ("release", 1))
        self.assertEqual(self.answer(bad, *runs), ("refuse", 2))

    def test_going_back_to_what_passed_before_a_failure_is_tested_again(self):
        good = self.commit(text="good")
        bad, reverted = self.commit(text="bad"), self.commit(text="good")
        runs = [self.run_of(bad, "failed", 2), self.run_of(good, "passed", 1)]
        self.assertEqual(self.answer(reverted, *runs), ("request", None))

    def test_an_older_commits_pass_does_not_settle_a_failure(self):
        good, bad = self.commit(), self.commit()
        runs = [self.run_of(good, "passed", 3, "v1.0.0", "workflow_dispatch"), self.run_of(bad, "failed", 2)]
        self.assertEqual(self.answer(good, *runs), ("refuse", 2))

    def test_a_failure_on_an_unknown_commit_stops_the_release(self):
        one = self.commit()
        self.assertEqual(self.answer(one, self.run_of("f" * 40, "failed", 2), self.run_of(one, "passed", 1)), ("refuse", 2))


class LastPassTest(Repository):
    def test_it_is_the_newest_on_a_commit_before(self):
        one, two, three = self.commit(), self.commit(), self.commit()
        runs = [self.run_of(three, "passed", 4), self.run_of(two, "failed", 3), self.run_of(one, "passed", 2), self.run_of(one, "passed", 1)]
        self.assertEqual(commit_runs.last_pass_before(two, runs, self.commits).id, 2)
        self.assertIsNone(commit_runs.last_pass_before(two, runs[:2], self.commits))

    def test_an_app_that_failed_last_has_not_passed(self):
        one, docs = self.commit(), self.commit("docs/a.md")
        passed, failed = self.run_of(one, "passed", 1), self.run_of(docs, "failed", 2)
        self.assertEqual(commit_runs.last_pass_of_the_app(docs, [passed], self.commits).id, 1)
        self.assertIsNone(commit_runs.last_pass_of_the_app(one, [failed, passed], self.commits))
        self.assertIsNone(commit_runs.last_pass_of_the_app(self.commit(), [passed], self.commits))


if __name__ == "__main__":
    unittest.main()
