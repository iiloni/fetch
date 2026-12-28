"""The full end-to-end runs on main (.github/workflows/e2e.yml): whether one is needed, and what it came to.

    e2e-main.py latest [--json]   prints the last result, read from GitHub with `gh`
    e2e-main.py plan              (workflow) what a run is: the full set, chosen tests, or nothing to do
    e2e-main.py times             (workflow) how long each test took in the last full run on main
    e2e-main.py verdict <folder>  (workflow) one verdict of the shards' outcome.json files in <folder>

A full run's verdict is one of:

    passed   every test passed
    flake    some failed, and then passed in every one of their repeats
    failed   a test failed again in its repeats
    unclear  the run broke off, or some of it is missing. It counts as failed

The run is green for the first two. The verdict is in its summary for people, and in the artifact
e2e-verdict for scripts. Which runs count for a commit is scripts/commit-runs.py's to say.

Once a week the full set runs at full size (FULL_SIZE): on a display with all of a phone's pixels, and with Fetch as
slow as a debug build is. Those runs are a line of their own beside the others, here as for the releases.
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
# And two at full size a week.
OVERDUE_AT_FULL_SIZE = timedelta(days=7, hours=6)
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


def is_at_full_size() -> bool:
    return bool(os.environ.get("FULL_SIZE"))


def plan_command():
    def is_needed():
        full_runs = commit_runs.FullRuns(os.environ["GITHUB_REPOSITORY"])
        own = int(os.environ["GITHUB_RUN_ID"])
        # A rerun is in the list with what it came to before.
        runs = [run for run in commit_runs.of_size(full_runs.newest_first(), is_at_full_size()) if run.id < own]
        return commit_runs.is_run_needed(os.environ["GITHUB_SHA"], runs, commit_runs.Commits(ROOT))

    mode, why = plan(dict(os.environ), is_needed)
    print(f"{mode}: {why}")
    append("GITHUB_OUTPUT", f"mode={mode}\n")
    if mode == SKIP:
        append("GITHUB_STEP_SUMMARY", f"### Nothing to test\n\n{why}\n")


# --- times -----------------------------------------------------------------------------------------

# How many of main's last verdicts to look into, as those of runs at full size have none to go by.
VERDICTS_READ = 5


def last_times(repository: str, api, read) -> dict[str, float]:
    """The seconds that each test took in the last of main's full runs, at half size like most runs.

    One that failed or broke off lacks some, which come from the ones before it.
    """
    # A fork can call its branch `main` too.
    page = api(f"repos/{repository}/actions/artifacts?name={ARTIFACT}&per_page=30")
    of_main = [
        artifact["workflow_run"]["id"]
        for artifact in page["artifacts"]
        if not artifact["expired"]
        and artifact["workflow_run"]["head_branch"] == "main"
        and artifact["workflow_run"]["head_repository_id"] == artifact["workflow_run"]["repository_id"]
    ]
    times: dict[str, float] = {}
    for run_id in sorted(of_main, reverse=True)[:VERDICTS_READ]:
        try:
            verdict = read(run_id)
        except (subprocess.SubprocessError, OSError, ValueError) as error:
            print(f"The verdict of run {run_id} could not be read: {said(error)}")
            continue
        if verdict.get("isFullSize"):
            continue
        times = {**verdict.get("times", {}), **times}
        if verdict.get("times") and verdict["result"] == PASSED:
            break
    return times


def said(error: Exception) -> str:
    return str(getattr(error, "stderr", None) or error).strip()


def times_command():
    """The times as the output `times`. Without them the tests are split by their number, so nothing here is an error."""
    try:
        repository = os.environ["GITHUB_REPOSITORY"]
        times = last_times(repository, commit_runs.gh_api, lambda run_id: download_verdict(repository, run_id))
        print(f"The times of {len(times)} tests are known." if times else "No full run on main has left times that can be read.")
    except Exception as error:  # noqa: BLE001 - see above
        times = {}
        print(f"The times of the tests could not be read: {said(error)}")
    append("GITHUB_OUTPUT", f"times={json.dumps(times, separators=(',', ':'))}\n")


# --- verdict ---------------------------------------------------------------------------------------

PASSED = "passed"
FLAKE = "flake"
FAILED = "failed"
UNCLEAR = "unclear"

# What scripts/e2e.py says of each emulator that it lost.
LOSS = ("when", "test", "what", "cause")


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
    lost = []
    for outcome in sorted(outcomes, key=lambda outcome: outcome["shard"]):
        name = f"Shard {outcome['shard'][0]}"
        if not outcome["planned"] and outcome.get("lost"):
            problems.append(f"{name} broke off before its first test.")
        elif not outcome["planned"]:
            problems.append(f"{name} had no test to run.")
        elif outcome["ran"] != outcome["planned"] or not outcome["finished"]:
            problems.append(f"{name} broke off after {outcome['ran']} of its {outcome['planned']} tests.")
        lost += [{"shard": outcome["shard"][0], **{key: loss[key] for key in LOSS}} for loss in outcome.get("lost", [])]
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
    # Whatever the result: the tests went on without them, and nobody else would hear of it.
    return {
        "result": result, "tests": sorted(tests.values(), key=lambda test: test["test"]), "problems": problems, "lostEmulators": lost,
    }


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


def times_of(outcomes: list[dict]) -> dict[str, float]:
    return dict(sorted((test, seconds) for outcome in outcomes for test, seconds in outcome.get("times", {}).items()))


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


def lost_emulators(verdict: dict) -> str:
    """How many there were, or nothing. Older verdicts do not know."""
    many = len(verdict.get("lostEmulators", []))
    return f"lost {many} emulator{'s' if many > 1 else ''}" if many else ""


def as_text(verdict: dict) -> str:
    """The verdict for people, as Markdown."""
    is_full_size = verdict.get("isFullSize", False)
    headline = "; ".join(filter(None, [HEADLINES[verdict["result"]], lost_emulators(verdict)]))
    lines = [f"### End-to-end tests on main{' at full size' if is_full_size else ''}: {headline}", ""]
    lines += [f"Commit {verdict['commit']}, {verdict['finished']}, {verdict['url']}", ""]
    lines += [f"- {problem}" for problem in verdict["problems"]] + ([""] if verdict["problems"] else [])
    if lost := verdict.get("lostEmulators"):
        lines += [f"- Shard {loss['shard']} lost its emulator {loss['when']}: {loss['what']} {loss['cause']}" for loss in lost]
        lines += ["", "The kernel's last messages are in the artifact `e2e-reports-<shard>`, for 7 days.", ""]
    for test in verdict["tests"]:
        lines += [f"**{test['test']}** {told(test)}", "", code(test.get("errorAgain") or test["error"]), ""]
    if verdict["result"] == FAILED and (other := verdict.get("passedAtOtherSize")):
        lines += [
            f"The same app passed at {'half' if is_full_size else 'full'} size ({other}), so begin with what differs: how many pixels "
            "there are for a dp, and that Fetch is slower at full size.",
            "",
        ]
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
    since = merges = other = None
    full = is_at_full_size()
    try:
        commits = commit_runs.Commits(ROOT)
        runs = [run for run in commit_runs.FullRuns(repository).newest_first() if run.id != int(run_id)]
        other = commit_runs.last_pass_of_the_app(sha, commit_runs.of_size(runs, not full), commits)
        if since := commit_runs.last_pass_before(sha, commit_runs.of_size(runs, full), commits):
            merges = merges_between(commits, since.sha, sha)
    except Exception as error:  # noqa: BLE001 - the verdict does not depend on it
        verdict["problems"].append(f"The earlier runs could not be read: {error}")
    verdict = {
        "schemaVersion": 1,
        "result": verdict["result"],
        "commit": sha,
        "run": int(run_id),
        "url": f"https://github.com/{repository}/actions/runs/{run_id}",
        "isFullSize": full,
        "passedAtOtherSize": other and other.url,
        "finished": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "tests": verdict["tests"],
        "problems": verdict["problems"],
        "lostEmulators": verdict["lostEmulators"],
        "since": since and {"commit": since.sha, "run": since.id, "url": since.url},
        "merges": merges,
        "times": times_of(outcomes),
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
    if lost := lost_emulators(verdict):
        print(f"::warning title=The run {lost}::" + "; ".join(loss["when"] for loss in verdict["lostEmulators"]))
    return 0 if verdict["result"] in (PASSED, FLAKE) else 1


# --- latest ----------------------------------------------------------------------------------------


def download_verdict(repository: str, run_id: int) -> dict:
    """What the run said in its artifact, which GitHub keeps for 90 days."""
    with tempfile.TemporaryDirectory() as folder:
        command = ["gh", "run", "download", str(run_id), "-R", repository, "-n", ARTIFACT, "-D", folder]
        subprocess.run(command, capture_output=True, text=True, timeout=120, check=True)
        return json.loads((Path(folder) / VERDICT).read_text())


def read_verdict(repository: str, run_id: int) -> dict | None:
    """The same, or None for a run that has left none."""
    try:
        return download_verdict(repository, run_id)
    except (subprocess.CalledProcessError, OSError, ValueError):
        return None


def latest(runs: list, read, now: datetime, repository: str, commits) -> dict:
    """The last result of [runs], the newest first, with what has happened since, and in `fullSize` the same of the
    weekly ones at full size."""
    usual = latest_of(commit_runs.of_size(runs, False), read, now, OVERDUE, commits)
    weekly = latest_of(commit_runs.of_size(runs, True), read, now, OVERDUE_AT_FULL_SIZE, commits)
    return {
        "repository": repository,
        **usual,
        # Either does. A script that only looks here is not to miss the other.
        "stopsReleases": usual["stopsReleases"] or weekly["stopsReleases"],
        "fullSize": weekly,
    }


def latest_of(runs: list, read, now: datetime, overdue: timedelta, commits) -> dict:
    ended = next((run for run in runs if run.state in ("passed", "failed", "unfinished")), None)
    verdict = None
    if ended:
        verdict = read(ended.id)
        if verdict:
            # For the workflow alone, and a line for each test.
            verdict.pop("times", None)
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
        "verdict": verdict,
        "running": running and running.url,
        "stopsReleases": failure and failure.url,
        "lastScheduled": scheduled and {"started": scheduled.created, "url": scheduled.url, "wasSkipped": scheduled.state == "other"},
        "isOverdue": not started or now - started > overdue,
    }


def latest_as_text(answer: dict) -> str:
    weekly = answer["fullSize"]
    usual = {**answer, "stopsReleases": answer["stopsReleases"] if answer["stopsReleases"] != weekly["stopsReleases"] else None}
    return f"{one_as_text(usual)}\n{one_as_text(weekly, ' at full size')}"


def one_as_text(answer: dict, size: str = "") -> str:
    verdict, scheduled = answer["verdict"], answer["lastScheduled"]
    lines = [as_text(verdict) if verdict else f"No full run on main{size} has ended yet.\n"]
    if answer["running"]:
        lines.append(f"A full run{size} is in progress: {answer['running']}")
    if answer["stopsReleases"]:
        lines.append(f"Nothing can be released until a full run{size} passes after this one: {answer['stopsReleases']}")
    if scheduled and scheduled["wasSkipped"]:
        lines.append(f"The last scheduled run{size} ({scheduled['started']}) had nothing new to test: {scheduled['url']}")
    if answer["isOverdue"]:
        since = f"since {scheduled['started']}" if scheduled else "yet"
        lines.append(f"OVERDUE: there has been no scheduled run{size} {since}. See whether GitHub has turned the schedule off.")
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
    commands.add_parser("times", help="how long each test took on main (workflow)")
    commands.add_parser("verdict", help="what this run came to (workflow)").add_argument("folder", type=Path)
    options = parser.parse_args(arguments)
    if options.command == "plan":
        plan_command()
    elif options.command == "times":
        times_command()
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
