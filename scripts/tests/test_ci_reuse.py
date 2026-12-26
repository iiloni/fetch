"""Tests for scripts/ci-reuse.py: when CI goes by an earlier pass, above all when it must not. Each starts
from a history and answers of GitHub's in which the pass counts, and changes one thing."""

import copy
import importlib.util
import json
import os
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from datetime import datetime, timedelta, timezone
from io import StringIO
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("ci_reuse", ROOT / "scripts" / "ci-reuse.py")
ci_reuse = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = ci_reuse
spec.loader.exec_module(ci_reuse)
ci_reuse.PAUSE = 0

REPOSITORY = "o/r"
NOW = datetime(2026, 12, 26, 12, tzinfo=timezone.utc)
APP = "app/src/main/kotlin/Main.kt"
OWN = 900


def step(name, conclusion="success"):
    return {"name": name, "status": "completed", "conclusion": conclusion}


def check(sha, conclusion="success", attempt=1):
    steps = [step("Set up job"), step(f"Test commit {sha}"), step("Run ./scripts/dev.sh check", conclusion)]
    return {"name": "check", "status": "completed", "conclusion": conclusion, "run_attempt": attempt, "steps": steps}


def skipped():
    return {"name": "check", "status": "completed", "conclusion": "skipped", "run_attempt": 1, "steps": []}


class Case(unittest.TestCase):
    """main at `base`, a branch from it at `head`, and `merge`, GitHub's merge of the two, which run 10 passed on."""

    path = APP

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.git("init", "-q", "-b", "main")
        self.write("README.md", "one")
        self.base = self.commit()
        self.git("checkout", "-q", "-b", "feature")
        self.write(self.path, "feature")
        self.head = self.commit()
        self.merge = self.merged(self.base, self.head)
        self.runs, self.jobs, self.pulls, self.asked = {}, {}, [], []
        self.tip = self.base
        # The commits that main's runs stored a cache for, how many hours ago, and how their `check` ended.
        self.caches = [(self.base, 3, "success")]
        self.cache_key = "gradle-home-v2|Linux-X64|check[abc]-%s"
        self.add_run(10, [check(self.merge)])

    def git(self, *args):
        identity = ["-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "commit.gpgsign=false"]
        return subprocess.run(["git", *identity, *args], cwd=self.root, check=True, capture_output=True, text=True).stdout.strip()

    def write(self, path, text):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text)

    def commit(self, message="change"):
        self.git("add", "-A")
        self.git("commit", "-q", "-m", message)
        return self.git("rev-parse", "HEAD")

    def merged(self, base, head, message="merge"):
        """GitHub's merge of a pull request, which is on no branch."""
        self.git("checkout", "-q", "--detach", base)
        self.git("merge", "-q", "--no-ff", "-m", message, head)
        return self.git("rev-parse", "HEAD")

    def on_main(self, path="docs/other.md", text="other"):
        """Another change reaches main."""
        self.git("checkout", "-q", "main")
        self.write(path, text)
        self.tip = self.commit("another change")
        return self.tip

    def squash(self):
        self.git("checkout", "-q", "main")
        self.git("merge", "-q", "--squash", self.head)
        self.tip = self.commit()
        self.pulls = [self.pull_request()]
        return self.tip

    def pull_request(self, **changed):
        return {
            "number": 5, "merged_at": "2026-12-26T11:00:00Z", "merge_commit_sha": self.tip, "base": {"ref": "main"},
            "head": {"sha": self.head, "repo": {"full_name": REPOSITORY}}, **changed,
        }

    def add_run(self, id, jobs, conclusion="success", **changed):
        # The scripts' tests end as `check` does. That each job counts by itself has a test of its own.
        self.jobs[id] = [*jobs, *({**job, "name": "script-tests"} for job in jobs if job["name"] == "check")]
        self.runs[id] = {
            "id": id, "head_sha": self.head, "event": "pull_request", "path": ".github/workflows/ci.yml",
            "status": "completed", "conclusion": conclusion, "run_attempt": 1,
            "head_repository": {"full_name": REPOSITORY}, "html_url": f"https://run/{id}", **changed,
        }

    def api(self, *args):
        """What GitHub answers, for exactly the questions that the script asks."""
        endpoint = args[-1].removeprefix(f"repos/{REPOSITORY}/")
        self.asked.append(endpoint)
        if endpoint == "git/ref/heads/main":
            return {"object": {"sha": self.tip}}
        if endpoint == f"actions/workflows/ci.yml/runs?event=pull_request&head_sha={self.head}&per_page=100":
            return {"total_count": len(self.runs), "workflow_runs": copy.deepcopy(list(self.runs.values()))}
        if endpoint.startswith("actions/runs/"):
            self.assertIn("filter=all", endpoint)
            if (id := int(endpoint.split("/")[2])) >= 5000:
                _, hours, conclusion = self.caches[id - 5000]
                times = {"started_at": self.stamp(hours + 0.1), "completed_at": self.stamp(hours - 0.01)}
                return [{"jobs": [{**check(self.base, conclusion), **times}]}]
            return [{"jobs": copy.deepcopy(self.jobs[int(endpoint.split("/")[2])])}]
        if endpoint.startswith("git/commits/"):
            tree, *parents = self.git("show", "-s", "--format=%T %P", endpoint.split("/")[2]).split()
            return {"tree": {"sha": tree}, "parents": [{"sha": parent} for parent in parents]}
        if endpoint == f"commits/{self.git('rev-parse', 'HEAD')}/pulls":
            return copy.deepcopy(self.pulls)
        if endpoint.startswith("actions/caches?ref=refs/heads/main&key=gradle-home&sort=created_at&direction=desc"):
            return {"actions_caches": [
                {"key": self.cache_key.replace("%s", sha), "created_at": self.stamp(hours, ".123456Z")} for sha, hours, _ in self.caches
            ]}
        if endpoint.startswith("actions/workflows/ci.yml/runs?event=push&branch=main&head_sha="):
            sha = endpoint.split("head_sha=")[1].split("&")[0]
            return {"workflow_runs": [{"id": 5000 + i} for i, cache in enumerate(self.caches) if cache[0] == sha]}
        if endpoint.startswith("compare/"):
            changed = self.git("diff", "--name-only", "--no-renames", *endpoint.removeprefix("compare/").split("...")).splitlines()
            return {"files": [{"filename": path} for path in changed]}
        raise AssertionError(endpoint)

    @staticmethod
    def stamp(hours, end="Z"):
        return (NOW - timedelta(hours=hours)).strftime("%Y-%m-%dT%H:%M:%S") + end

    def decide(self, api=None, **environment):
        """The number of the run this one goes by, or why there is none."""
        sha = self.git("rev-parse", "HEAD")
        environment = {
            "GITHUB_EVENT_NAME": self.event_name, "GITHUB_REF": self.ref, "GITHUB_SHA": sha, "GITHUB_REPOSITORY": REPOSITORY,
            "GITHUB_RUN_ID": str(OWN), "GITHUB_RUN_ATTEMPT": "1", **environment,
        }
        try:
            return ci_reuse.earlier_pass(environment, self.event(), self.root, api or self.api, NOW)["id"]
        except ci_reuse.Unclear as problem:
            self.is_broken = problem.is_broken
            return str(problem)

    def assertRuns(self, reason, is_broken=False, **environment):
        self.assertRegex(str(self.decide(**environment)), reason)
        self.assertEqual(self.is_broken, is_broken)


class SharedCases:
    """What holds for a pull request's run and for main's."""

    def test_the_pass_counts(self):
        self.assertEqual(self.decide(), 10)

    def test_a_rerun_tests_everything(self):
        self.assertRuns("asked for this run again", GITHUB_RUN_ATTEMPT="2")
        self.assertEqual(self.asked, [])

    def test_without_an_earlier_run_everything_runs(self):
        self.runs = {}
        self.assertRuns("No earlier run has tested")

    def test_only_a_pass_counts(self):
        for conclusion in ("failure", "cancelled", "timed_out", "neutral", "skipped but not", None):
            with self.subTest(conclusion):
                self.add_run(10, [check(self.merge, conclusion)], "failure")
                self.assertRuns("does not count: its check ended as")

    def test_a_newer_run_that_is_unclear_hides_an_older_pass(self):
        waiting = {"name": "check", "status": "queued", "conclusion": None, "steps": []}
        for jobs, conclusion, changed, reason in (
            ([check(self.merge, "failure")], "failure", {}, "ended as 'failure'"),
            ([check(self.merge, "cancelled")], "cancelled", {}, "ended as 'cancelled'"),
            ([{**skipped(), "conclusion": "cancelled"}], "cancelled", {}, "ended as 'cancelled'"),
            ([], "cancelled", {}, "no job named check"),
            ([waiting], None, {"status": "in_progress"}, "has not ended"),
            ([check(self.merge)], None, {"status": "in_progress"}, "has not ended"),
            ([], None, {"status": "queued"}, "has not ended"),
            ([skipped()], None, {"status": "queued", "run_attempt": 2}, "being run again"),
            ([check(self.merge)], "success", {"run_attempt": 2}, "was run again"),
            ([check(self.merge, "failure"), check(self.merge, attempt=2)], "success", {"run_attempt": 2}, "was run again"),
            ([check(self.merge)], "success", {"head_repository": {"full_name": "x/r"}}, "from a fork"),
            ([check(self.merge)], "success", {"head_repository": None}, "from a fork"),
            ([check(self.merge)], "success", {"event": "workflow_dispatch"}, "not a run of this pull request"),
            ([check(self.merge)], "success", {"path": ".github/workflows/x.yml"}, "not a run of this pull request"),
            ([check(self.merge)], "success", {"head_sha": "a" * 40}, "not a run of this pull request"),
        ):
            with self.subTest(reason):
                self.add_run(11, jobs, conclusion, **changed)
                self.assertRuns(reason)

    def test_runs_that_tested_nothing_are_looked_past(self):
        # One for another label, and an approval that went by run 10.
        self.add_run(11, [{**skipped(), "name": "gate-name"}, skipped()], "skipped")
        self.add_run(12, [{**step("validation"), "steps": [step("Require the checks of run 10")]}, skipped()])
        # One for another label that started together with this one.
        self.add_run(13, [skipped()], None, status="in_progress")
        self.assertEqual(self.decide(), 10)

    def test_too_many_runs_run_everything(self):
        for id in range(11, 32):
            self.add_run(id, [skipped()], "skipped")
        self.assertRuns("too many runs")

    def test_a_renamed_job_is_loud(self):
        self.add_run(10, [{**check(self.merge), "name": "checks"}])
        self.assertRuns("no job named check", is_broken=True)

    def test_a_renamed_step_is_loud(self):
        for name in (f"Tested commit {self.merge}", "Test commit ", f"Test commit {self.merge[:8]}", "Test commit ${{ github.sha }}"):
            with self.subTest(name):
                self.add_run(10, [{**check(self.merge), "steps": [step(name)]}])
                self.assertRuns("does not say which commit", is_broken=True)
        self.add_run(10, [{**check(self.merge), "steps": [step(f"Test commit {self.merge}", "skipped")]}])
        self.assertRuns("does not say which commit", is_broken=True)

    def test_every_job_that_tests_the_content_has_to_pass(self):
        with mock.patch.object(ci_reuse.commit_runs, "CONTENT_JOBS", ("check", "scripts")):
            self.assertRuns("no job named scripts", is_broken=True)
            self.add_run(10, [check(self.merge), {**check(self.merge, "failure"), "name": "scripts"}], "failure")
            self.assertRuns("its scripts ended as 'failure'")
            self.add_run(10, [check(self.merge), {**skipped(), "name": "scripts"}])
            self.assertRuns("its scripts ended as 'skipped'")
            self.add_run(10, [check(self.merge), {**check(self.head), "name": "scripts"}])
            self.assertRuns("different commits", is_broken=True)
            self.add_run(10, [check(self.merge), {**check(self.merge), "name": "scripts"}])
            self.assertEqual(self.decide(), 10)

    def test_a_pass_on_other_files_does_not_count(self):
        self.add_run(10, [check(self.base)])
        self.assertRuns("main has moved|did not test a merge")

    def test_a_checkout_of_another_commit_is_loud(self):
        self.assertRuns("another commit", is_broken=True, GITHUB_SHA=self.base)

    def test_without_an_answer_everything_runs(self):
        self.assertEqual(self.decide(), 10)
        questions = sorted(set(self.asked))
        self.assertGreaterEqual(len(questions), 4)
        for failing in questions:
            def api(*args, failing=failing):
                if args[-1].endswith(failing):
                    raise subprocess.CalledProcessError(1, "gh")
                return self.api(*args)

            with self.subTest(failing), self.assertRaises(subprocess.CalledProcessError):
                self.decide(api)


class PullRequestTest(SharedCases, Case):
    event_name, ref = "pull_request", "refs/pull/5/merge"
    head_repository = {"full_name": REPOSITORY}

    def setUp(self):
        super().setUp()
        self.git("checkout", "-q", "--detach", self.merge)

    def event(self):
        return {"pull_request": {"number": 5, "head": {"sha": self.head, "repo": self.head_repository}, "base": {"ref": "main"}}}

    def test_the_same_merge_made_again_counts(self):
        again = self.merged(self.base, self.head, "made again")
        self.assertNotEqual(again, self.merge)
        self.assertEqual(self.decide(), 10)

    def test_everything_runs_once_main_has_moved(self):
        self.on_main()
        # Before GitHub has made the new merge, and after it.
        self.git("checkout", "-q", "--detach", self.merge)
        self.assertRuns("main has moved since this merge")
        self.merged(self.tip, self.head)
        self.assertRuns("main has moved since https://run/10")

    def test_everything_runs_when_main_moved_without_changing_the_files(self):
        self.on_main(self.path, "feature")
        self.merged(self.tip, self.head)
        self.assertEqual(self.git("rev-parse", "HEAD^{tree}"), self.git("rev-parse", f"{self.merge}^{{tree}}"))
        self.assertRuns("main has moved")

    def test_a_forks_pull_request_runs_everything(self):
        for repository in ({"full_name": "x/r"}, None):
            self.head_repository = repository
            self.assertRuns("from a fork")
        self.assertEqual(self.asked, [])

    def test_what_is_not_the_merge_of_the_last_commit_runs_everything(self):
        self.git("checkout", "-q", "--detach", self.head)
        self.assertRuns("not the merge")


class MainTest(SharedCases, Case):
    event_name, ref = "push", "refs/heads/main"

    def setUp(self):
        super().setUp()
        self.squash()

    def event(self):
        return {}

    def test_a_pass_of_the_branchs_own_files_counts_after_main_moved_and_was_merged_in(self):
        self.git("reset", "-q", "--hard", self.base)
        self.on_main()
        self.git("checkout", "-q", "feature")
        self.git("merge", "-q", "-m", "take main in", "main")
        self.head = self.git("rev-parse", "HEAD")
        self.runs = {}
        self.add_run(10, [check(self.merged(self.tip, self.head))])
        self.squash()
        self.assertEqual(self.decide(), 10)

    def test_everything_runs_if_main_moved_after_the_pass(self):
        self.git("reset", "-q", "--hard", self.base)
        self.on_main()
        self.squash()
        self.assertRuns("tested other files")

    def test_only_the_one_pull_request_that_became_this_commit_counts(self):
        own = self.pull_request()
        for pulls in (
            [], [own, own], [self.pull_request(merge_commit_sha=self.base)], [self.pull_request(merged_at=None)],
            [self.pull_request(base={"ref": "other"})],
        ):
            self.pulls = pulls
            self.assertRuns("No single pull request")
        self.pulls = [self.pull_request(merge_commit_sha=self.base), own]
        self.assertEqual(self.decide(), 10)

    def test_github_may_need_a_moment_to_know_the_pull_request(self):
        answers = [[], [], self.pulls]
        self.assertEqual(self.decide(lambda *args: answers.pop(0) if args[-1].endswith("/pulls") else self.api(*args)), 10)

    def test_a_forks_pull_request_runs_everything(self):
        for repository in ({"full_name": "x/r"}, None):
            self.pulls = [self.pull_request(head={"sha": self.head, "repo": repository})]
            self.assertRuns("from a fork")

    def test_an_old_cache_is_renewed(self):
        self.caches = [(self.base, 13, "success"), (self.head, 30, "success")]
        self.assertRuns("cache is 13 hours old")
        self.caches[0] = (self.base, 11, "success")
        self.assertEqual(self.decide(), 10)

    def test_only_a_passing_check_renews_the_cache(self):
        self.caches = [(self.head, 1, "failure"), (self.base, 13, "success")]
        self.assertRuns("cache is 13 hours old")
        self.caches = [(self.head, 1, "failure"), (self.base, 11, "success")]
        self.assertEqual(self.decide(), 10)
        self.caches = [(self.base, 1, "failure")]
        self.assertRuns("none of main's last runs")
        # One that passed when it was run again wrote no new cache, as there was one for its commit.
        self.caches = [(self.base, 2, "failure"), (self.base, 1, "success")]
        self.cache_key, created = "gradle-home-v2|Linux-X64|check[abc]-%s", self.stamp(2)
        api = lambda *args: (  # noqa: E731
            {"actions_caches": [{"key": self.cache_key.replace("%s", self.base), "created_at": created}]}
            if "caches?" in args[-1] else self.api(*args)
        )
        self.assertRegex(str(self.decide(api)), "none of main's last runs")

    def test_a_cache_that_is_gone_or_renamed_is_loud(self):
        for key in ("gradle-home-v2|Linux-X64|shard[abc]-%s", "gradle-home-v3-check-%s", "gradle-home-v2|Linux-X64|check[abc]-1"):
            self.cache_key = key
            self.assertRuns("no Gradle cache", is_broken=True)
        self.caches = []
        self.assertRuns("no Gradle cache", is_broken=True)

    def test_new_versions_whose_own_run_wrote_no_cache_still_reach_it(self):
        self.git("reset", "-q", "--hard", self.base)
        versions = self.on_main("gradle/libs.versions.toml")
        self.git("checkout", "-q", "--detach", self.head)
        self.runs = {}
        self.add_run(10, [check(self.merged(versions, self.head))])
        self.squash()
        self.assertRuns("gradle/libs.versions.toml has changed since the last one")
        self.caches.insert(0, (versions, 1, "success"))
        self.assertEqual(self.decide(), 10)

    def test_a_comparison_that_github_cuts_short_renews_the_cache(self):
        many = {"files": [{"filename": f"docs/{number}.md"} for number in range(300)]}
        self.assertRegex(str(self.decide(lambda *args: many if "/compare/" in args[-1] else self.api(*args))), "much has changed")

    def test_a_build_file_that_was_moved_away_counts(self):
        moved = {"files": [{"filename": "docs/old.txt", "previous_filename": "app/build.gradle.kts"}]}
        self.assertRegex(str(self.decide(lambda *args: moved if "/compare/" in args[-1] else self.api(*args))), "app/build.gradle.kts")

    def test_other_events_and_branches_run_everything(self):
        for name, ref in (
            ("push", "refs/heads/other"), ("push", "refs/tags/v1.0.0"), ("workflow_dispatch", "refs/heads/main"),
            ("workflow_dispatch", "refs/tags/v1.0.0"), ("merge_group", "refs/heads/main"), ("schedule", "refs/heads/main"),
        ):
            self.assertRuns("Only a pull request's run and main's", GITHUB_EVENT_NAME=name, GITHUB_REF=ref)


class BuildFilesTest(Case):
    event_name, ref, path = "push", "refs/heads/main", "gradle/libs.versions.toml"

    def event(self):
        return {}

    def test_new_versions_reach_the_cache_at_once(self):
        self.squash()
        self.assertRuns("gradle/libs.versions.toml has changed since the last one, so this run renews")

    def test_which_files_those_are(self):
        for path in ("app/build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradle/wrapper/gradle-wrapper.properties", "gradlew"):
            self.assertTrue(ci_reuse.BUILD_FILES.fullmatch(path), path)
        for path in (APP, "docs/gradle.md", "scripts/dev.sh"):
            self.assertFalse(ci_reuse.BUILD_FILES.fullmatch(path), path)
        there = subprocess.run(["git", "ls-files"], cwd=ROOT, capture_output=True, text=True).stdout.splitlines()
        self.assertTrue([path for path in there if ci_reuse.BUILD_FILES.fullmatch(path)])


class DecidingTest(Case):
    ref = "refs/heads/main"

    def event(self):
        return {"pull_request": {"head": {"sha": self.head, "repo": {"full_name": REPOSITORY}}}}

    def test_a_change_to_what_decides_is_always_tested(self):
        for path in sorted(ci_reuse.DECIDING):
            self.assertTrue((ROOT / path).is_file(), path)
            self.git("checkout", "-q", "--detach", self.base)
            self.write(path, "changed")
            self.head = self.commit()
            self.runs = {}
            self.merge = self.merged(self.base, self.head)
            self.add_run(10, [check(self.merge)])
            self.event_name = "pull_request"
            self.assertRuns(f"changes {path}")
            self.git("checkout", "-q", "main")
            self.git("reset", "-q", "--hard", self.base)
            self.squash()
            self.event_name = "push"
            self.assertRuns(f"changes {path}")
            self.tip = self.base


class CommandTest(Case):
    event_name, ref = "pull_request", "refs/pull/5/merge"

    def command(self, api, event='{"pull_request": {"head": {"sha": "%s", "repo": {"full_name": "o/r"}}}}'):
        """The script as CI starts it: its output `source`, and what it prints."""
        self.git("checkout", "-q", "--detach", self.merge)
        with tempfile.TemporaryDirectory() as folder:
            files = {name: Path(folder) / name for name in ("event", "output", "summary")}
            files["event"].write_text(event % self.head if "%s" in event else event)
            environment = {
                "GITHUB_EVENT_NAME": "pull_request", "GITHUB_REF": self.ref, "GITHUB_SHA": self.merge, "GITHUB_REPOSITORY": REPOSITORY,
                "GITHUB_RUN_ID": str(OWN), "GITHUB_RUN_ATTEMPT": "1", "GITHUB_EVENT_PATH": str(files["event"]),
                "GITHUB_OUTPUT": str(files["output"]), "GITHUB_STEP_SUMMARY": str(files["summary"]),
            }
            printed = StringIO()
            with mock.patch.dict(os.environ, environment), mock.patch.object(ci_reuse.commit_runs, "gh_api", api), \
                    mock.patch.object(Path, "cwd", return_value=self.root), \
                    redirect_stdout(printed):
                self.assertEqual(ci_reuse.main(), 0)
            self.assertTrue(files["summary"].read_text())
            return files["output"].read_text(), printed.getvalue()

    def test_it_names_the_run(self):
        output, printed = self.command(self.api)
        self.assertEqual(output, "source=10\n")
        self.assertNotIn("::warning", printed)

    def test_an_expected_reason_is_no_warning(self):
        self.runs = {}
        output, printed = self.command(self.api)
        self.assertEqual(output, "source=\n")
        self.assertNotIn("::warning", printed)

    def test_whatever_goes_wrong_leaves_no_source_and_a_warning(self):
        def refused(*args):
            raise subprocess.CalledProcessError(1, "gh", stderr="HTTP 502")

        for api in (refused, lambda *_: None, lambda *_: [], lambda *_: {"message": "Not Found"}, lambda *_: "text"):
            output, printed = self.command(api)
            self.assertEqual(output, "source=\n")
            self.assertIn("::warning title=", printed)
        output, printed = self.command(self.api, event="not json")
        self.assertEqual(output, "source=\n")
        self.assertIn("::warning title=", printed)

    def test_github_is_asked_again(self):
        failures = [1, 1]

        def api(*args):
            if failures:
                failures.pop()
                raise subprocess.TimeoutExpired("gh", 60)
            return self.api(*args)

        self.assertEqual(self.command(api)[0], "source=10\n")


if __name__ == "__main__":
    unittest.main()
