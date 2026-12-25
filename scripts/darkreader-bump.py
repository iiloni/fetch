#!/usr/bin/env python3
"""Finds newer stable Dark Reader releases and prepares Fetch's bump to them.

.github/workflows/darkreader-bump.yml runs it weekly. Fetch bundles Dark Reader from two places
that move apart (ADR 0006): the engine, `darkreader.js`, from the npm package, and the site lists
and the license from the GitHub release's tag. Each is compared with its own pinned version, the
one THIRD_PARTY_LICENSES/README.md names. When either is newer, this replaces its files and
updates their pinned hashes, the documents that name the version and the extension's version, and
writes the pull request body's Change section.

`detector.js` and `sites.js` are Fetch's ports of files the npm package leaves out. This never
edits them: the body says when the originals changed since the version the ports follow.

    darkreader-bump.py [--root DIR] [--write] [--body FILE]

GH_TOKEN, when set, authenticates requests to GitHub's API. Outputs (to GITHUB_OUTPUT when set):
`engine` and `lists`, the versions after the bump, `title`, the pull request's (empty when Fetch
is up to date), and `ports`: `unchanged`, `changed` or `unknown`.
"""

from __future__ import annotations

import argparse
import base64
import binascii
import hashlib
import http.client
import io
import json
import os
import re
import sys
import tarfile
import urllib.request
from dataclasses import dataclass, field
from pathlib import Path
from typing import Callable

NPM = "https://registry.npmjs.org/darkreader"
API = "https://api.github.com/repos/darkreader/darkreader"
RAW = "https://raw.githubusercontent.com/darkreader/darkreader"
WEB = "https://github.com/darkreader/darkreader"
USER_AGENT = "darkreader-bump (+https://github.com)"
MAX_BYTES = 32 * 1024 * 1024
# The compare API lists at most this many files, and does not say when it left some out.
MAX_COMPARED_FILES = 300

VERSION = r"(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)"
VERSION_PATTERN = re.compile(VERSION)

EXTENSION = "core/engine/src/main/assets/extensions/darkpages"
MANIFEST = f"{EXTENSION}/manifest.json"
LICENSES = "THIRD_PARTY_LICENSES/README.md"
LICENSE_COPY = "THIRD_PARTY_LICENSES/DarkReader-MIT.txt"
DECISION = "docs/decisions/0006-dark-web-pages.md"
PINS = "scripts/tests/test_dark_pages.py"

ENGINE_FILE = "darkreader.js"
# Bundled name to path in the GitHub repository.
LIST_FILES = {
    "LICENSE": "LICENSE",
    "dark-sites.config": "src/config/dark-sites.config",
    "detector-hints.config": "src/config/detector-hints.config",
    "dynamic-theme-fixes.config": "src/config/dynamic-theme-fixes.config",
}
# Dark Reader's files that Fetch has ported by hand, and the port of each.
PORTED = {
    "src/inject/detector.ts": "detector.js",
    "src/utils/url.ts": "sites.js",
    "src/generators/utils/parse.ts": "sites.js",
}

# Where each version is written; the group is the version.
ENGINE_VERSIONS = {
    LICENSES: rf"\]\(https://www\.npmjs\.com/package/darkreader\) ({VERSION}) \|",
    DECISION: rf"`darkreader\.js`\s+\(npm,\s+({VERSION})\)",
}
LIST_VERSIONS = {
    LICENSES: rf"\]\(https://github\.com/darkreader/darkreader\) ({VERSION}) \|",
    DECISION: rf"Dark\s+Reader's\s+site\s+lists\s+\(({VERSION})\)",
}
PORT_VERSIONS = {LICENSES: rf"`src/generators/utils/parse\.ts`\s+\(({VERSION})\)"}
MANIFEST_VERSION = r'"version": "(\d+(?:\.\d+)*)"'


class BumpError(Exception):
    """A state that must stop the bump, with a message for the workflow log."""


def version_key(version: str) -> tuple[int, ...]:
    if not VERSION_PATTERN.fullmatch(version):
        raise BumpError(f"Not a stable Dark Reader version: {version!r}")
    return tuple(int(part) for part in version.split("."))


# --- the network --------------------------------------------------------------------------------


def request(url: str, token: str | None = None) -> urllib.request.Request:
    if url != NPM and not url.startswith((f"{NPM}/", f"{API}/", f"{RAW}/")):
        raise BumpError(f"Refusing to fetch outside Dark Reader's npm package and repository: {url}")
    headers = {"User-Agent": USER_AGENT}
    if token and url.startswith(f"{API}/"):
        headers["Authorization"] = f"Bearer {token}"
    return urllib.request.Request(url, headers=headers)


class NoRedirects(urllib.request.HTTPRedirectHandler):
    """None of these addresses redirects. One that starts to, say because the repository moved,
    needs a person's look, and urllib would send the token along."""

    def redirect_request(self, *args, **kwargs):
        return None


def fetch(url: str) -> bytes:
    opener = urllib.request.build_opener(NoRedirects)
    try:
        with opener.open(request(url, os.environ.get("GH_TOKEN")), timeout=60) as response:
            data = response.read(MAX_BYTES + 1)
    except http.client.HTTPException as error:
        raise BumpError(f"{url} did not answer in full: {error!r}") from error
    if len(data) > MAX_BYTES:
        raise BumpError(f"{url} is larger than {MAX_BYTES} bytes.")
    return data


Fetch = Callable[[str], bytes]


def fetch_json(get: Fetch, url: str) -> dict:
    try:
        value = json.loads(get(url))
    except ValueError as error:
        raise BumpError(f"{url} did not answer with JSON: {error}") from error
    if not isinstance(value, dict):
        raise BumpError(f"{url} did not answer with a JSON object.")
    return value


# --- the npm package ----------------------------------------------------------------------------


@dataclass
class Package:
    version: str
    integrity: str


def latest_package(get: Fetch) -> Package:
    """The version npm installs by default, the one its publisher tagged `latest`."""
    data = fetch_json(get, f"{NPM}/latest")
    version = str(data.get("version"))
    version_key(version)
    return Package(version, str((data.get("dist") or {}).get("integrity") or ""))


def verify_integrity(data: bytes, integrity: str) -> None:
    """Checks the tarball against the registry's SHA-512 (a Subresource Integrity string)."""
    expected = [item.removeprefix("sha512-") for item in integrity.split() if item.startswith("sha512-")]
    if len(expected) != 1:
        raise BumpError(f"The npm registry gives no single SHA-512 for the package: {integrity!r}")
    try:
        digest = base64.b64decode(expected[0], validate=True)
    except binascii.Error as error:
        raise BumpError(f"Unreadable integrity from the npm registry: {integrity!r}") from error
    if hashlib.sha512(data).digest() != digest:
        raise BumpError("The npm package does not match the registry's SHA-512.")


def read_member(archive: tarfile.TarFile, name: str) -> bytes:
    members = [member for member in archive.getmembers() if member.name == name]
    if len(members) != 1 or not members[0].isfile() or members[0].size > MAX_BYTES:
        raise BumpError(f"The npm package has no single regular file {name}.")
    return archive.extractfile(members[0]).read()


def package_engine(tarball: bytes, package: Package) -> bytes:
    """`darkreader.js` from the verified tarball, read in memory: nothing is extracted to disk."""
    verify_integrity(tarball, package.integrity)
    try:
        with tarfile.open(fileobj=io.BytesIO(tarball), mode="r:gz") as archive:
            described = json.loads(read_member(archive, "package/package.json"))
            engine = read_member(archive, f"package/{ENGINE_FILE}")
    except (tarfile.TarError, EOFError, ValueError) as error:
        raise BumpError(f"Unreadable npm package: {error}") from error
    if (described.get("name"), described.get("version")) != ("darkreader", package.version):
        raise BumpError(f"The npm package says it is {described.get('name')} {described.get('version')}.")
    return checked_text(engine, ENGINE_FILE)


def checked_text(data: bytes, name: str) -> bytes:
    try:
        text = data.decode("utf-8")
    except UnicodeDecodeError as error:
        raise BumpError(f"{name} is not UTF-8 text.") from error
    if not text.strip():
        raise BumpError(f"{name} is empty.")
    return data


# --- the GitHub repository ----------------------------------------------------------------------


def latest_release(get: Fetch) -> str:
    """The version of the latest release, which GitHub never makes a draft or a pre-release."""
    tag = str(fetch_json(get, f"{API}/releases/latest").get("tag_name"))
    version = tag.removeprefix("v")
    version_key(version)
    if tag != f"v{version}":
        raise BumpError(f"Dark Reader's release tags no longer look like v{version}: {tag!r}")
    return version


def tag_commit(get: Fetch, version: str) -> str:
    """The commit a release's tag names, so every file comes from one state of the repository."""
    sha = str(fetch_json(get, f"{API}/commits/tags/v{version}").get("sha"))
    if not re.fullmatch(r"[0-9a-f]{40}", sha):
        raise BumpError(f"GitHub names no commit for v{version}: {sha!r}")
    return sha


def fetch_lists(get: Fetch, commit: str) -> dict[str, bytes]:
    """The site lists and the license, each checked against the blob git has for it: a download
    that is cut short raises nothing by itself, and would then be pinned as if published."""
    tree = fetch_json(get, f"{API}/git/trees/{commit}?recursive=1").get("tree") or []
    blobs = {entry.get("path"): entry.get("sha") for entry in tree if entry.get("type") == "blob"}
    files = {}
    for name, path in LIST_FILES.items():
        data = get(f"{RAW}/{commit}/{path}")
        if hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest() != blobs.get(path):
            raise BumpError(f"{path} does not match Dark Reader's repository at {commit}.")
        files[name] = checked_text(data, name)
    return files


@dataclass
class PortReview:
    """What happened upstream to the files Fetch ported, since the version the ports follow."""

    base: str
    # Original path to what happened to it.
    changed: dict[str, str] = field(default_factory=dict)
    # Why the comparison could not tell; nothing is assumed unchanged then.
    problem: str | None = None

    @property
    def status(self) -> str:
        if self.changed:
            return "changed"
        return "unknown" if self.problem else "unchanged"


def review_ports(get: Fetch, base: str, version: str, commit: str) -> PortReview:
    review = PortReview(base)
    try:
        comparison = fetch_json(get, f"{API}/compare/v{base}...{commit}")
        files = comparison["files"]
        for file in files:
            path, previous = file["filename"], file.get("previous_filename")
            if file["status"] == "renamed" and previous in PORTED:
                review.changed[previous] = "moved"
            elif path in PORTED:
                review.changed[path] = "was removed" if file["status"] == "removed" else "changed"
        if len(files) >= MAX_COMPARED_FILES:
            review.problem = "GitHub's comparison is too long to be complete"
        elif comparison["status"] not in ("ahead", "identical"):
            # The files are then compared with the versions' common ancestor instead.
            review.problem = f"v{version} does not descend from v{base}"
    # The bump is worth proposing without the comparison, which the body then asks the reviewer for.
    except (BumpError, OSError, KeyError, TypeError, AttributeError) as error:
        review.problem = f"GitHub's comparison could not be read ({type(error).__name__})"
    return review


# --- Fetch's files ------------------------------------------------------------------------------


class Tree:
    """The checkout with changes on top, written together once everything has been checked."""

    def __init__(self, root: Path):
        self.root, self.changes = root, {}

    def read(self, path: str) -> bytes:
        return self.changes[path] if path in self.changes else (self.root / path).read_bytes()

    def put(self, path: str, data: bytes) -> None:
        self.changes[path] = data

    def value(self, path: str, pattern: str) -> str:
        return self._match(path, pattern)[1]

    def set_value(self, path: str, pattern: str, value: str) -> None:
        match = self._match(path, pattern)
        text = match.string
        self.put(path, (text[: match.start(1)] + value + text[match.end(1) :]).encode("utf-8"))

    def _match(self, path: str, pattern: str) -> re.Match:
        matches = list(re.finditer(pattern, self.read(path).decode("utf-8")))
        if len(matches) != 1:
            raise BumpError(f"Expected exactly one match in {path}, found {len(matches)}: {pattern}")
        return matches[0]

    def write(self) -> None:
        for path, data in self.changes.items():
            (self.root / path).write_bytes(data)


def pinned_version(tree: Tree, places: dict[str, str]) -> str:
    """The version every place names. They must agree, or the bump would hide which is right."""
    versions = {path: tree.value(path, pattern) for path, pattern in places.items()}
    if len(set(versions.values())) != 1:
        raise BumpError(f"Fetch's files name different Dark Reader versions: {versions}")
    return next(iter(versions.values()))


def set_version(tree: Tree, places: dict[str, str], version: str) -> None:
    for path, pattern in places.items():
        tree.set_value(path, pattern, version)


def replace_bundled(tree: Tree, name: str, data: bytes) -> None:
    tree.put(f"{EXTENSION}/darkreader/{name}", data)
    pin = rf'"{re.escape(name)}": "([0-9a-f]{{64}})"'
    tree.set_value(PINS, pin, hashlib.sha256(data).hexdigest())


def raise_extension_version(tree: Tree) -> str:
    """GeckoView keeps an installed built-in extension until its version changes."""
    parts = tree.value(MANIFEST, MANIFEST_VERSION).split(".")
    version = ".".join([*parts[:-1], str(int(parts[-1]) + 1)])
    tree.set_value(MANIFEST, MANIFEST_VERSION, version)
    return version


# --- the bump -----------------------------------------------------------------------------------


@dataclass
class Bump:
    old_engine: str
    engine: str
    old_lists: str
    lists: str
    extension: str
    license_changed: bool
    ports: PortReview

    @property
    def title(self) -> str:
        # Both versions, whichever moved: closing a PR unmerged declines exactly this pair.
        return f"chore(engine): bump Dark Reader to engine {self.engine} and lists {self.lists}"


def prepare(tree: Tree, get: Fetch) -> Bump | None:
    """Puts the bump's changes in the tree; None when neither source has anything newer."""
    old_engine = pinned_version(tree, ENGINE_VERSIONS)
    old_lists = pinned_version(tree, LIST_VERSIONS)
    ports_follow = pinned_version(tree, PORT_VERSIONS)

    package, release = latest_package(get), latest_release(get)
    has_engine = version_key(package.version) > version_key(old_engine)
    has_lists = version_key(release) > version_key(old_lists)
    if not has_engine and not has_lists:
        return None

    engine, lists = old_engine, old_lists
    license_changed = False
    if has_engine:
        engine = package.version
        tarball = get(f"{NPM}/-/darkreader-{engine}.tgz")
        replace_bundled(tree, ENGINE_FILE, package_engine(tarball, package))
        set_version(tree, ENGINE_VERSIONS, engine)
    if has_lists:
        lists = release
        commit = tag_commit(get, lists)
        for name, data in fetch_lists(get, commit).items():
            replace_bundled(tree, name, data)
        text = tree.read(f"{EXTENSION}/darkreader/LICENSE")
        license_changed = text != tree.read(LICENSE_COPY)
        tree.put(LICENSE_COPY, text)
        set_version(tree, LIST_VERSIONS, lists)
    # From the version the ports follow, which stays behind the lists until someone has reviewed
    # them, so a change that was merged without a review comes up again, with a new engine too.
    ports = PortReview(ports_follow)
    if ports_follow != lists:
        ports = review_ports(get, ports_follow, lists, tag_commit(get, lists))
        if ports.status == "unchanged":
            set_version(tree, PORT_VERSIONS, lists)
    return Bump(old_engine, engine, old_lists, lists, raise_extension_version(tree), license_changed, ports)


def render_ports(bump: Bump) -> list[str]:
    ports = bump.ports
    originals = ", ".join(f"`{path}`" for path in PORTED)
    if ports.base == bump.lists:
        return [f"`detector.js` and `sites.js` already follow {bump.lists}, the version of the site lists."]
    if ports.status == "unchanged":
        return [f"None of {originals} changed since {ports.base}, so `detector.js` and `sites.js` still follow them."]
    compare = f"{WEB}/compare/v{ports.base}...v{bump.lists}"
    lines = [
        "> [!WARNING]",
        "> **`detector.js` and `sites.js` must be reviewed, and updated where needed, before merging.** They are "
        "hand-written ports of Dark Reader's files, and this PR does not update them. An agent may do it, "
        f"keeping the differences that `{DECISION}` records, but any change to how pages look or behave "
        "goes to the owner before merging.",
        "",
    ]
    if ports.problem:
        lines += [f"{ports.problem}, so check every original since {ports.base}, whether or not it is listed as changed.", ""]
    for path, port in PORTED.items():
        if path in ports.changed or ports.problem:
            what = ports.changed.get(path, "may have changed")
            # GitHub's anchor for a file in a comparison.
            anchor = hashlib.sha256(path.encode()).hexdigest()
            lines.append(f"- [ ] `{path}` {what} ([diff]({compare}#diff-{anchor})): review and update `{port}`")
    if any(what != "changed" for what in ports.changed.values()):
        lines.append("- [ ] Point `PORTED` in `scripts/darkreader-bump.py` at the originals' new places")
    lines.append(
        f"- [ ] Then raise the version the ports follow from {ports.base} to {bump.lists} in `{LICENSES}`, "
        f"and in `detector.js` and `{DECISION}` if the detector changed"
    )
    return lines


def render_body(bump: Bump) -> str:
    engine_moves, lists_move = bump.engine != bump.old_engine, bump.lists != bump.old_lists
    lines = [
        "## Change",
        "",
        "Updates the Dark Reader files Fetch bundles to darken web pages. The engine and the site lists "
        "are released apart, so their versions may differ.",
        "",
        "| Files | From | To |",
        "| --- | --- | --- |",
    ]
    if engine_moves:
        link = f"[{bump.engine}](https://www.npmjs.com/package/darkreader/v/{bump.engine})"
        lines.append(f"| Engine (`darkreader.js`, npm) | {bump.old_engine} | {link} |")
    else:
        lines.append(f"| Engine (`darkreader.js`, npm) | {bump.engine} | unchanged |")
    if lists_move:
        link = f"[{bump.lists}]({WEB}/compare/v{bump.old_lists}...v{bump.lists})"
        lines.append(f"| Site lists and license (GitHub) | {bump.old_lists} | {link} |")
    else:
        lines.append(f"| Site lists and license (GitHub) | {bump.lists} | unchanged |")
    lines += [
        "",
        f"The files' pinned hashes and the documents that name their versions follow. The extension's "
        f"version becomes {bump.extension}, so GeckoView replaces the copy it has already installed.",
        "",
    ]
    if bump.license_changed:
        lines += [
            "> [!WARNING]",
            f"> **Dark Reader's license text changed.** Read the difference in `{LICENSE_COPY}` before merging.",
            "",
        ]
    lines += ["### Hand-written ports", "", *render_ports(bump)]
    # The workflow adds Validation (the check's result) and Review notes after this.
    return "\n".join(lines) + "\n"


def write_outputs(values: dict[str, str]) -> None:
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            output.writelines(f"{key}={value}\n" for key, value in values.items())
    for key, value in values.items():
        print(f"{key}={value}")


def main(argv: list[str], get: Fetch = fetch) -> int:
    parser = argparse.ArgumentParser(prog="darkreader-bump.py", description=__doc__.split("\n")[0])
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1], help="the checkout to update")
    parser.add_argument("--write", action="store_true", help="update the checkout's files")
    parser.add_argument("--body", type=Path, help="write the pull request body here")
    args = parser.parse_args(argv)

    tree = Tree(args.root)
    bump = prepare(tree, get)
    if bump is None:
        engine, lists = pinned_version(tree, ENGINE_VERSIONS), pinned_version(tree, LIST_VERSIONS)
        print(f"Dark Reader's engine {engine} and site lists {lists} are the newest stable releases.")
        write_outputs({"engine": engine, "lists": lists, "title": "", "ports": "unchanged"})
        return 0
    if args.write:
        tree.write()
    if args.body:
        args.body.write_text(render_body(bump), encoding="utf-8")
    write_outputs({"engine": bump.engine, "lists": bump.lists, "title": bump.title, "ports": bump.ports.status})
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except (BumpError, OSError) as error:
        print(error, file=sys.stderr)
        sys.exit(1)
