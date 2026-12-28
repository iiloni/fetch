#!/usr/bin/env python3
"""Fetch's release helper: versions, tags, changelogs, the CI gate and APK packaging.

The release workflows (.github/workflows/{tag-release,promote-release,release}.yml) run it with
the runner's Python 3 and nothing else installed; docs/releases.md describes the pipeline and the
asset contract the self-updater and Obtainium consume. Local use goes through
./scripts/release.sh, which never fetches or pushes.

    release.py tag <stable|preview> <major|minor|patch> [--dry-run]
    release.py tag stable promote [vX.Y.Z-preview] [--dry-run]
    release.py changelog [vX.Y.Z[-preview]] [--channel stable|preview] [--json] [--repo owner/name]
    release.py metadata [tag]                  (workflow: GITHUB_REPOSITORY, GITHUB_RUN_NUMBER)
    release.py promotion <tag> <releases.json>
    release.py wait-for-ci                     (workflow: GITHUB_REPOSITORY, GITHUB_SHA, GITHUB_REF_NAME)
    release.py wait-for-e2e                    (workflow: as wait-for-ci, in a checkout with all history)
    release.py require-tag                     (workflow: GITHUB_REPOSITORY, GITHUB_SHA, RELEASE_TAG)
    release.py package --channel C --version V --version-code N --apk-dir D --out D
                       --build-tools D --cert-sha256 HEX
"""

from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import os
import re
import shutil
import subprocess
import sys
import time
import zipfile
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Iterable

APP_NAME = "Fetch"
ASSET_PREFIX = "fetch"
# ADR 0005: 1,200,000,000 plus the Release workflow's run number (1 to 99,999,999), so Fetch's
# codes are 1,200,000,001 to 1,299,999,999, apart from Bounce's 1,100,000,000 range.
VERSION_CODE_BASE = 1_200_000_000
MAX_RELEASE_RUN_NUMBER = 99_999_999
APPLICATION_IDS = {"stable": "org.iloni.fetch", "preview": "org.iloni.fetch.preview"}
GRADLE_TASKS = {"stable": "assembleStableRelease", "preview": "assemblePreviewRelease"}
# The ABIs GeckoView ships and app/build.gradle.kts packages: the arm64-v8a split carries one,
# the universal APK all. Each packaged ABI must carry the engine itself.
GECKO_ABIS = ("arm64-v8a", "x86_64", "armeabi-v7a")
ENGINE_LIBRARY = "libxul.so"
APK_ABIS = {"arm64-v8a": {"arm64-v8a"}, "universal": set(GECKO_ABIS)}
MANIFEST_NAME = f"{ASSET_PREFIX}-release.json"
MANIFEST_SCHEMA_VERSION = 1
# Run conclusions that neither prove nor disprove a commit; failure, timed_out and the rest do.
UNDECIDED_CONCLUSIONS = ("success", "cancelled", "skipped")
BOT_NAME = "github-actions[bot]"
BOT_EMAIL = "41898282+github-actions[bot]@users.noreply.github.com"

TAG_PATTERN = re.compile(r"v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(-preview)?")
REPOSITORY_PATTERN = re.compile(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
SHA_PATTERN = re.compile(r"[0-9a-f]{40}")
BRANCH_PATTERN = re.compile(r"[A-Za-z0-9._/-]{1,255}")


def script(name: str):
    """Another of the scripts beside this one."""
    sys.dont_write_bytecode = True
    path = Path(__file__).resolve().parent / name
    spec = importlib.util.spec_from_file_location(path.stem.replace("-", "_"), path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


# Says which run counts for a commit. Here is only the waiting for one.
commit_runs = script("commit-runs.py")
gh_api, matching_runs, passed_ci = commit_runs.gh_api, commit_runs.matching_runs, commit_runs.passed_ci


class ReleaseError(Exception):
    """A release input or state that must stop the workflow, with a message for its log."""


# --- versions and tags ------------------------------------------------------------------------


@dataclass(frozen=True)
class ReleaseTag:
    tag: str
    version: str
    channel: str
    parts: tuple[int, int, int]


def parse_release_tag(tag: object) -> ReleaseTag:
    if not isinstance(tag, str) or len(tag) > 128 or not TAG_PATTERN.fullmatch(tag):
        raise ReleaseError("Use vMAJOR.MINOR.PATCH or vMAJOR.MINOR.PATCH-preview.")
    match = TAG_PATTERN.fullmatch(tag)
    parts = (int(match[1]), int(match[2]), int(match[3]))
    return ReleaseTag(tag, tag[1:], "preview" if match[4] else "stable", parts)


def is_release_tag(tag: str) -> bool:
    try:
        parse_release_tag(tag)
    except ReleaseError:
        return False
    return True


def release_sort_key(tag: str) -> tuple[tuple[int, int, int], int]:
    """Orders versions numerically; a stable release comes after its own preview."""
    release = parse_release_tag(tag)
    return release.parts, 1 if release.channel == "stable" else 0


def compare_release_tags(left: str, right: str) -> int:
    a, b = release_sort_key(left), release_sort_key(right)
    return (a > b) - (a < b)


def release_tags(tags: Iterable[str]) -> list[str]:
    """The release tags among `tags`, lowest version first; others are passed over."""
    return sorted((tag for tag in tags if is_release_tag(tag)), key=release_sort_key)


def next_release_tag(tags: Iterable[str], channel: str, bump: str) -> tuple[str, str]:
    if channel not in APPLICATION_IDS:
        raise ReleaseError("Channel must be stable or preview.")
    if bump not in ("major", "minor", "patch"):
        raise ReleaseError("Version bump must be major, minor or patch.")
    base = (release_tags(tags) or ["v0.0.0"])[-1]
    parts = list(parse_release_tag(base).parts)
    index = ("major", "minor", "patch").index(bump)
    parts[index] += 1
    parts[index + 1 :] = [0] * (2 - index)
    tag = "v" + ".".join(map(str, parts)) + ("-preview" if channel == "preview" else "")
    parse_release_tag(tag)
    return tag, base


def promote_preview_tag(tag: str) -> str:
    release = parse_release_tag(tag)
    if release.channel != "preview":
        raise ReleaseError("Promotion requires a preview tag.")
    return tag.removesuffix("-preview")


def should_promote(tag: str, releases: object) -> bool:
    """Whether a release of `tag` becomes its channel's newest. Fails if it is published."""
    channel = parse_release_tag(tag).channel
    if not isinstance(releases, list):
        raise ReleaseError("Expected a list of releases.")
    promote = True
    for release in releases:
        if not isinstance(release, dict) or not isinstance(release.get("tagName"), str):
            raise ReleaseError("Each release needs a tagName and isDraft.")
        if not isinstance(release.get("isDraft"), bool):
            raise ReleaseError("Each release needs a tagName and isDraft.")
        name = release["tagName"]
        if release["isDraft"]:
            continue
        if name == tag:
            raise ReleaseError(f"Release {tag} is already published; create a new tag.")
        if not is_release_tag(name):
            continue
        if parse_release_tag(name).channel == channel and compare_release_tags(tag, name) < 0:
            promote = False
    return promote


def release_metadata(tag: object, repository: object, run_number: object) -> dict:
    """The release job's outputs. None of them may contain a signing secret's value, which
    GitHub would drop from a job output, so the application ID and asset names stay out."""
    release = parse_release_tag(tag)
    if not isinstance(repository, str) or not REPOSITORY_PATTERN.fullmatch(repository):
        raise ReleaseError("GITHUB_REPOSITORY must be owner/name.")
    if not isinstance(run_number, str) or not re.fullmatch(r"[1-9]\d*", run_number):
        raise ReleaseError("GITHUB_RUN_NUMBER must be a positive integer.")
    run = int(run_number)
    if run > MAX_RELEASE_RUN_NUMBER:
        raise ReleaseError(
            f"Run number {run} is past {MAX_RELEASE_RUN_NUMBER}; Fetch's version codes need a new base."
        )
    return {
        "tag": release.tag,
        "version": release.version,
        "channel": release.channel,
        "prerelease": release.channel == "preview",
        "flavor": release.channel,
        "gradle_task": GRADLE_TASKS[release.channel],
        "version_code": VERSION_CODE_BASE + run,
    }


def apk_asset_name(version: str, abi: str) -> str:
    """The published APK name, e.g. fetch-0.2.0-preview-arm64-v8a.apk."""
    if abi not in APK_ABIS:
        raise ReleaseError(f"Unknown APK ABI: {abi}")
    return f"{ASSET_PREFIX}-{version}-{abi}.apk"


# --- git ----------------------------------------------------------------------------------------


def git(cwd: Path | str, *args: str) -> str:
    return subprocess.run(
        ["git", *args], cwd=cwd, check=True, capture_output=True, text=True
    ).stdout.strip()


def tag_exists(cwd: Path | str, tag: str) -> bool:
    result = subprocess.run(
        ["git", "show-ref", "--verify", "--quiet", f"refs/tags/{tag}"],
        cwd=cwd,
        capture_output=True,
        text=True,
    )
    if result.returncode in (0, 1):
        return result.returncode == 0
    raise ReleaseError(result.stderr.strip() or "Could not inspect Git tags.")


def write_outputs(values: dict) -> None:
    def text(value: object) -> str:
        return str(value).lower() if isinstance(value, bool) else str(value)

    lines = "".join(f"{key}={text(value)}\n" for key, value in values.items())
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            output.write(lines)
    print(json.dumps(values, indent=2))


def append_summary(text: str) -> None:
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            summary.write(text)


def create_tag(cwd: Path, channel: str, operation: str, preview: str | None, dry_run: bool) -> str:
    """Creates the next annotated tag locally, never pushing. Returns the tag."""
    if channel not in APPLICATION_IDS:
        raise ReleaseError("Channel must be stable or preview.")
    head = git(cwd, "rev-parse", "--verify", "HEAD^{commit}")
    commit = head
    if operation == "promote":
        if channel != "stable":
            raise ReleaseError("Use stable promote to promote a preview release.")
        if preview is None:
            candidates = [
                tag
                for tag in git(cwd, "tag", "--points-at", head).splitlines()
                if is_release_tag(tag) and parse_release_tag(tag).channel == "preview"
            ]
            if not candidates:
                raise ReleaseError(
                    "HEAD has no preview tag. Pass an existing preview tag to stable promote."
                )
            preview = release_tags(candidates)[-1]
        tag = promote_preview_tag(preview)
        if not tag_exists(cwd, preview):
            raise ReleaseError(f"Preview tag {preview} does not exist locally.")
        commit = git(cwd, "rev-parse", "--verify", f"refs/tags/{preview}^{{commit}}")
        base = preview
    else:
        if preview is not None:
            raise ReleaseError("Only stable promote takes a preview tag.")
        if not dry_run and git(cwd, "status", "--porcelain"):
            raise ReleaseError(
                "Commit or stash changes before tagging HEAD. Use --dry-run to inspect the version."
            )
        tag, base = next_release_tag(git(cwd, "tag", "--merged", head).splitlines(), channel, operation)
    if tag_exists(cwd, tag):
        raise ReleaseError(f"Tag {tag} already exists; it will not be overwritten.")
    if dry_run:
        print(f"Would create {tag} at {commit} (base {base}). No tag was created.")
    else:
        git(cwd, "tag", "--annotate", "--message", f"{APP_NAME} {tag[1:]}", tag, commit)
        if os.environ.get("GITHUB_OUTPUT"):
            with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
                output.write(f"tag={tag}\n")
        print(f"Created {tag} at {commit} (base {base}).")
    print(f"Push explicitly when ready:\n  git push origin {tag}")
    return tag


# --- changelog ----------------------------------------------------------------------------------

SECTIONS = (
    ("breaking", "Breaking changes"),
    ("features", "Features"),
    ("fixes", "Fixes"),
    ("performance", "Performance"),
    ("other", "Other changes"),
)
SECTION_BY_TYPE = {"feat": "features", "fix": "fixes", "perf": "performance"}
CONVENTIONAL_SUBJECT = re.compile(
    r"(?P<type>[A-Za-z]+)(?:\((?P<scope>[^()]+)\))?(?P<bang>!)?: (?P<description>\S.*)"
)
PR_SUFFIX = re.compile(r"\s+\(#(\d+)\)$")
# The footer runs to the next blank line or trailer.
BREAKING_FOOTER = re.compile(r"^BREAKING[ -]CHANGE:[ \t]*(.*(?:\n(?![\w-]+: )[^\n]+)*)", re.M)


def parse_commit(commit: dict, repository: str) -> dict:
    subject = commit["subject"]
    pr = PR_SUFFIX.search(subject)
    title = subject[: pr.start()] if pr else subject
    conventional = CONVENTIONAL_SUBJECT.fullmatch(title)
    footer = BREAKING_FOOTER.search(commit.get("body", ""))
    github = f"https://github.com/{repository}"
    return {
        "commit": commit["commit"],
        "date": commit["date"],
        "subject": subject,
        "type": conventional["type"].lower() if conventional else None,
        "scope": conventional["scope"] if conventional else None,
        "description": conventional["description"] if conventional else title,
        "breaking": bool((conventional and conventional["bang"]) or footer),
        "breakingNote": (" ".join(footer[1].split()) or None) if footer else None,
        "pr": int(pr[1]) if pr else None,
        "url": f"{github}/pull/{pr[1]}" if pr else f"{github}/commit/{commit['commit']}",
    }


def release_range(target: dict, reachable: list[dict]) -> dict:
    """The tags a release counts from. A preview counts from the highest lower tag of either
    channel; a stable release from the highest lower stable tag, so it folds in the previews
    between. `target["tag"]` is None for unreleased commits on HEAD."""
    tag, channel = target["tag"], target["channel"]
    lower = [
        name
        for name in release_tags(item["name"] for item in reachable)
        if tag is None or compare_release_tags(name, tag) < 0
    ]

    def is_preview(name: str) -> bool:
        return parse_release_tag(name).channel == "preview"

    candidates = lower if channel == "preview" else [name for name in lower if not is_preview(name)]
    previous = candidates[-1] if candidates else None
    previews = (
        [
            name
            for name in lower
            if is_preview(name) and (previous is None or compare_release_tags(name, previous) > 0)
        ]
        if channel == "stable"
        else []
    )
    promoted = next(
        (
            name
            for name in previews
            if name == f"{tag}-preview"
            and any(o["name"] == name and o["commit"] == target["commit"] for o in reachable)
        ),
        None,
    )
    return {"previous": previous, "previews": previews, "promotedFrom": promoted}


def build_release(repository: str, target: dict, reachable: list[dict], commits: Callable) -> dict:
    span = release_range(target, reachable)
    entries = [parse_commit(commit, repository) for commit in commits(span["previous"])]
    github = f"https://github.com/{repository}"
    head = target["tag"] or target["commit"]
    compare = (
        f"{github}/compare/{span['previous']}...{head}" if span["previous"] else f"{github}/commits/{head}"
    )

    def section_of(entry: dict) -> str:
        return "breaking" if entry["breaking"] else SECTION_BY_TYPE.get(entry["type"] or "", "other")

    return {
        "tag": target["tag"],
        "version": target["tag"][1:] if target["tag"] else None,
        "channel": target["channel"],
        "date": target.get("date"),
        "commit": target["commit"],
        **span,
        "urls": {
            "release": f"{github}/releases/tag/{target['tag']}" if target["tag"] else None,
            "compare": compare,
        },
        "breaking": any(entry["breaking"] for entry in entries),
        "sections": [
            {"id": key, "title": title, "entries": matching}
            for key, title in SECTIONS
            if (matching := [entry for entry in entries if section_of(entry) == key])
        ],
    }


def inline(text: str) -> str:
    """Commit text is not ours to trust with markup: outside code spans, `<` would start HTML,
    brackets a link or image, and `@name` (an annotation such as `@Composable`) would notify
    whoever owns that GitHub account, so it becomes code."""

    def escape(match: re.Match) -> str:
        found = match[0]
        if found == "<":
            return "&lt;"
        if found.startswith("@"):
            return f"`{found}`"
        return "\\" + found if len(found) == 1 else found

    return re.sub(r"(`+)[^`]*\1|[<\[\]]|(?<![\w`])@[A-Za-z0-9][\w-]*(?:/[\w-]+)?", escape, text)


def render_entry(entry: dict, section: str) -> str:
    link = f"[#{entry['pr']}]({entry['url']})" if entry["pr"] else f"[{entry['commit'][:7]}]({entry['url']})"
    # Secondary entries keep their type, which is what tells a reader why they are secondary.
    prefix = entry["type"] if section == "other" else None
    if prefix:
        scope = f"{prefix}({inline(entry['scope'])}): " if entry["scope"] else f"{prefix}: "
    elif entry["scope"]:
        scope = f"**{inline(entry['scope'])}:** "
    else:
        scope = ""
    note = (
        f"\n  - {inline(entry['breakingNote'])}" if section == "breaking" and entry["breakingNote"] else ""
    )
    return f"- {scope}{inline(entry['description'])} ({link}){note}"


def render_release(release: dict) -> str:
    """The body of one release's notes, without a title."""
    github = re.split(r"/(?:compare|commits)/", release["urls"]["compare"])[0]

    def version_link(tag: str) -> str:
        return f"[{tag[1:]}]({github}/releases/tag/{tag})"

    if release["previous"]:
        intro = [
            f"{'Changes' if release['tag'] else 'Unreleased changes'} since {version_link(release['previous'])}."
        ]
    else:
        intro = ["First release." if release["tag"] else "Unreleased changes."]
    if release["promotedFrom"]:
        intro.append(f"Promotes {version_link(release['promotedFrom'])} to stable unchanged.")
    folded = [tag for tag in release["previews"] if tag != release["promotedFrom"]]
    if folded:
        intro.append(f"Includes the changes from {', '.join(map(version_link, folded))}.")
    lines = [" ".join(intro), ""]
    if not release["sections"]:
        lines += ["No changes.", ""]
    for section in release["sections"]:
        entries = [render_entry(entry, section["id"]) for entry in section["entries"]]
        if section["id"] == "other":
            lines += [
                f"<details><summary>{section['title']} ({len(entries)})</summary>",
                "",
                *entries,
                "",
                "</details>",
                "",
            ]
        else:
            lines += [f"### {section['title']}", "", *entries, ""]
    lines.append(f"**Full changelog:** {release['urls']['compare']}")
    return "\n".join(lines) + "\n"


def repository_changelog(cwd: Path, repository: str, tag: str | None, channel: str) -> dict:
    """Reads one release (or HEAD's unreleased changes) from local tags and history."""
    # A shallow clone would report a release's whole visible history as its changes.
    if git(cwd, "rev-parse", "--is-shallow-repository") == "true":
        raise ReleaseError("The changelog needs full history; fetch it with git fetch --unshallow --tags.")
    tags = []
    listing = git(
        cwd,
        "for-each-ref",
        "refs/tags",
        "--format=%(refname:short)%00%(objectname)%00%(*objectname)%00%(creatordate:iso-strict)",
    )
    for line in filter(None, listing.split("\n")):
        name, obj, peeled, date = line.split("\0")
        tags.append({"name": name, "commit": peeled or obj, "date": date})
    if tag is not None:
        release = parse_release_tag(tag)
        found = next((item for item in tags if item["name"] == tag), None)
        if found is None:
            raise ReleaseError(f"Tag {tag} does not exist locally; fetch tags first.")
        target = {"tag": tag, "channel": release.channel, "commit": found["commit"], "date": found["date"]}
    else:
        target = {
            "tag": None,
            "channel": channel,
            "commit": git(cwd, "rev-parse", "--verify", "HEAD^{commit}"),
            "date": None,
        }
    merged = set(git(cwd, "tag", "--merged", target["commit"]).split("\n"))

    def commits(previous: str | None) -> list[dict]:
        # Merge commits repeat the commits they bring in, which carry the real subjects.
        span = f"{previous}..{target['commit']}" if previous else target["commit"]
        log = git(cwd, "log", "--no-merges", "--format=%H%x00%cI%x00%s%x00%b%x1e", span)
        records = []
        for record in log.split("\x1e"):
            fields = record.lstrip("\n").split("\0")
            if len(fields) == 4:
                records.append(dict(zip(("commit", "date", "subject", "body"), fields)))
        return records

    return build_release(repository, target, [item for item in tags if item["name"] in merged], commits)


def default_repository(cwd: Path) -> str:
    if os.environ.get("GITHUB_REPOSITORY"):
        return os.environ["GITHUB_REPOSITORY"]
    remote = subprocess.run(
        ["git", "remote", "get-url", "origin"], cwd=cwd, capture_output=True, text=True
    ).stdout
    match = re.search(r"github\.com[:/]([^/]+/[^/]+?)(?:\.git)?\s*$", remote)
    if not match:
        raise ReleaseError("Could not tell the GitHub repository; pass --repo owner/name.")
    return match[1]


# --- the CI gate --------------------------------------------------------------------------------


def wait_for_ci(
    sha: str,
    runs: Callable[[], list[dict]],
    jobs: Callable[[int], list[dict]],
    start: Callable[[], None] | None = None,
    now: Callable[[], float] = time.monotonic,
    sleep: Callable[[float], None] = time.sleep,
    timeout: float = 75 * 60,
    branch: str = "main",
) -> str:
    """Waits for successful CI on `sha`, requesting it once when no run tested it."""
    if not SHA_PATTERN.fullmatch(sha):
        raise ReleaseError("Expected a full commit SHA.")
    started = now()
    deadline = started + timeout
    # The runs that existed when CI was requested; afterwards only a newer run can decide.
    earlier: set[int] | None = None
    while now() < deadline:
        found = runs()
        url = passed_ci(sha, found, jobs, branch)
        if url:
            return url
        matching = [run for run in matching_runs(sha, found, branch) if earlier is None or run["id"] not in earlier]
        finished = bool(matching) and all(run.get("status") == "completed" for run in matching)
        # A cancelled or skipped run, or a green one missing a required job (cancelled by a
        # newer push, say), is not proof the commit passed: test it on the tag, once. A failed
        # run needs an explicit rerun.
        untested = finished and all(run.get("conclusion") in UNDECIDED_CONCLUSIONS for run in matching)
        if finished and not (untested and start and earlier is None):
            raise ReleaseError(f"CI did not pass for {sha}. Fix or rerun CI: {matching[0]['html_url']}")
        # Give the push event a minute to create its run before requesting one on the tag.
        unseen = not matching and earlier is None and now() - started >= 60
        if (untested or unseen) and start and earlier is None:
            start()
            earlier = {run["id"] for run in matching_runs(sha, found, branch)}
        sleep(max(0.0, min(15.0, deadline - now())))
    raise ReleaseError(f"Timed out waiting for CI on {sha}. Let CI finish, then rerun the release.")


def required_env(name: str, pattern: re.Pattern) -> str:
    value = os.environ.get(name, "")
    if not pattern.fullmatch(value):
        raise ReleaseError(f"{name} is missing or malformed.")
    return value


def wait_for_ci_command() -> None:
    repository = required_env("GITHUB_REPOSITORY", REPOSITORY_PATTERN)
    sha = required_env("GITHUB_SHA", SHA_PATTERN)
    tag = required_env("GITHUB_REF_NAME", TAG_PATTERN)
    branch = required_env("DEFAULT_BRANCH", BRANCH_PATTERN)

    def runs() -> list[dict]:
        pages = gh_api(
            "--paginate", "--slurp", f"repos/{repository}/actions/workflows/ci.yml/runs?head_sha={sha}&per_page=100"
        )
        return [run for page in pages for run in page["workflow_runs"]]

    def jobs(run_id: int) -> list[dict]:
        return commit_runs.read_jobs(repository, run_id)

    def start() -> None:
        print(f"No complete CI for {sha}; requesting it on {tag}.")
        gh_api("--method", "POST", f"repos/{repository}/actions/workflows/ci.yml/dispatches", "-f", f"ref={tag}")

    print(f"Waiting for CI on {sha}.")
    url = wait_for_ci(sha, runs, jobs, start, branch=branch)
    print(f"Successful CI: {url}")
    append_summary(f"Release builds follow [successful CI]({url}) on `{sha}`.\n")


# A full end-to-end run takes about 15 minutes, and up to 35 at full size. This leaves room for its jobs' own
# limits, 105 minutes together (e2e.yml), and for the queue before them. It begins again with a run of the
# release's own, but two of those, of either size, have no more time than one: the job has a limit too (release.yml).
E2E_TIMEOUT = 120 * 60


def wait_for_e2e(
    sha: str,
    runs: Callable[[], list],
    commits: object,
    start: Callable[[bool], None],
    now: Callable[[], float] = time.monotonic,
    sleep: Callable[[float], None] = time.sleep,
    timeout: float = E2E_TIMEOUT,
) -> list:
    """Waits for a full end-to-end run that lets `sha` be released, and requests one, once, if there is none.
    Fails if the last one on main did (commit_runs.may_release). The same goes for one at full size (`start(True)`),
    but only while the last of those has failed. Returns the runs that let it be released."""
    if not SHA_PATTERN.fullmatch(sha):
        raise ReleaseError("Expected a full commit SHA.")
    deadline = now() + timeout
    latest = deadline + timeout
    # Each by whether it is about the runs at full size.
    requested_after: dict[bool, int] = {}
    is_requested: set[bool] = set()
    told: dict[bool, str] = {}
    unanswered = 0
    while now() < deadline:
        # A wait this long is not to end over one bad answer from GitHub.
        try:
            found = runs()
            answers = {}
            for full in (False, True):
                of_size = commit_runs.of_size(found, full)
                if full and full not in requested_after and not commit_runs.open_failure(of_size, commits):
                    continue
                answer = answers[full] = commit_runs.may_release(sha, of_size, commits, requested_after.get(full))
                about = f"{'At full size: ' if full else ''}{answer.why} {answer.run.url if answer.run else ''}".strip()
                if about != told.get(full):
                    print(about, flush=True)
                    told[full] = about
                if answer.what == commit_runs.REFUSE:
                    raise ReleaseError(f"{about}\nNothing was released. docs/releases.md says what to do.")
            if all(answer.what == commit_runs.RELEASE for answer in answers.values()):
                return [answer.run for answer in answers.values()]
            for full, answer in answers.items():
                if answer.what == commit_runs.REQUEST:
                    requested_after[full] = max((run.id for run in found), default=0)
                    deadline = min(now() + timeout, latest)
                # Asked again only if the run did not come of a request that got no answer.
                has_come = answer.what == commit_runs.RELEASE or (answer.what == commit_runs.WAIT and answer.run)
                if full in requested_after and full not in is_requested and not has_come:
                    start(full)
                    is_requested.add(full)
            unanswered = 0
        except (subprocess.SubprocessError, ValueError, KeyError, TypeError) as error:
            unanswered += 1
            if unanswered == 5:
                raise ReleaseError(f"GitHub does not answer about the end-to-end runs: {error}") from error
        sleep(max(0.0, min(60.0, deadline - now())))
    raise ReleaseError(f"Timed out waiting for the end-to-end tests on {sha}. Let them finish, then rerun the release.")


def wait_for_e2e_command() -> None:
    repository = required_env("GITHUB_REPOSITORY", REPOSITORY_PATTERN)
    sha = required_env("GITHUB_SHA", SHA_PATTERN)
    tag = required_env("GITHUB_REF_NAME", TAG_PATTERN)
    branch = required_env("DEFAULT_BRANCH", BRANCH_PATTERN)
    full_runs = commit_runs.FullRuns(repository, branch=branch)

    def start(full_size: bool) -> None:
        print(f"Requesting the full end-to-end run on {tag}{' at full size' if full_size else ''}.", flush=True)
        workflow = f"repos/{repository}/actions/workflows/{commit_runs.E2E_WORKFLOW}/dispatches"
        gh_api("--method", "POST", workflow, "-f", f"ref={tag}", *(["-f", "inputs[full_size]=true"] if full_size else []))

    for run in wait_for_e2e(sha, lambda: full_runs.newest_first(sha), commit_runs.Commits(Path.cwd()), start):
        size = " at full size" if run.is_full_size else ""
        append_summary(f"The release follows [a full end-to-end run{size} that passed]({run.url}), of `{run.sha}`.\n")


def require_tag_command() -> None:
    """Fails unless RELEASE_TAG still names GITHUB_SHA, the commit this run built. Run before
    each publishing step; only a tag ruleset closes the moments in between."""
    repository = required_env("GITHUB_REPOSITORY", REPOSITORY_PATTERN)
    sha = required_env("GITHUB_SHA", SHA_PATTERN)
    tag = required_env("RELEASE_TAG", TAG_PATTERN)
    target = gh_api(f"repos/{repository}/git/ref/tags/{tag}")["object"]
    # An annotated tag names a tag object; follow it, and any it names, to the commit.
    for _ in range(5):
        if target["type"] != "tag":
            break
        target = gh_api(f"repos/{repository}/git/tags/{target['sha']}")["object"]
    if target["type"] != "commit" or target["sha"] != sha:
        raise ReleaseError(f"{tag} no longer points at the built commit {sha}. Choose a new version.")


# --- APK verification and packaging -------------------------------------------------------------


def parse_badging(text: str) -> dict:
    """The package line of `aapt2 dump badging`."""
    match = re.search(
        r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'", text, re.M
    )
    if not match:
        raise ReleaseError("aapt2 printed no package line.")
    return {"package": match[1], "versionCode": int(match[2]), "versionName": match[3]}


def parse_apksigner(text: str) -> dict:
    """`apksigner verify --verbose --print-certs` output."""
    lines = text.splitlines()
    schemes = {
        match[1]: match[2] == "true"
        for match in re.finditer(r"^Verified using (v[\d.]+) scheme \([^)]*\): (true|false)$", text, re.M)
    }
    signers = re.search(r"^Number of signers: (\d+)$", text, re.M)
    digests = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})$", text, re.M)
    names = re.findall(r"^Signer #\d+ certificate DN: (.*)$", text, re.M)
    return {
        "verified": bool(lines) and lines[0].strip() == "Verifies",
        "schemes": schemes,
        "signers": int(signers[1]) if signers else 0,
        "digests": digests,
        "names": names,
    }


def normalize_sha256(value: str) -> str:
    digest = value.replace(":", "").strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", digest):
        raise ReleaseError("Expected a SHA-256 certificate digest.")
    return digest


def parse_keytool_sha256(text: str) -> str:
    """The certificate fingerprint `keytool -list -v` prints for one alias."""
    found = re.findall(r"^\s*SHA256:\s*([0-9A-Fa-f:]{95})\s*$", text, re.M)
    if len(found) != 1:
        raise ReleaseError("keytool printed no single SHA-256 certificate fingerprint.")
    return normalize_sha256(found[0])


def apk_abis(path: Path) -> dict[str, set[str]]:
    """The native libraries an APK packages, by ABI."""
    abis: dict[str, set[str]] = {}
    with zipfile.ZipFile(path) as apk:
        for name in apk.namelist():
            parts = name.split("/")
            if len(parts) == 3 and parts[0] == "lib" and parts[2]:
                abis.setdefault(parts[1], set()).add(parts[2])
    return abis


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as source:
        for block in iter(lambda: source.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def checksum_line(digest: str, name: str) -> str:
    """sha256sum's format, which `sha256sum -c` and the self-updater both read."""
    return f"{digest}  {name}\n"


def verify_apk(
    path: Path,
    abi: str,
    *,
    package: str,
    version_code: int,
    version_name: str,
    cert_sha256: str,
    badging: str,
    signature: str,
    abis: dict[str, set[str]],
) -> None:
    """Fails unless the APK is the channel's, at this version, signed by the release key alone
    with a v2+ signature, and packaging exactly its ABIs."""
    name = path.name
    info = parse_badging(badging)
    if info["package"] != package:
        raise ReleaseError(f"{name} is {info['package']}, not {package}.")
    if info["versionCode"] != version_code or info["versionName"] != version_name:
        raise ReleaseError(
            f"{name} is version {info['versionName']} ({info['versionCode']}), not {version_name} ({version_code})."
        )
    signed = parse_apksigner(signature)
    if not signed["verified"]:
        raise ReleaseError(f"apksigner could not verify {name}.")
    if not any(signed["schemes"].get(scheme) for scheme in ("v2", "v3", "v3.1")):
        raise ReleaseError(f"{name} has no APK Signature Scheme v2 or v3 signature.")
    if signed["signers"] != 1 or len(signed["digests"]) != 1:
        raise ReleaseError(f"{name} must have exactly one signer.")
    if any("CN=Android Debug" in dn for dn in signed["names"]):
        raise ReleaseError(f"{name} is signed with an Android debug key.")
    if signed["digests"][0] != normalize_sha256(cert_sha256):
        raise ReleaseError(f"{name} is not signed with the configured release key.")
    if set(abis) != APK_ABIS[abi]:
        raise ReleaseError(f"{name} packages {sorted(abis)}, expected {sorted(APK_ABIS[abi])}.")
    engineless = sorted(found for found, libraries in abis.items() if ENGINE_LIBRARY not in libraries)
    if engineless:
        raise ReleaseError(f"{name} packages {engineless} without GeckoView's {ENGINE_LIBRARY}.")


def release_manifest(meta: dict, apks: list[dict]) -> dict:
    """fetch-release.json: what the self-updater needs without parsing notes or APKs."""
    return {
        "schemaVersion": MANIFEST_SCHEMA_VERSION,
        "tag": f"v{meta['version']}",
        "version": meta["version"],
        "channel": meta["channel"],
        "applicationId": APPLICATION_IDS[meta["channel"]],
        "versionCode": meta["version_code"],
        "commit": meta["commit"],
        "signingCertSha256": meta["cert_sha256"],
        "apks": apks,
    }


def run_tool(*args: str) -> str:
    return subprocess.run(args, check=True, capture_output=True, text=True).stdout


def package_command(args: argparse.Namespace) -> None:
    version = parse_release_tag(f"v{args.version}")
    if version.channel != args.channel:
        raise ReleaseError(f"Version {args.version} is not on the {args.channel} channel.")
    if not (VERSION_CODE_BASE < args.version_code <= VERSION_CODE_BASE + MAX_RELEASE_RUN_NUMBER):
        raise ReleaseError(f"Version code {args.version_code} is outside Fetch's range.")
    commit = args.commit or os.environ.get("GITHUB_SHA", "")
    if not SHA_PATTERN.fullmatch(commit):
        raise ReleaseError("Pass --commit or set GITHUB_SHA to the built commit.")
    cert = normalize_sha256(args.cert_sha256)
    tools = Path(args.build_tools)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    apks = []
    for abi in APK_ABIS:
        built = Path(args.apk_dir) / f"app-{args.channel}-{abi}-release.apk"
        if not built.is_file():
            raise ReleaseError(f"Gradle produced no {built.name}.")
        name = apk_asset_name(args.version, abi)
        target = out / name
        shutil.copyfile(built, target)
        verify_apk(
            target,
            abi,
            package=APPLICATION_IDS[args.channel],
            version_code=args.version_code,
            version_name=args.version,
            cert_sha256=cert,
            badging=run_tool(str(tools / "aapt2"), "dump", "badging", str(target)),
            signature=run_tool(str(tools / "apksigner"), "verify", "--verbose", "--print-certs", str(target)),
            abis=apk_abis(target),
        )
        digest = sha256_file(target)
        (out / f"{name}.sha256").write_text(checksum_line(digest, name), encoding="utf-8")
        apks.append({"abi": abi, "name": name, "sha256": digest, "size": target.stat().st_size})
        print(f"Verified {name}: {APPLICATION_IDS[args.channel]} {args.version} ({args.version_code}).")
    meta = {
        "version": args.version,
        "channel": args.channel,
        "version_code": args.version_code,
        "commit": commit,
        "cert_sha256": cert,
    }
    manifest = release_manifest(meta, apks)
    (out / MANIFEST_NAME).write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


# --- entry point --------------------------------------------------------------------------------


def main(argv: list[str]) -> None:
    parser = argparse.ArgumentParser(prog="release.py", description=__doc__.split("\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)

    tag = commands.add_parser("tag", help="create the next release tag locally (never pushes)")
    tag.add_argument("channel", choices=("stable", "preview"))
    tag.add_argument("operation", choices=("major", "minor", "patch", "promote"))
    tag.add_argument("preview", nargs="?")
    tag.add_argument("--dry-run", action="store_true")

    changelog = commands.add_parser("changelog", help="print one release's notes")
    changelog.add_argument("tag", nargs="?")
    changelog.add_argument("--channel", choices=("stable", "preview"))
    changelog.add_argument("--json", action="store_true")
    changelog.add_argument("--repo")

    metadata = commands.add_parser("metadata", help="validate the release tag (workflow)")
    metadata.add_argument("tag", nargs="?")

    promotion = commands.add_parser("promotion", help="whether a release advances its channel")
    promotion.add_argument("tag")
    promotion.add_argument("releases")

    commands.add_parser("wait-for-ci", help="wait for successful CI on GITHUB_SHA (workflow)")
    commands.add_parser("wait-for-e2e", help="wait for a full end-to-end run that passed (workflow)")
    commands.add_parser("require-tag", help="fail unless RELEASE_TAG names GITHUB_SHA (workflow)")

    package = commands.add_parser("package", help="verify, rename and checksum release APKs")
    package.add_argument("--channel", required=True, choices=("stable", "preview"))
    package.add_argument("--version", required=True)
    package.add_argument("--version-code", required=True, type=int)
    package.add_argument("--apk-dir", required=True)
    package.add_argument("--out", required=True)
    package.add_argument("--build-tools", required=True)
    package.add_argument("--cert-sha256", required=True)
    package.add_argument("--commit")

    commands.add_parser("keytool-sha256", help="print the fingerprint `keytool -list -v` gives on stdin")

    args = parser.parse_args(argv)
    if args.command == "tag":
        if args.operation == "promote" and args.channel != "stable":
            raise ReleaseError("Use stable promote to promote a preview release.")
        cwd = Path(git(Path.cwd(), "rev-parse", "--show-toplevel"))
        create_tag(cwd, args.channel, args.operation, args.preview, args.dry_run)
    elif args.command == "changelog":
        if args.tag and args.channel:
            raise ReleaseError("Pass a tag or --channel, not both.")
        cwd = Path(git(Path.cwd(), "rev-parse", "--show-toplevel"))
        repository = args.repo or default_repository(cwd)
        if not REPOSITORY_PATTERN.fullmatch(repository):
            raise ReleaseError("The repository must be owner/name.")
        release = repository_changelog(cwd, repository, args.tag, args.channel or "preview")
        sys.stdout.write(json.dumps(release, indent=2) + "\n" if args.json else render_release(release))
    elif args.command == "metadata":
        write_outputs(
            release_metadata(
                args.tag or os.environ.get("GITHUB_REF_NAME"),
                os.environ.get("GITHUB_REPOSITORY"),
                os.environ.get("GITHUB_RUN_NUMBER"),
            )
        )
    elif args.command == "promotion":
        with open(args.releases, encoding="utf-8") as releases:
            write_outputs({"promote": should_promote(args.tag, json.load(releases))})
    elif args.command == "wait-for-ci":
        wait_for_ci_command()
    elif args.command == "wait-for-e2e":
        wait_for_e2e_command()
    elif args.command == "require-tag":
        require_tag_command()
    elif args.command == "package":
        package_command(args)
    elif args.command == "keytool-sha256":
        print(parse_keytool_sha256(sys.stdin.read()))


if __name__ == "__main__":
    try:
        main(sys.argv[1:])
    except (ReleaseError, subprocess.CalledProcessError, OSError, ValueError, KeyError) as error:
        if isinstance(error, subprocess.CalledProcessError):
            message = (error.stderr or "").strip() or f"{error.cmd[0]} failed ({error.returncode})."
        else:
            message = str(error)
        print(message, file=sys.stderr)
        sys.exit(1)
