"""Whether CI has tested this very content before (.github/workflows/ci.yml), so that it need not again.

    ci-reuse.py   (workflow) prints why, and sets the output `source` to the run that passed, if there is one

Two runs can go by an earlier one, each by one of a pull request from this repository:

- **A pull request's**, above all as `merge on pass` is added: the same merge passed, and main has not moved.
- **Main's**, after a merge: the commit has exactly the files that passed on the pull request, as its last
  commit or as its merge with main. It still tests them if the Gradle cache needs it, which only main writes.

Whatever is unclear means that everything runs. Which run counts is scripts/commit-runs.py's to say. CI
runs main's copy of both, from before the change it tests, so that no change decides about itself.
"""

from __future__ import annotations

import importlib.util
import json
import os
import re
import subprocess
import sys
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Callable

# A change to what decides here is tested in full, also after its merge.
DECIDING = {
    ".github/workflows/ci.yml",
    "scripts/ci-reuse.py",
    "scripts/ci-validation.sh",
    "scripts/commit-runs.py",
}
# What decides which dependencies a build downloads. Until main has built with a new version, every
# pull request downloads it again.
BUILD_FILES = re.compile(r"gradle/.* | gradlew(\.bat)? | gradle\.properties | (.*/)?[^/]+\.gradle(\.kts)?", re.VERBOSE)
# With an older cache, pull requests build again what others have changed since. On the runs of 22 to 26
# December 2026, renewing it more often than this cost more on main than it saved them (docs/ci.md).
OLDEST_CACHE = timedelta(hours=12)
# How setup-gradle names what the job `check` stores.
CACHE = "gradle-home"
CACHE_OF_CHECK = re.compile(r"gradle-home-.*\|check\[.*-([0-9a-f]{40})")
# Entries to look at for one that a passing run wrote, and the files GitHub lists of a comparison at most.
MOST_CACHES = 5
MOST_FILES = 300

TRIES = 3
PAUSE = 5


def script(name: str):
    """Another of the scripts beside this one."""
    sys.dont_write_bytecode = True
    path = Path(__file__).resolve().parent / name
    spec = importlib.util.spec_from_file_location(path.stem.replace("-", "_"), path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


commit_runs = script("commit-runs.py")
Unclear = commit_runs.Unclear


def patient(api: Callable) -> Callable:
    """[api], asked again if it fails."""

    def ask(*args: str) -> object:
        for left in reversed(range(TRIES)):
            try:
                return api(*args)
            except (subprocess.SubprocessError, OSError, ValueError):
                if not left:
                    raise
                time.sleep(PAUSE)

    return ask


class Checkout:
    """The commit this run is to test, in a checkout that has the ones before it."""

    def __init__(self, directory: Path, sha: str):
        self.commits = commit_runs.Commits(directory)
        found, *self.parents = self.read("rev-list", "--parents", "--max-count=1", "HEAD").split()
        self.tree = self.read("rev-parse", "HEAD^{tree}")
        if found != sha:
            raise Unclear("The checkout has another commit than this run is for.", is_broken=True)

    def read(self, *args: str) -> str:
        result = self.commits.git(*args)
        if result.returncode != 0:
            raise Unclear("The checkout cannot be read.", is_broken=True)
        return result.stdout.strip()

    def changes(self) -> list[str]:
        """What the pull request changes in main."""
        found = self.commits.changes(self.parents[0], "HEAD") if self.parents else None
        if found is None:
            raise Unclear("What this commit changes cannot be told.", is_broken=True)
        return found


def of_a_pull_request(event: dict, checkout: Checkout, repository: str, own: int, api: Callable) -> dict:
    pull = event["pull_request"]
    head = pull["head"]["sha"]
    if (pull["head"].get("repo") or {}).get("full_name") != repository:
        raise Unclear("This pull request is from a fork.")
    if len(checkout.parents) != 2 or checkout.parents[1] != head:
        raise Unclear("This is not the merge of the pull request's last commit.")
    if api(f"repos/{repository}/git/ref/heads/main")["object"]["sha"] != checkout.parents[0]:
        raise Unclear("main has moved since this merge was made.")
    run, tested = commit_runs.newest_test(head, repository, own, api)
    commit = api(f"repos/{repository}/git/commits/{tested}")
    if [parent["sha"] for parent in commit["parents"]] != checkout.parents:
        raise Unclear(f"main has moved since {run['html_url']}.")
    if commit["tree"]["sha"] != checkout.tree:
        raise Unclear(f"{run['html_url']} tested other files.")
    return run


def pull_request_of(sha: str, repository: str, api: Callable) -> dict:
    """The pull request that main got [sha] from. GitHub may need a moment to know it."""
    for left in reversed(range(TRIES)):
        pulls = [pull for pull in api(f"repos/{repository}/commits/{sha}/pulls") if pull["merge_commit_sha"] == sha]
        if len(pulls) == 1 and pulls[0]["merged_at"] and pulls[0]["base"]["ref"] == "main":
            return pulls[0]
        if left:
            time.sleep(PAUSE)
    raise Unclear("No single pull request brought this commit.")


def of_main(sha: str, checkout: Checkout, repository: str, own: int, api: Callable, now: datetime) -> dict:
    head = pull_request_of(sha, repository, api)["head"]
    if (head.get("repo") or {}).get("full_name") != repository:
        raise Unclear("The pull request was from a fork.")
    run, tested = commit_runs.newest_test(head["sha"], repository, own, api)
    commit = api(f"repos/{repository}/git/commits/{tested}")
    if len(commit["parents"]) != 2 or commit["parents"][1]["sha"] != head["sha"]:
        raise Unclear(f"{run['html_url']} did not test a merge of the pull request's last commit.")
    if commit["tree"]["sha"] != checkout.tree:
        raise Unclear(f"{run['html_url']} tested other files, as main has moved since.")
    if reason := why_renew_the_cache(sha, repository, api, now):
        raise Unclear(f"{run['html_url']} has passed, but {reason}, so this run renews the Gradle cache.")
    return run


def newest_cache(repository: str, api: Callable) -> tuple[str, datetime] | None:
    """The commit of main that `check` last stored a Gradle cache for, and when. A run that failed stores one
    too, with whatever it had built by then, so only what a passing `check` wrote counts."""
    query = f"ref=refs/heads/main&key={CACHE}&sort=created_at&direction=desc&per_page=100"
    caches = api(f"repos/{repository}/actions/caches?{query}")["actions_caches"]
    found = [(match[1], cache["created_at"][:19]) for cache in caches if (match := CACHE_OF_CHECK.fullmatch(cache["key"]))]
    if not found:
        raise Unclear("main has no Gradle cache that is named as expected, so this run writes one.", is_broken=True)
    for commit, created in found[:MOST_CACHES]:
        runs = api(f"repos/{repository}/actions/workflows/ci.yml/runs?event=push&branch=main&head_sha={commit}&per_page=100")
        for run in runs["workflow_runs"]:
            for job in commit_runs.read_jobs(repository, run["id"], api):
                is_check = job.get("name") == "check" and commit_runs.has_passed(job)
                if is_check and job["started_at"][:19] <= created <= job["completed_at"][:19]:
                    return commit, datetime.fromisoformat(created + "+00:00")
    return None


def why_renew_the_cache(sha: str, repository: str, api: Callable, now: datetime) -> str | None:
    newest = newest_cache(repository, api)
    if not newest:
        return "none of main's last runs that wrote a cache has passed"
    commit, created = newest
    if now - created > OLDEST_CACHE:
        return f"the cache is {int((now - created).total_seconds() // 3600)} hours old"
    # Since the cache, and not only in this commit: the run of the one that changed them may have been cancelled.
    files = api(f"repos/{repository}/compare/{commit}...{sha}")["files"]
    if len(files) >= MOST_FILES:
        return "much has changed since the last one"
    paths = {path for file in files for path in (file["filename"], file.get("previous_filename")) if path}
    built = sorted(path for path in paths if BUILD_FILES.fullmatch(path))
    return f"{built[0]} has changed since the last one" if built else None


def earlier_pass(environment: dict, event: dict, directory: Path, api: Callable, now: datetime) -> dict:
    """The run that has tested what this one is to test, or Unclear."""
    name, sha = environment["GITHUB_EVENT_NAME"], environment["GITHUB_SHA"]
    repository, own = environment["GITHUB_REPOSITORY"], int(environment["GITHUB_RUN_ID"])
    is_mains = name == "push" and environment["GITHUB_REF"] == "refs/heads/main"
    if name != "pull_request" and not is_mains:
        raise Unclear("Only a pull request's run and main's go by an earlier one.")
    if environment["GITHUB_RUN_ATTEMPT"] != "1":
        raise Unclear("Someone asked for this run again.")
    checkout = Checkout(directory, sha)
    if own_rules := sorted(DECIDING & set(checkout.changes())):
        raise Unclear(f"This changes {own_rules[0]}, which decides about this.")
    if is_mains:
        return of_main(sha, checkout, repository, own, api, now)
    return of_a_pull_request(event, checkout, repository, own, api)


def main() -> int:
    source, warning = "", ""
    try:
        event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text(encoding="utf-8"))
        api = patient(commit_runs.gh_api)
        run = earlier_pass(dict(os.environ), event, Path.cwd(), api, datetime.now(timezone.utc))
        source, why = str(int(run["id"])), f"Not tested again: {run['html_url']} has passed on the same files."
    except Unclear as problem:
        why = f"Everything runs. {problem}"
        warning = why if problem.is_broken else ""
    except Exception as error:  # noqa: BLE001 - whatever went wrong, the checks are what is certain
        why = warning = f"Everything runs, as the earlier runs could not be read: {type(error).__name__}: {error}"
    print(why)
    if warning:
        print(f"::warning title=CI could not look for an earlier pass::{' '.join(warning.split())}")
    for variable, text in (("GITHUB_OUTPUT", f"source={source}\n"), ("GITHUB_STEP_SUMMARY", f"{why}\n")):
        if os.environ.get(variable):
            with open(os.environ[variable], "a", encoding="utf-8") as file:
                file.write(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
