"""Which of GitHub's workflow runs count for a commit.

The one place that answers this, for the releases (scripts/release.py) and for the full
end-to-end runs on main (scripts/e2e-main.py). It only reads: nothing here starts a run. It has no
command of its own; other scripts load it by its path, as they run with `python3 -I`.

Whatever cannot be found out never counts as a pass: an unknown commit, a file nobody has
listed, a run that was cancelled.
"""

from __future__ import annotations

import json
import re
import subprocess
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Iterable

RELEASE_TAG = re.compile(r"v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(-preview)?")


def gh_api(*args: str) -> object:
    result = subprocess.run(["gh", "api", *args], check=True, capture_output=True, text=True, timeout=60)
    return json.loads(result.stdout) if result.stdout.strip() else None


def read_jobs(repository: str, run_id: int, api: Callable = gh_api) -> list[dict]:
    """The jobs of every attempt: a rerun of failed jobs keeps the successful ones of earlier attempts."""
    pages = api("--paginate", "--slurp", f"repos/{repository}/actions/runs/{run_id}/jobs?filter=all&per_page=100")
    return [job for page in pages for job in page["jobs"]]


# --- What a commit's content is ------------------------------------------------------------------

# Files that are neither in the app nor used to build or test it on the emulator. Whatever is not
# listed counts as the app's, so a new file or folder does until someone adds it here.
OUTSIDE_THE_APP = re.compile(
    r"""
    docs/.* | branding/.* | \.claude/.* | [^/]+\.md | LICENSE
    | scripts/tests/.*
    | scripts/(ci-validation\.sh | commit-runs\.py | darkreader-bump\.py | e2e-main\.py | geckoview-bump\.py
        | generate-launcher-icons\.py | release\.(py|sh) | ublock-bump\.py | update-public-suffixes\.py
        | watch-sources\.py | worktree\.sh)
    | \.github/pull_request_template\.md
    | \.github/workflows/(ai-review | ci | darkreader-bump | geckoview-bump | promote-release | release
        | tag-release | ublock-bump)\.yml
    """,
    re.VERBOSE,
)


def is_the_apps(path: str) -> bool:
    return not OUTSIDE_THE_APP.fullmatch(path)


class Commits:
    """What a checkout with its full history says about two commits."""

    def __init__(self, directory: Path | str):
        self.directory = directory
        self.known: dict[tuple, object] = {}

    def git(self, *args: str) -> subprocess.CompletedProcess:
        return subprocess.run(["git", *args], cwd=self.directory, capture_output=True, text=True, timeout=60)

    def changes(self, one: str, other: str) -> list[str] | None:
        """The files that differ between two commits, or None if that cannot be told."""
        key = ("changes", one, other)
        if key not in self.known:
            # Renames as both of their paths, so that a file moved out of the app counts.
            result = self.git("diff", "--name-only", "--no-renames", "-z", one, other, "--")
            self.known[key] = [path for path in result.stdout.split("\0") if path] if result.returncode == 0 else None
        return self.known[key]

    def have_the_same_app(self, one: str, other: str) -> bool:
        changes = self.changes(one, other)
        return changes is not None and not any(map(is_the_apps, changes))

    def contains(self, commit: str, earlier: str) -> bool:
        """Whether [earlier] is [commit] or one before it. False if that cannot be told."""
        key = ("contains", commit, earlier)
        if key not in self.known:
            self.known[key] = self.git("merge-base", "--is-ancestor", earlier, commit).returncode == 0
        return self.known[key]


# --- CI -------------------------------------------------------------------------------------------

REQUIRED_CI_JOBS = ("check", "validation")


def matching_runs(sha: str, runs: list[dict], branch: str = "main") -> list[dict]:
    """CI runs that tested exactly `sha` as a push to `branch` (the default branch) or on
    request, newest first. PR runs never count: they test a merge preview, not the tagged
    commit."""
    return sorted(
        (
            run
            for run in runs
            if run.get("head_sha") == sha
            and run.get("path") == ".github/workflows/ci.yml"
            and (
                (run.get("event") == "push" and run.get("head_branch") == branch)
                or run.get("event") == "workflow_dispatch"
            )
        ),
        key=lambda run: run["id"],
        reverse=True,
    )


def passed_ci(sha: str, runs: list[dict], jobs: Callable[[int], list[dict]], branch: str = "main") -> str | None:
    for run in matching_runs(sha, runs, branch):
        if run.get("status") != "completed" or run.get("conclusion") != "success":
            continue
        found = jobs(run["id"])
        if all(
            any(
                job.get("name") == name and job.get("status") == "completed" and job.get("conclusion") == "success"
                for job in found
            )
            for name in REQUIRED_CI_JOBS
        ):
            return run["html_url"]
    return None


# --- Full end-to-end runs on main ----------------------------------------------------------------

E2E_WORKFLOW = "e2e.yml"
# The job that has the result of a full run on main or on a release tag, and of no other run: one with
# a filter, on a branch or on a pull request ends in a job of another name (e2e.yml). It passes when
# every test did, a flaky one in all of its repeats.
FULL_RUN_JOB = "full set"
# How e2e.yml names a run by hand that is not a full one, which is known from its start.
CHOSEN_TITLE = "Chosen tests: "

PASSED = "passed"
FAILED = "failed"
# Cancelled, or over before the job above could say anything.
UNFINISHED = "unfinished"
RUNNING = "running"
# Not a full run: one of chosen tests, or a scheduled one that had nothing new to test.
OTHER = "other"


@dataclass(frozen=True)
class FullRun:
    id: int
    sha: str
    branch: str
    event: str
    created: str
    url: str
    state: str
    # Also of a failed one, while it is run again.
    is_running: bool = False


def state_of(run: dict, jobs: Callable[[], list[dict]]) -> str:
    """What a run of e2e.yml on main or a release tag came to."""
    is_running = run.get("status") != "completed"
    is_chosen = run.get("event") == "workflow_dispatch" and (run.get("display_title") or "").startswith(CHOSEN_TITLE)
    if is_chosen:
        return OTHER
    if is_running and (run.get("run_attempt") or 1) == 1:
        return RUNNING
    results = [job for job in jobs() if job.get("name") == FULL_RUN_JOB]
    results.sort(key=lambda job: (job.get("run_attempt") or 0, job.get("id") or 0))
    # A failure stands until a later attempt has passed, not only until one begins or is cancelled.
    decided = [job["conclusion"] for job in results if job.get("conclusion") in ("success", "failure")]
    if decided and decided[-1] == "failure":
        return FAILED
    if is_running:
        return RUNNING
    if results:
        # A rerun that was cancelled takes back an earlier pass.
        has_passed = results[-1].get("conclusion") == "success" and run.get("conclusion") != "cancelled"
        return PASSED if has_passed else UNFINISHED
    # Without that job, one that is green had nothing to test. Any other has not come to its end.
    return OTHER if run.get("conclusion") == "success" else UNFINISHED


class FullRuns:
    """The runs of e2e.yml on main and on release tags, which are always commits of main."""

    def __init__(self, repository: str, api: Callable = gh_api, branch: str = "main"):
        self.repository = repository
        self.api = api
        self.branch = branch
        self.states: dict[tuple[int, int], str] = {}

    def listed(self, query: str, count: int = 100) -> list[dict]:
        page = self.api(f"repos/{self.repository}/actions/workflows/{E2E_WORKFLOW}/runs?{query}&per_page={count}")
        return page["workflow_runs"]

    def newest_first(self, sha: str | None = None) -> list[FullRun]:
        """The runs and what they came to, with those of [sha] however old they are."""
        # Those of main go back ten days, as each costs a request. What is older counts as not tested.
        listed = self.listed(f"branch={self.branch}", 20) + self.listed("event=workflow_dispatch")
        if sha:
            listed += self.listed(f"head_sha={sha}")
        # By number: an old run that was rerun still says what it said about its own commit.
        runs = sorted({run["id"]: run for run in listed}.values(), key=lambda run: run["id"], reverse=True)
        return [self.read(run) for run in runs if self.is_mains(run)]

    def is_mains(self, run: dict) -> bool:
        branch = run.get("head_branch") or ""
        return run.get("event") in ("schedule", "workflow_dispatch") and (
            branch == self.branch or RELEASE_TAG.fullmatch(branch) is not None
        )

    def read(self, run: dict) -> FullRun:
        is_running = run.get("status") != "completed"
        key = (run["id"], run.get("run_attempt") or 1)
        state = None if is_running else self.states.get(key)
        if state is None:
            state = state_of(run, lambda: read_jobs(self.repository, run["id"], self.api))
            if not is_running:
                self.states[key] = state
        return FullRun(
            run["id"], run["head_sha"], run["head_branch"], run["event"], run["created_at"], run["html_url"], state, is_running
        )


def open_failure(runs: Iterable[FullRun], commits: Commits) -> FullRun | None:
    """The newest failed run that no later one has made up for, by passing on its commit or one after it."""
    passes = []
    for run in runs:
        if run.state == PASSED:
            passes.append(run)
        elif run.state == FAILED and not any(commits.contains(passed.sha, run.sha) for passed in passes):
            return run
    return None


def last_pass_before(sha: str, runs: Iterable[FullRun], commits: Commits) -> FullRun | None:
    """The newest full run that passed on [sha] or a commit before it."""
    return next((run for run in runs if run.state == PASSED and commits.contains(sha, run.sha)), None)


@dataclass(frozen=True)
class Answer:
    what: str
    why: str
    run: FullRun | None = None


SKIP = "skip"
RUN = "run"


def is_run_needed(sha: str, runs: list[FullRun], commits: Commits) -> Answer:
    """Whether a scheduled run has anything to test on [sha]: SKIP only if the last one that ended passed on the
    same app."""
    if failure := open_failure(runs, commits):
        return Answer(RUN, "The last full run failed, and none has passed since.", failure)
    last = next((run for run in runs if run.state in (PASSED, FAILED, UNFINISHED)), None)
    if not last:
        return Answer(RUN, "There is no earlier full run.")
    if last.state != PASSED:
        return Answer(RUN, "The last full run did not finish.", last)
    changes = commits.changes(last.sha, sha)
    if changes is None:
        return Answer(RUN, "What changed since the last full run cannot be told.", last)
    if of_the_app := [path for path in changes if is_the_apps(path)]:
        return Answer(RUN, f"Changed since the last full run: {of_the_app[0]} and {len(of_the_app) - 1} more.", last)
    return Answer(SKIP, "Nothing in the app or its tests has changed since the last full run, which passed.", last)


RELEASE = "release"
WAIT = "wait"
REQUEST = "request"
REFUSE = "refuse"


def may_release(sha: str, runs: list[FullRun], commits: Commits, requested_after: int | None = None) -> Answer:
    """Whether [sha] may be released, by the full runs: [requested_after] is the newest run there was when this
    release asked for one of its own."""
    failure = open_failure(runs, commits)
    if failure and failure.is_running:
        return Answer(WAIT, "The last full end-to-end run on main failed, and is being run again.", failure)
    if failure and (commits.have_the_same_app(failure.sha, sha) or not commits.contains(sha, failure.sha)):
        # Also for an older commit that passed: main is broken, and what is found there may be in it too.
        return Answer(REFUSE, "The last full end-to-end run on main failed, and this commit does not change that.", failure)
    if requested_after is not None:
        own = [run for run in runs if run.id > requested_after and run.sha == sha and run.state != OTHER]
        if own and not any(run.state in (RUNNING, PASSED) for run in own):
            return Answer(REFUSE, "The full end-to-end run of this commit did not pass.", own[0])
    # An older pass says nothing about a commit that comes after a failure.
    covering = [run for run in runs if (not failure or run.id > failure.id) and commits.have_the_same_app(run.sha, sha)]
    last = next((run for run in covering if run.state in (PASSED, FAILED)), None)
    if last and last.state == PASSED:
        return Answer(RELEASE, "A full end-to-end run has passed.", last)
    if running := next((run for run in covering if run.state == RUNNING), None):
        return Answer(WAIT, "A full end-to-end run is in progress.", running)
    if last:
        return Answer(REFUSE, "The last full end-to-end run of this commit failed.", last)
    if requested_after is not None:
        return Answer(WAIT, "The full end-to-end run has been requested.")
    return Answer(REQUEST, "No full end-to-end run has tested this commit.")
