"""Runs the scripts' own tests (scripts/tests), and says when CI can leave out the slow ones.

    script-tests.py run [quick | slow | name]...   runs the test files named, or all (`dev.sh script-tests`)
    script-tests.py plan                           (workflow) sets the output `slow` to false if nothing they read
                                                   has changed since a commit of main that passed
    script-tests.py hide                           (workflow) makes the files that they are said not to read unreadable

Nearly all the time goes to the few files in SLOW, which start the scripts over and over in made-up checkouts. The
others take seconds together and read much of the repository, so they always run.

Whatever is unclear runs everything: a path nobody has listed, no answer from GitHub, a base that has not passed.
CI plans with main's copy of this script, from before the change it tests, so that no change decides about itself.
"""

from __future__ import annotations

import argparse
import importlib.util
import os
import re
import shutil
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Callable

ROOT = Path(__file__).resolve().parents[1]
TESTS = ROOT / "scripts" / "tests"

# The slowest first, so that the last one to end began early.
SLOW = (
    "test_dev_e2e.py",
    "test_dev_emulator_turns.py",
    "test_dev_build_first.py",
    "test_dev_turns.py",
    "test_dev_android.py",
)
# What those do not read. Before CI runs them, `hide` takes away these very files, so a test that opens one fails,
# unless what it runs carries on without the file. Anything else counts as read, so a new file or folder does until someone adds it here. Never add
# what decides or runs this: ci.yml, this script and those that it loads.
UNREAD = re.compile(
    r"""
    (app | branding | core | docs | gradle | linkapps | \.claude | THIRD_PARTY_LICENSES)/.*
    | \.github/pull_request_template\.md
    | \.github/workflows/(ai-review | darkreader-bump | e2e | geckoview-bump | promote-release | release | tag-release
        | ublock-bump)\.yml
    | [^/]+\.(md | gradle\.kts) | gradle\.properties | gradlew(\.bat)? | LICENSE | \.editorconfig
    | scripts/(ci-validation\.sh | darkreader-bump\.py | e2e-main\.py | geckoview-bump\.py | generate-launcher-icons\.py
        | release\.(py|sh) | update-public-suffixes\.py | worktree\.sh)
    | scripts/tests/([^/]+\.mjs | test_(?!dev_)[^/]+\.py | test_dev_console\.py)
    """,
    re.VERBOSE,
)
# They mostly wait for the processes they start.
AT_ONCE = 4


def script(name: str):
    """Another of the scripts beside this one."""
    sys.dont_write_bytecode = True
    path = Path(__file__).resolve().parent / name
    spec = importlib.util.spec_from_file_location(path.stem.replace("-", "_"), path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


# --- run ------------------------------------------------------------------------------------------


def chosen(names: list[str], directory: Path = TESTS) -> list[str]:
    """The test files that [names] stand for, the slow ones first."""
    there = {path.name for path in directory.glob("test_*.py")}
    if missing := set(SLOW) - there:
        raise SystemExit(f"{sorted(missing)[0]} is in SLOW (scripts/script-tests.py), but does not exist.")
    ordered = [*SLOW, *sorted(there - set(SLOW))]
    found = set() if names else there
    for name in names:
        matching = {"slow": set(SLOW), "quick": there - set(SLOW)}.get(name) or {file for file in there if name in file}
        if not matching:
            raise SystemExit(f"No test file in scripts/tests has '{name}' in its name.")
        found |= matching
    return [file for file in ordered if file in found]


def run(names: list[str]) -> int:
    def one(file: str) -> bool:
        began = time.monotonic()
        command = [sys.executable, "-I", "-m", "unittest", "discover", "-q", "-s", str(TESTS), "-p", file]
        result = subprocess.run(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        has_passed = result.returncode == 0
        text = result.stdout.decode(errors="replace").strip()
        # One write, so that the files' output does not mix.
        what = f"{file}: {'passed' if has_passed else 'FAILED'} in {time.monotonic() - began:.0f} s"
        print(f"{what}, {text.splitlines()[-1]}" if has_passed and text else f"{what}\n{text}", flush=True)
        return has_passed

    files = chosen(names)
    with ThreadPoolExecutor(AT_ONCE) as pool:
        results = list(pool.map(one, files))
    if failed := [file for file, has_passed in zip(files, results) if not has_passed]:
        print(f"Failed: {', '.join(failed)}", flush=True)
    return 1 if failed else 0


# --- plan -----------------------------------------------------------------------------------------


def why_run(environment: dict, directory: Path, ci_reuse, api: Callable) -> str | None:
    """Why the slow tests have to run, or None if they need not."""
    commit_runs = ci_reuse.commit_runs
    if environment["GITHUB_EVENT_NAME"] != "pull_request":
        return "Only a pull request's run may leave them out."
    if environment["GITHUB_RUN_ATTEMPT"] != "1":
        return "Someone asked for this run again."
    checkout = ci_reuse.Checkout(directory, environment["GITHUB_SHA"])
    if len(checkout.parents) != 2:
        return "This is not a merge with main."
    if read := [path for path in checkout.changes() if not UNREAD.fullmatch(path)]:
        return f"This changes {read[0]}" + (f" and {len(read) - 1} more that they may read." if read[1:] else ", which they may read.")
    # Main goes by this run's result once it is merged, so what is left out here must have passed there.
    base, repository = checkout.parents[0], environment["GITHUB_REPOSITORY"]
    found = api(f"repos/{repository}/actions/workflows/ci.yml/runs?head_sha={base}&per_page=100")["workflow_runs"]
    if not commit_runs.passed_ci(base, found, lambda run_id: commit_runs.read_jobs(repository, run_id, api)):
        return f"main's CI has not passed on {base}, which this is merged with."
    return None


def plan() -> int:
    warning = ""
    try:
        ci_reuse = script("ci-reuse.py")
        reason = why_run(dict(os.environ), Path.cwd(), ci_reuse, ci_reuse.patient(ci_reuse.commit_runs.gh_api))
    except Exception as error:  # noqa: BLE001 - whatever went wrong, running them is what is certain
        reason = warning = f"What changed could not be told: {type(error).__name__}: {error}"
    text = f"The slow script tests run. {reason}" if reason else "Nothing that the slow script tests read has changed, so they are left out."
    print(text)
    if warning:
        print(f"::warning title=CI could not plan the script tests::{' '.join(warning.split())}")
    for variable, line in (("GITHUB_OUTPUT", f"slow={'true' if reason else 'false'}\n"), ("GITHUB_STEP_SUMMARY", f"{text}\n")):
        if os.environ.get(variable):
            with open(os.environ[variable], "a", encoding="utf-8") as file:
                file.write(line)
    return 0


# --- hide -----------------------------------------------------------------------------------------


def hide(directory: Path) -> int:
    """Makes every file that UNREAD lists unreadable in [directory], and the folders with nothing else in them."""
    listed = subprocess.run(["git", "ls-files", "-z"], cwd=directory, check=True, capture_output=True, text=True).stdout
    files = [path for path in listed.split("\0") if path]
    unread = [path for path in files if UNREAD.fullmatch(path)]
    read_folders = {path.split("/")[0] for path in files if path not in set(unread)}
    folders = {path.split("/")[0] for path in unread if "/" in path} - read_folders
    for path in unread:
        if not (directory / path).is_symlink():
            (directory / path).chmod(0)
    for folder in folders:
        (directory / folder).chmod(0)
    # Python would import a hidden script from what the quick tests left here, without opening it.
    for cache in list((directory / "scripts").rglob("__pycache__")):
        shutil.rmtree(cache)
    for path in unread:
        try:
            (directory / path).open("rb").close()
        except OSError:
            continue
        raise SystemExit(f"{path} can still be read. Do not run this as root.")
    print(f"The slow script tests cannot read {len(unread)} of {len(files)} files. If one now fails for that, take the path")
    print("out of UNREAD in scripts/script-tests.py, or move the test to a quick file.")
    return 0


def main(arguments: list[str]) -> int:
    parser = argparse.ArgumentParser(description="The scripts' own tests.")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("run").add_argument("names", nargs="*", metavar="quick | slow | name")
    commands.add_parser("plan")
    commands.add_parser("hide")
    options = parser.parse_args(arguments)
    if options.command == "run":
        return run(options.names)
    if options.command == "plan":
        return plan()
    if os.environ.get("GITHUB_ACTIONS") != "true":
        raise SystemExit("hide is for a checkout on GitHub: it takes away the permission to read most files.")
    return hide(Path.cwd())


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
