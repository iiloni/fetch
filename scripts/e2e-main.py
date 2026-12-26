"""The full end-to-end runs on main (.github/workflows/e2e.yml): whether one is needed, and what it came to.

    e2e-main.py latest [--json]   prints the last result, read from GitHub with `gh`
    e2e-main.py plan              (workflow) what a run is: the full set, chosen tests, or nothing to do
    e2e-main.py verdict <folder>  (workflow) one verdict of the shards' outcome.json files in <folder>

A full run's verdict is one of:

    passed   every test passed
    flake    some failed, and then passed in every one of their repeats
    failed   a test failed again in its repeats
    unclear  the run broke off, or some of it is missing. It counts as failed

The run is green for the first two. The verdict is in its summary for people, and in the artifact
e2e-verdict for scripts. Which runs count for a commit is scripts/commit-runs.py's to say.
"""

from __future__ import annotations

import argparse
import importlib.util
import json
import os
import re
import subprocess
import sys
import tempfile
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ARTIFACT = "e2e-verdict"
VERDICT = "verdict.json"
# Two scheduled runs are 12 hours apart, and GitHub may start one more than an hour late.
OVERDUE = timedelta(hours=15)
MERGES_SHOWN = 50


def script(name: str):
    """Another of the scripts beside this one."""
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location(Path(name).stem.replace("-", "_"), ROOT / "scripts" / name)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


commit_runs = script("commit-runs.py")


def append(variable: str, text: str):
    if os.environ.get(variable):
        with open(os.environ[variable], "a", encoding="utf-8") as file:
            file.write(text)


# --- plan ------------------------------------------------------------------------------------------

FULL = "full"
CHOSEN = "chosen"
SKIP = "skip"


def plan(environment: dict, is_needed) -> tuple[str, str]:
    """What the run is, and why. [is_needed] asks whether a scheduled one has anything to test."""
    is_mains = environment.get("GITHUB_REF") == "refs/heads/main" or environment.get("GITHUB_REF_TYPE") == "tag"
    if environment.get("GITHUB_EVENT_NAME") == "schedule":
        try:
            answer = is_needed()
        except Exception as error:  # noqa: BLE001 - whatever went wrong, the tests are what is certain
            return FULL, f"Running, as the earlier runs could not be read: {error}"
        return (SKIP if answer.what == commit_runs.SKIP else FULL), answer.why + (f" {answer.run.url}" if answer.run else "")
    if is_mains and not environment.get("FILTER") and not environment.get("UPGRADE"):
        return FULL, "Started by hand or for a release."
    return CHOSEN, "Not a full run on main, so it says nothing about main."


def plan_command():
    def is_needed():
        full_runs = commit_runs.FullRuns(os.environ["GITHUB_REPOSITORY"])
        own = int(os.environ["GITHUB_RUN_ID"])
        # A rerun is in the list with what it came to before.
        runs = [run for run in full_runs.newest_first() if run.id < own]
        return commit_runs.is_run_needed(os.environ["GITHUB_SHA"], runs, commit_runs.Commits(ROOT))

    mode, why = plan(dict(os.environ), is_needed)
    print(f"{mode}: {why}")
    append("GITHUB_OUTPUT", f"mode={mode}\n")
    if mode == SKIP:
        append("GITHUB_STEP_SUMMARY", f"### Nothing to test\n\n{why}\n")


# --- verdict ---------------------------------------------------------------------------------------

PASSED = "passed"
FLAKE = "flake"
FAILED = "failed"
UNCLEAR = "unclear"


def judge(outcomes: list[dict], shards_result: str) -> dict:
    """The verdict of the shards' [outcomes], with [shards_result] being what GitHub says of their jobs."""
    problems = []
    counts = {outcome["shard"][1] for outcome in outcomes}
    if len(counts) != 1:
        problems.append("No shard left a result." if not outcomes else "The shards do not belong together.")
    else:
        there = {outcome["shard"][0] for outcome in outcomes}
        problems += [f"Shard {number} left no result." for number in range(1, counts.pop() + 1) if number not in there]
    tests: dict[str, dict] = {}
    for outcome in sorted(outcomes, key=lambda outcome: outcome["shard"]):
        name = f"Shard {outcome['shard'][0]}"
        if not outcome["planned"]:
            problems.append(f"{name} had no test to run.")
        elif outcome["ran"] != outcome["planned"] or not outcome["finished"]:
            problems.append(f"{name} broke off after {outcome['ran']} of its {outcome['planned']} tests.")
        for failed in outcome["failed"]:
            errors = [error for error in failed["repeats"] if error is not None]
            known = tests.setdefault(
                failed["test"], {"test": failed["test"], "error": failed["error"], "repeats": 0, "failedAgain": 0}
            )
            known["repeats"] += len(failed["repeats"])
            known["failedAgain"] += len(errors)
            if errors:
                known["errorAgain"] = errors[0]
            elif not outcome["repeatFailed"] or len(failed["repeats"]) < outcome["repeatFailed"]:
                known["isUndecided"] = True
                asked = outcome["repeatFailed"]
                problems.append(f"{failed['test']} was repeated only {len(failed['repeats'])} of {asked} times.")
    if any(test["failedAgain"] for test in tests.values()):
        result = FAILED
    elif problems:
        result = UNCLEAR
    elif shards_result != "success":
        result = UNCLEAR
        problems.append(f"The shards' jobs ended as '{shards_result or 'unknown'}', though their tests passed.")
    else:
        result = FLAKE if tests else PASSED
    return {"result": result, "tests": sorted(tests.values(), key=lambda test: test["test"]), "problems": problems}


def merges_between(commits, earlier: str, commit: str) -> list[dict] | None:
    """What main took in after [earlier], the newest first, or None if that cannot be told."""
    found = commits.git("log", "--first-parent", "--format=%H%x09%s", f"{earlier}..{commit}", "--")
    if found.returncode != 0:
        return None
    return [dict(zip(("commit", "subject"), line.split("\t", 1))) for line in found.stdout.splitlines()]


def read_outcomes(folder: Path) -> tuple[list[dict], list[str]]:
    outcomes, unreadable = [], []
    for file in sorted(folder.rglob("outcome.json")) if folder.is_dir() else []:
        try:
            outcome = json.loads(file.read_text())
            judge([outcome], "success")
            outcomes.append(outcome)
        except (ValueError, KeyError, TypeError, IndexError) as error:
            unreadable.append(f"{file.relative_to(folder)} cannot be read: {error!r}")
    return outcomes, unreadable


HEADLINES = {
    PASSED: "Passed",
    FLAKE: "Passed, with flaky tests",
    FAILED: "Failed again",
    UNCLEAR: "Unclear: the run did not get to a result",
}


def code(text: str) -> str:
    """[text] as a Markdown block, whatever is in it."""
    fence = "`" * max(3, *(len(run) + 1 for run in re.findall("`+", text) or [""]))
    return f"{fence}text\n{text}\n{fence}"


def told(test: dict) -> str:
    if test["failedAgain"]:
        return f"failed again in {test['failedAgain']} of {test['repeats']} repeats"
    if test.get("isUndecided"):
        return f"not decided, after passing {test['repeats']} repeats"
    return f"flaky: passed all {test['repeats']} repeats"


def as_text(verdict: dict) -> str:
    """The verdict for people, as Markdown."""
    lines = [f"### End-to-end tests on main: {HEADLINES[verdict['result']]}", ""]
    lines += [f"Commit {verdict['commit']}, {verdict['finished']}, {verdict['url']}", ""]
    lines += [f"- {problem}" for problem in verdict["problems"]] + ([""] if verdict["problems"] else [])
    for test in verdict["tests"]:
        lines += [f"**{test['test']}** {told(test)}", "", code(test.get("errorAgain") or test["error"]), ""]
    if verdict["result"] in (FAILED, UNCLEAR):
        since, merges = verdict["since"], verdict["merges"]
        if not since:
            lines.append("No earlier full run that passed is known.")
        elif merges is None:
            lines.append(f"What was merged since the last full run that passed cannot be told: {since['url']}")
        else:
            lines += [f"Merged since the last full run that passed ({since['url']}): {len(merges)}", ""]
            lines += [f"- {merge['commit'][:8]} {merge['subject']}" for merge in merges[:MERGES_SHOWN]]
            if len(merges) > MERGES_SHOWN:
                lines.append(f"- and {len(merges) - MERGES_SHOWN} more")
    return "\n".join(lines).rstrip() + "\n"


def verdict_command(folder: Path) -> int:
    sha, repository, run_id = (os.environ[name] for name in ("GITHUB_SHA", "GITHUB_REPOSITORY", "GITHUB_RUN_ID"))
    outcomes, unreadable = read_outcomes(folder)
    verdict = judge(outcomes, os.environ.get("RESULT", ""))
    verdict["problems"] += unreadable
    if unreadable and verdict["result"] != FAILED:
        verdict["result"] = UNCLEAR
    since = merges = None
    try:
        commits = commit_runs.Commits(ROOT)
        runs = [run for run in commit_runs.FullRuns(repository).newest_first() if run.id != int(run_id)]
        if since := commit_runs.last_pass_before(sha, runs, commits):
            merges = merges_between(commits, since.sha, sha)
    except Exception as error:  # noqa: BLE001 - the verdict does not depend on it
        verdict["problems"].append(f"The earlier runs could not be read: {error}")
    verdict = {
        "schemaVersion": 1,
        "result": verdict["result"],
        "commit": sha,
        "run": int(run_id),
        "url": f"https://github.com/{repository}/actions/runs/{run_id}",
        "finished": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "tests": verdict["tests"],
        "problems": verdict["problems"],
        "since": since and {"commit": since.sha, "run": since.id, "url": since.url},
        "merges": merges,
    }
    Path(VERDICT).write_text(json.dumps(verdict, indent=2) + "\n")
    text = as_text(verdict)
    print(text)
    append("GITHUB_STEP_SUMMARY", text)
    if verdict["result"] != PASSED:
        # Seen on the run's page without opening anything.
        level = "warning" if verdict["result"] == FLAKE else "error"
        names = ", ".join(test["test"].rpartition(".")[2] for test in verdict["tests"]) or "see the summary"
        print(f"::{level} title={HEADLINES[verdict['result']].split(':')[0]}::{names}")
    return 0 if verdict["result"] in (PASSED, FLAKE) else 1


# --- latest ----------------------------------------------------------------------------------------


def read_verdict(repository: str, run_id: int) -> dict | None:
    """What the run said in its artifact, which GitHub keeps for 90 days."""
    with tempfile.TemporaryDirectory() as folder:
        command = ["gh", "run", "download", str(run_id), "-R", repository, "-n", ARTIFACT, "-D", folder]
        if subprocess.run(command, capture_output=True, text=True, timeout=120).returncode != 0:
            return None
        try:
            return json.loads((Path(folder) / VERDICT).read_text())
        except (OSError, ValueError):
            return None


def latest(runs: list, read, now: datetime, repository: str, commits) -> dict:
    """The last result of [runs], the newest first, with what has happened since."""
    ended = next((run for run in runs if run.state in ("passed", "failed", "unfinished")), None)
    verdict = None
    if ended:
        verdict = read(ended.id)
        # The job's own result is what the releases go by, so the artifact may not say otherwise.
        agrees = verdict and (verdict["result"] in (PASSED, FLAKE)) == (ended.state == "passed")
        if not agrees or ended.state == "unfinished":
            verdict = {
                "result": PASSED if ended.state == "passed" else UNCLEAR,
                "commit": ended.sha,
                "run": ended.id,
                "url": ended.url,
                "finished": f"started {ended.created}",
                "tests": [],
                "problems": ["The run was cancelled or did not get to a result." if ended.state == "unfinished"
                             else "The run's own account of it is missing; see its page."],
                "since": None,
                "merges": None,
            }
    running = next((run for run in runs if run.is_running and run.state != "other"), None)
    # What the releases go by. It may be an older run than the last, which was of an older commit.
    failure = commit_runs.open_failure(runs, commits)
    scheduled = next((run for run in runs if run.event == "schedule"), None)
    started = scheduled and datetime.fromisoformat(scheduled.created.replace("Z", "+00:00"))
    return {
        "repository": repository,
        "verdict": verdict,
        "running": running and running.url,
        "stopsReleases": failure and failure.url,
        "lastScheduled": scheduled and {"started": scheduled.created, "url": scheduled.url, "wasSkipped": scheduled.state == "other"},
        "isOverdue": not started or now - started > OVERDUE,
    }


def latest_as_text(answer: dict) -> str:
    verdict, scheduled = answer["verdict"], answer["lastScheduled"]
    lines = [as_text(verdict) if verdict else "No full run on main has ended yet.\n"]
    if answer["running"]:
        lines.append(f"A full run is in progress: {answer['running']}")
    if answer["stopsReleases"]:
        lines.append(f"Nothing can be released until a full run passes after this one: {answer['stopsReleases']}")
    if scheduled and scheduled["wasSkipped"]:
        lines.append(f"The last scheduled run ({scheduled['started']}) had nothing new to test: {scheduled['url']}")
    if answer["isOverdue"]:
        since = f"since {scheduled['started']}" if scheduled else "yet"
        lines.append(f"OVERDUE: there has been no scheduled run {since}. See whether GitHub has turned the schedule off.")
    return "\n".join(lines).rstrip() + "\n"


def latest_command(as_json: bool):
    repository = script("release.py").default_repository(ROOT)
    runs = commit_runs.FullRuns(repository).newest_first()
    commits = commit_runs.Commits(ROOT)
    # A run may be of a commit that this checkout does not have yet.
    commits.git("fetch", "--quiet", "--no-tags", "origin", "main")
    answer = latest(runs, lambda run: read_verdict(repository, run), datetime.now(timezone.utc), repository, commits)
    print(json.dumps(answer, indent=2) if as_json else latest_as_text(answer), end="\n" if as_json else "")


def main(arguments: list[str]) -> int:
    parser = argparse.ArgumentParser(prog="scripts/e2e-main.py", description="The full end-to-end runs on main.")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("latest", help="print the last result").add_argument("--json", action="store_true")
    commands.add_parser("plan", help="what this run is (workflow)")
    commands.add_parser("verdict", help="what this run came to (workflow)").add_argument("folder", type=Path)
    options = parser.parse_args(arguments)
    if options.command == "plan":
        plan_command()
    elif options.command == "verdict":
        return verdict_command(options.folder)
    else:
        latest_command(options.json)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except (subprocess.SubprocessError, OSError, ValueError, KeyError) as error:
        print(getattr(error, "stderr", None) or error, file=sys.stderr)
        sys.exit(3)
