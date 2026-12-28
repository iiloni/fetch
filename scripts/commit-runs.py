"""Which of GitHub's workflow runs count for a commit.

The one place that answers this, for the releases (scripts/release.py), for CI's own reuse of an
earlier pass (scripts/ci-reuse.py) and for the full end-to-end runs on main (scripts/e2e-main.py). It only reads: nothing here starts a run. It has no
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
    | scripts/(ci-reuse\.py | ci-validation\.sh | commit-runs\.py | darkreader-bump\.py | e2e-main\.py | geckoview-bump\.py
        | generate-launcher-icons\.py | release\.(py|sh) | script-tests\.py | ublock-bump\.py | update-public-suffixes\.py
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

# The jobs of ci.yml that test a commit's content. Another one goes here, in the gate's CHECK_RESULTS, and
# needs the step TESTED too; test_ci_validation.py fails until they agree.
CONTENT_JOBS = ("check", "script-tests")
GATE_JOB = "validation"
REQUIRED_CI_JOBS = (*CONTENT_JOBS, GATE_JOB)
# The step in each of them that names the commit it has checked out. A pull request's run is listed under
# the branch's last commit, but tests its merge with main, and only this says which merge. GitHub fills
# the name in from ci.yml, before any code of the commit runs.
TESTED = re.compile(r"Test commit ([0-9a-f]{40})")
# The gate's last step, where an earlier run has tested the content (ci.yml).
REUSED = re.compile(r"Require the checks of run ([1-9]\d*)")
# More than a commit ever has. Whoever looks past these runs everything.
MOST_RUNS = 20


class Unclear(Exception):
    """Why no earlier run stands in for this one. [is_broken] if CI's own names do not fit together, which
    would otherwise go unnoticed, as everything just runs again."""

    def __init__(self, why: str, is_broken: bool = False):
        super().__init__(why)
        self.is_broken = is_broken


def has_passed(result: dict) -> bool:
    return result.get("status") == "completed" and result.get("conclusion") == "success"


def tested_commit(jobs: list[dict]) -> str:
    """The commit that every content job of a run has passed on, at the first attempt."""
    commits = set()
    for name in CONTENT_JOBS:
        found = [job for job in jobs if job.get("name") == name]
        if not found:
            raise Unclear(f"it has no job named {name}", is_broken=True)
        if len(found) > 1:
            raise Unclear(f"its {name} was run again")
        if not has_passed(found[0]):
            raise Unclear(f"its {name} ended as '{found[0].get('conclusion') or 'unknown'}'")
        named = [TESTED.fullmatch(step.get("name") or "") for step in found[0].get("steps") or [] if has_passed(step)]
        named = [match[1] for match in named if match]
        if len(named) != 1:
            raise Unclear(f"its {name} does not say which commit it tested", is_broken=True)
        commits.add(named[0])
    if len(commits) != 1:
        raise Unclear("its jobs tested different commits", is_broken=True)
    return commits.pop()


def newest_test(head: str, repository: str, own: int, api: Callable = gh_api) -> tuple[dict, str]:
    """The newest pull request run that tested a branch's commit [head], and the merge that it passed on.
    Never looks past one that did not pass, or that may still fail."""
    page = api(f"repos/{repository}/actions/workflows/ci.yml/runs?event=pull_request&head_sha={head}&per_page=100")
    runs = sorted((run for run in page["workflow_runs"] if run["id"] != own), key=lambda run: run["id"], reverse=True)
    if page["total_count"] != len(page["workflow_runs"]) or len(runs) > MOST_RUNS:
        raise Unclear(f"{head} has too many runs.")
    for run in runs:
        url = run["html_url"]
        if (run["head_sha"], run["event"], run["path"]) != (head, "pull_request", ".github/workflows/ci.yml"):
            raise Unclear(f"{url} is not a run of this pull request's CI.")
        if (run.get("head_repository") or {}).get("full_name") != repository:
            raise Unclear(f"{url} is from a fork.")
        has_ended, is_first = run["status"] == "completed", run.get("run_attempt") == 1
        if not has_ended and not is_first:
            raise Unclear(f"{url} is being run again.")
        jobs = read_jobs(repository, run["id"], api)
        ended = {name: [job.get("conclusion") for job in jobs if job.get("name") == name] for name in CONTENT_JOBS}
        # A run for another label, or one that reused an earlier pass itself: it tested nothing. That is
        # known before it ends, and one for another label often starts together with the approval's.
        if all(results and set(results) == {"skipped"} for results in ended.values()):
            continue
        if not has_ended:
            raise Unclear(f"{url} has not ended.")
        if not is_first:
            raise Unclear(f"{url} was run again.")
        try:
            return run, tested_commit(jobs)
        except Unclear as problem:
            # One that was cancelled early may lack a job without anything being wrong.
            is_broken = problem.is_broken and run.get("conclusion") == "success"
            raise Unclear(f"{url} does not count: {problem}.", is_broken) from None
    raise Unclear(f"No earlier run has tested {head}.")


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


def has_reused_a_pass(found: list[dict], jobs: Callable[[int], list[dict]]) -> bool:
    """Whether a run on main skipped its content jobs, and passed by the checks of a run that did pass them."""
    if any(job.get("conclusion") != "skipped" for job in found if job.get("name") in CONTENT_JOBS):
        return False
    if not set(CONTENT_JOBS) <= {job.get("name") for job in found}:
        return False
    steps = [step for job in found if job.get("name") == GATE_JOB and has_passed(job) for step in job.get("steps") or []]
    sources = {match[1] for step in steps if has_passed(step) and (match := REUSED.fullmatch(step.get("name") or ""))}
    if len(sources) != 1:
        return False
    try:
        tested_commit(jobs(int(sources.pop())))
        return True
    except (Unclear, subprocess.SubprocessError, OSError, ValueError, KeyError, TypeError) as problem:
        # The release then has CI test its commit itself.
        print(f"The run that main's CI went by does not count: {problem}", flush=True)
        return False


def passed_ci(sha: str, runs: list[dict], jobs: Callable[[int], list[dict]], branch: str = "main") -> str | None:
    for run in matching_runs(sha, runs, branch):
        if not has_passed(run):
            continue
        found = jobs(run["id"])
        if all(any(job.get("name") == name and has_passed(job) for job in found) for name in REQUIRED_CI_JOBS):
            return run["html_url"]
        # Only a push to main ever does that, so no other run gets away with skipped jobs.
        if run["event"] == "push" and has_reused_a_pass(found, jobs):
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
# And how it names a full run at full size, the weekly one or one by hand. All others have a display of half the size
# and a faster Fetch (scripts/e2e.py). Either can find what the other does not, so the two are kept apart: a failure
# of one is only made up for by a pass of the same kind (of_size).
FULL_SIZE_TITLE = "Full size"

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
    is_full_size: bool = False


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
        # Those of main go back nine days, as each costs a request. What is older counts as not tested. Those at full
        # size are a week apart, so they go back further.
        of_main = self.listed(f"branch={self.branch}")
        listed = of_main[:20] + [run for run in of_main[20:] if is_full_size(run)] + self.listed("event=workflow_dispatch")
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
            run["id"], run["head_sha"], run["head_branch"], run["event"], run["created_at"], run["html_url"], state, is_running,
            is_full_size(run),
        )


def is_full_size(run: dict) -> bool:
    return run.get("display_title") == FULL_SIZE_TITLE


def of_size(runs: Iterable[FullRun], full: bool) -> list[FullRun]:
    """The runs at full size, or the others. Everything below is asked about the runs of one size."""
    return [run for run in runs if run.is_full_size == full]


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


def last_pass_of_the_app(sha: str, runs: Iterable[FullRun], commits: Commits) -> FullRun | None:
    """The newest full run that ended and tested the app that [sha] has, if it passed."""
    tested = (run for run in runs if run.state in (PASSED, FAILED) and commits.have_the_same_app(run.sha, sha))
    last = next(tested, None)
    return last if last and last.state == PASSED else None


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
    """Whether [sha] may be released, by the full runs of one size: [requested_after] is the newest run there was when
    this release asked for one of its own. No release waits for the weekly run at full size, only for one that makes up
    for its failure, so at that size this is asked only while there is an [open_failure]."""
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
