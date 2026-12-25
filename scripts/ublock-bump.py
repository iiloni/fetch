#!/usr/bin/env python3
"""Finds a newer stable uBlock Origin on addons.mozilla.org and prepares Fetch's bump to it.

.github/workflows/ublock-bump.yml runs it weekly. Fetch installs the release pinned in
UBlockOrigin.kt (ADR 0004): its version, file URL and SHA-256. When addons.mozilla.org (AMO) lists
a newer stable one, this downloads it, checks it against AMO's hash and Fetch's add-on ID, changes
the three values together and writes the pull request body's Change section, with what differs
between the two releases' manifests.

The add-on is GPL-3.0 and never enters the checkout: it is read in a temporary folder that is
deleted again. Only its manifest is read, as untrusted data, and nothing in it runs.

    ublock-bump.py [--root DIR] [--write] [--body FILE]

Outputs (to GITHUB_OUTPUT when set): `version`, the one after the bump, and `title`, the pull
request's (empty when Fetch is up to date).
"""

from __future__ import annotations

import argparse
import hashlib
import http.client
import json
import os
import re
import sys
import tempfile
import urllib.request
import zipfile
import zlib
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

AMO = "https://addons.mozilla.org"
# Newest first. One page goes back years, so a pin that is not on it is no longer listed.
VERSIONS = f"{AMO}/api/v5/addons/addon/ublock-origin/versions/?page_size=50"
FILES = f"{AMO}/firefox/downloads/file/"
UPSTREAM = "https://github.com/gorhill/uBlock"
USER_AGENT = "ublock-bump"
# What Fetch itself refuses to download is no use as a pin (UBlockOriginInstaller has the same cap).
MAX_BYTES = 64 * 1024 * 1024
MAX_MANIFEST_BYTES = 1024 * 1024

PIN = "core/engine/src/main/kotlin/org/iloni/fetch/core/engine/extensions/UBlockOrigin.kt"
CATALOG = "gradle/libs.versions.toml"

# Three plain numbers: uBlock Origin's betas and release candidates have a fourth or a letter.
VERSION = r"(?:0|[1-9]\d{0,8})\.(?:0|[1-9]\d{0,8})\.(?:0|[1-9]\d{0,8})"
FILE_URL = rf"{re.escape(FILES)}[1-9]\d{{0,18}}/ublock_origin-{VERSION}\.xpi"
SHA256 = r"[0-9a-f]{64}"
PIN_VERSION = rf'\n +version = "({VERSION})",\n'
PIN_URL = rf'\n +fileUrl = "({FILE_URL})",\n'
PIN_SHA256 = rf'\n +sha256 = "({SHA256})",\n'
ADDON_ID = r'\n +const val ID = "([^"\n]+)"\n'
GECKOVIEW = r'\ngeckoview = "(\d+\.\d+)\.\d+"\n'

# The body has a size limit, and what the manifest says is not Fetch's to trust.
MAX_ITEMS = 25
MAX_VALUE = 120


class BumpError(Exception):
    """A state that must stop the bump, with a message for the workflow log."""


@dataclass(frozen=True)
class Release:
    version: str
    url: str
    sha256: str
    # The day AMO got the file, or empty for the pin, which does not record it.
    date: str = ""


def version_key(version: str) -> tuple[int, ...]:
    return tuple(int(part) for part in version.split("."))


# --- the network --------------------------------------------------------------------------------


def request(url: str) -> urllib.request.Request:
    if url != VERSIONS and not re.fullmatch(FILE_URL, url):
        raise BumpError(f"Refusing to fetch anything but uBlock Origin from addons.mozilla.org: {url!r}")
    return urllib.request.Request(url, headers={"User-Agent": USER_AGENT})


class NoRedirects(urllib.request.HTTPRedirectHandler):
    """Fetch's own download follows no redirect either, so a file behind one could not be installed."""

    def redirect_request(self, *args, **kwargs):
        return None


def fetch(url: str) -> bytes:
    opener = urllib.request.build_opener(NoRedirects)
    try:
        with opener.open(request(url), timeout=60) as response:
            data = response.read(MAX_BYTES + 1)
    except http.client.HTTPException as error:
        raise BumpError(f"{url} did not answer in full: {error!r}") from error
    if len(data) > MAX_BYTES:
        raise BumpError(f"{url} is larger than {MAX_BYTES} bytes.")
    return data


Fetch = Callable[[str], bytes]


def json_object(data: bytes, source: str) -> dict:
    try:
        value = json.loads(data.decode("utf-8-sig"))
    except (ValueError, RecursionError) as error:
        raise BumpError(f"{source} is not readable JSON: {type(error).__name__}") from error
    if not isinstance(value, dict):
        raise BumpError(f"{source} is not a JSON object.")
    return value


# --- addons.mozilla.org -------------------------------------------------------------------------


def listed_releases(get: Fetch) -> list[Release]:
    """The stable releases AMO offers to everyone, newest version first."""
    results = json_object(get(VERSIONS), "AMO's list of versions").get("results")
    if not isinstance(results, list) or not results:
        raise BumpError("AMO lists no versions of uBlock Origin.")
    releases = []
    for entry in results:
        try:
            version, file = entry["version"], entry["file"]
            if entry["channel"] != "listed" or file["status"] != "public" or not re.fullmatch(VERSION, version):
                continue
            url, digest, created = file["url"], file["hash"], file["created"]
            valid = (
                re.fullmatch(FILE_URL, url)
                and url.endswith(f"/ublock_origin-{version}.xpi")
                and re.fullmatch(f"sha256:{SHA256}", digest)
                and re.fullmatch(r"\d{4}-\d{2}-\d{2}T[0-9:.]+Z", created)
            )
        except (KeyError, TypeError) as error:
            raise BumpError(f"AMO's list of versions has another form: {error!r}") from error
        if not valid:
            raise BumpError(f"AMO describes {version} in another form: {url!r}, {digest!r}, {created!r}")
        releases.append(Release(version, url, digest.removeprefix("sha256:"), created[:10]))
    return sorted(releases, key=lambda release: version_key(release.version), reverse=True)


def read_manifest(get: Fetch, release: Release, addon_id: str) -> dict:
    """The manifest of a release's file, once that has the release's hash and Fetch's add-on ID."""
    with tempfile.TemporaryDirectory(prefix="ublock-bump-") as folder:
        xpi = Path(folder) / "addon.xpi"
        xpi.write_bytes(get(release.url))
        if hashlib.sha256(xpi.read_bytes()).hexdigest() != release.sha256:
            raise BumpError(f"The file of {release.version} does not match its SHA-256.")
        try:
            with zipfile.ZipFile(xpi) as archive:
                members = [member for member in archive.infolist() if member.filename == "manifest.json"]
                if len(members) != 1 or members[0].file_size > MAX_MANIFEST_BYTES:
                    raise BumpError(f"The file of {release.version} has no single manifest.json of a sensible size.")
                with archive.open(members[0]) as source:
                    data = source.read(MAX_MANIFEST_BYTES + 1)
        # An encrypted or unknown compression raises the last two.
        except (zipfile.BadZipFile, zlib.error, EOFError, RuntimeError, NotImplementedError) as error:
            raise BumpError(f"The file of {release.version} is not a readable add-on: {error}") from error
    manifest = json_object(data, f"The manifest of {release.version}")
    found = (gecko(manifest).get("id"), manifest.get("version"))
    if found != (addon_id, release.version):
        raise BumpError(f"The file of {release.version} says it is {found[0]!r} {found[1]!r}.")
    return manifest


# --- the manifests ------------------------------------------------------------------------------


def gecko(manifest: dict, key: str = "gecko") -> dict:
    settings = manifest.get("browser_specific_settings")
    value = settings.get(key) if isinstance(settings, dict) else None
    return value if isinstance(value, dict) else {}


def items(value: object) -> set[str]:
    """A list of strings as a set. Anything else is kept as JSON, so that it shows up as a change."""
    if value is None:
        return set()
    values = value if isinstance(value, list) else [value]
    return {item if isinstance(item, str) else json.dumps(item) for item in values}


def content_scripts(manifest: dict) -> list[tuple[set[str], dict]]:
    """Each content script's pages, and what else decides where it runs, such as `exclude_matches`."""
    scripts = manifest.get("content_scripts")
    return [
        (items(script.get("matches")), {k: v for k, v in script.items() if k not in ("matches", "js", "css", "run_at")})
        for script in (scripts if isinstance(scripts, list) else [])
        if isinstance(script, dict)
    ]


def wider_scripts(old: dict, new: dict) -> list[dict]:
    """The new content scripts' limits that no old script had for the same pages."""
    before = content_scripts(old)
    return [
        limits
        for pages, limits in content_scripts(new)
        if not any(limits == old_limits and pages <= old_pages for old_pages, old_limits in before)
    ]


def access(manifest: dict) -> dict[str, set[str]]:
    """What the add-on may do, by the kind of permission."""
    collection = gecko(manifest).get("data_collection_permissions")
    collection = collection if isinstance(collection, dict) else {}
    return {
        "permission": items(manifest.get("permissions")),
        "host permission": items(manifest.get("host_permissions")),
        "optional permission": items(manifest.get("optional_permissions")),
        "optional host permission": items(manifest.get("optional_host_permissions")),
        "content script match": set().union(*(pages for pages, _ in content_scripts(manifest))),
        "data collection": items(collection.get("required")),
        "optional data collection": items(collection.get("optional")),
    }


# Described in full apart from the other changes, or expected to change.
DESCRIBED = {
    "version",
    "permissions",
    "host_permissions",
    "optional_permissions",
    "optional_host_permissions",
    "browser_specific_settings.gecko.data_collection_permissions.required",
    "browser_specific_settings.gecko.data_collection_permissions.optional",
}


def flatten(value: object, path: str = "") -> dict[str, str]:
    """Every value of the manifest as JSON, by its dotted path. Lists stay whole."""
    if not isinstance(value, dict) or not value:
        return {path: json.dumps(value, sort_keys=True)}
    flat = {}
    for key, child in value.items():
        flat.update(flatten(child, f"{path}.{key}" if path else key))
    return flat


def supported(manifest: dict, end: str) -> str | None:
    """The lowest (`min`) or highest (`max`) Gecko the add-on accepts on Android."""
    key = f"strict_{end}_version"
    value = gecko(manifest, "gecko_android").get(key, gecko(manifest).get(key))
    return None if value is None else str(value)


def refuses(manifest: dict, geckoview: str) -> str | None:
    """Why the GeckoView Fetch ships would not install the add-on, or None."""
    ours = version_key(geckoview)
    for end, name in (("min", "minimum"), ("max", "maximum")):
        limit = supported(manifest, end)
        if limit is None or limit == "*":
            continue
        numbers = re.match(r"\d{1,9}(?:\.\d{1,9})*", limit)
        if not numbers:
            return f"its {name} Gecko version, {code(limit)}, cannot be read"
        parts = version_key(numbers[0])
        # A maximum such as 162.* covers every 162.
        if (end == "min" and parts > ours) or (end == "max" and ours[: len(parts)] > parts):
            return f"its {name} Gecko version is {code(limit)}, and Fetch ships GeckoView {geckoview}"
    return None


# --- the bump -----------------------------------------------------------------------------------


def find(text: str, pattern: str, path: str) -> re.Match:
    matches = list(re.finditer(pattern, text))
    if len(matches) != 1:
        raise BumpError(f"Expected exactly one match in {path}, found {len(matches)}: {pattern}")
    return matches[0]


def pinned_release(text: str) -> Release:
    release = Release(*(find(text, pattern, PIN)[1] for pattern in (PIN_VERSION, PIN_URL, PIN_SHA256)))
    if not release.url.endswith(f"/ublock_origin-{release.version}.xpi"):
        raise BumpError(f"{PIN} pins {release.version} with the file of another version: {release.url}")
    return release


def move_pin(text: str, release: Release) -> str:
    for pattern, value in ((PIN_VERSION, release.version), (PIN_URL, release.url), (PIN_SHA256, release.sha256)):
        match = find(text, pattern, PIN)
        text = text[: match.start(1)] + value + text[match.end(1) :]
    return text


@dataclass
class Bump:
    old: Release
    new: Release
    # Releases between the two, newest first.
    skipped: list[Release]
    # None when the pinned file could not be read any more, for the reason in `problem`.
    old_manifest: dict | None
    manifest: dict
    geckoview: str
    problem: str = ""
    # Whether AMO still offers exactly the pinned file.
    pin_listed: bool = True

    @property
    def title(self) -> str:
        return f"chore(engine): bump uBlock Origin to {self.new.version}"


def prepare(root: Path, get: Fetch) -> tuple[Release, Bump | None]:
    """The pinned release, and the bump to the newest one; None when nothing newer is listed."""
    source = (root / PIN).read_text(encoding="utf-8")
    old, addon_id = pinned_release(source), find(source, ADDON_ID, PIN)[1]
    geckoview = find((root / CATALOG).read_text(encoding="utf-8"), GECKOVIEW, CATALOG)[1]

    releases = listed_releases(get)
    pin_listed = any((r.version, r.url, r.sha256) == (old.version, old.url, old.sha256) for r in releases)
    newer = [release for release in releases if version_key(release.version) > version_key(old.version)]
    if not newer:
        if not pin_listed:
            # New installs of Fetch may get no ad blocker then, so this must not pass as up to date.
            raise BumpError(f"AMO no longer lists the pinned file of {old.version}, and nothing newer.")
        return old, None

    new, skipped = newer[0], newer[1:]
    manifest = read_manifest(get, new, addon_id)
    old_manifest, problem = None, ""
    try:
        old_manifest = read_manifest(get, old, addon_id)
    # A withdrawn pin makes the bump more urgent, so it is proposed without the comparison.
    except (BumpError, OSError) as error:
        problem = type(error).__name__ if isinstance(error, OSError) else str(error)
    return old, Bump(old, new, skipped, old_manifest, manifest, geckoview, problem, pin_listed)


# --- the pull request body ----------------------------------------------------------------------


def code(value: str) -> str:
    """Text from the add-on as a code span it cannot break out of, so it is never Markdown."""
    text = re.sub(r"[^\x20-\x7e]|`", "?", value)
    if len(text) > MAX_VALUE:
        text = text[:MAX_VALUE] + "..."
    return f"`{text}`" if text.strip() else "(blank)"


def capped(lines: list[str]) -> list[str]:
    if len(lines) <= MAX_ITEMS:
        return lines
    return [*lines[:MAX_ITEMS], f"- **{len(lines) - MAX_ITEMS} more are not shown**: compare the manifests by hand"]


def warning(text: str) -> list[str]:
    return ["> [!WARNING]", f"> {text}", ""]


def render_access(bump: Bump) -> list[str]:
    new = access(bump.manifest)
    if bump.old_manifest is None:
        lines = warning(
            f"**The permissions could not be compared**, as the pinned file could not be read "
            f"({code(bump.problem)}). These are all of {bump.new.version}'s; the owner decides on any new one."
        )
        return lines + capped([f"- {kind}: {code(item)}" for kind in new for item in sorted(new[kind])])
    old = access(bump.old_manifest)
    added = [f"- Added {kind}: {code(item)}" for kind in new for item in sorted(new[kind] - old[kind])]
    added += [
        f"- Added a content script for other pages, or with other limits: {code(json.dumps(limits, sort_keys=True))}. "
        "Compare `content_scripts` in the two manifests"
        for limits in wider_scripts(bump.old_manifest, bump.manifest)
    ]
    removed = [f"- Removed {kind}: {code(item)}" for kind in new for item in sorted(old[kind] - new[kind])]
    if not added and not removed:
        return [f"None added or removed since {bump.old.version}, data collection and the pages its scripts run in included."]
    lines = []
    if added:
        lines += warning("**It asks for more than the pinned release.** Fetch grants it without asking the user, so the owner decides.")
    return lines + capped(added) + capped(removed)


def render_gecko(bump: Bump) -> list[str]:
    minimum = supported(bump.manifest, "min")
    text = f"Needs Gecko {code(minimum)} or newer" if minimum else "Names no minimum Gecko version"
    if bump.old_manifest is not None:
        before = supported(bump.old_manifest, "min")
        if before == minimum:
            text += ", as before"
        else:
            text += f" ({code(before)} before)" if before else " (none named before)"
    lines = [f"{text}. Fetch ships GeckoView {bump.geckoview}."]
    reason = refuses(bump.manifest, bump.geckoview)
    if reason:
        lines += ["", *warning(f"**Do not merge yet: Fetch's GeckoView would refuse this release**, as {reason}.")]
    return lines


def render_changes(bump: Bump) -> list[str]:
    lines = []
    if bump.manifest.get("incognito") == "not_allowed":
        lines += warning("**It no longer runs in private tabs** (`incognito`), where Fetch promises ad blocking.")
    if bump.old_manifest is None:
        return [*lines, "Not compared, as the pinned file could not be read."]
    old, new = flatten(bump.old_manifest), flatten(bump.manifest)
    changes = []
    for path in sorted((old.keys() | new.keys()) - DESCRIBED):
        if old.get(path) == new.get(path):
            continue
        if path not in old:
            changes.append(f"- Added {code(path)}: {code(new[path])}")
        elif path not in new:
            changes.append(f"- Removed {code(path)}, which was {code(old[path])}")
        elif max(len(old[path]), len(new[path])) > MAX_VALUE:
            changes.append(f"- Changed {code(path)}, too long to show here")
        else:
            changes.append(f"- Changed {code(path)} from {code(old[path])} to {code(new[path])}")
    return lines + (capped(changes) or ["None."])


def render_body(bump: Bump) -> str:
    old, new = bump.old, bump.new

    def notes(release: Release) -> str:
        return f"[{release.version}]({UPSTREAM}/releases/tag/{release.version}) ({release.date})"

    lines = [
        "## Change",
        "",
        f"Moves the uBlock Origin release that Fetch installs from {old.version} to **{new.version}**, "
        f"published on addons.mozilla.org on {new.date}. "
        "A Fetch with this downloads it when its engine starts; an installed copy usually stays in use until the start after that.",
        "",
        f"- Release notes: {notes(new)}",
    ]
    if bump.skipped:
        lines.append(f"- Also includes: {', '.join(map(notes, bump.skipped[:MAX_ITEMS]))}")
    lines += [
        f"- [Source changes since {old.version}]({UPSTREAM}/compare/{old.version}...{new.version})",
        f"- The pinned [file]({new.url}) matches the SHA-256 that addons.mozilla.org states and has the add-on ID Fetch expects.",
        "",
    ]
    if not bump.pin_listed:
        lines += warning(
            f"**addons.mozilla.org no longer lists the pinned file of {old.version}**, so new installs of Fetch "
            "may get no ad blocker until this is released."
        )
    lines += ["### Permissions", "", *render_access(bump), ""]
    lines += ["### Gecko version", "", *render_gecko(bump), ""]
    lines += ["### Other changes to the manifest", "", *render_changes(bump)]
    # The workflow adds Validation (the check's result) and Review notes after this.
    return "\n".join(lines).rstrip() + "\n"


def write_outputs(values: dict[str, str]) -> None:
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            output.writelines(f"{key}={value}\n" for key, value in values.items())
    for key, value in values.items():
        print(f"{key}={value}")


def main(argv: list[str], get: Fetch = fetch) -> int:
    parser = argparse.ArgumentParser(prog="ublock-bump.py", description=__doc__.split("\n")[0])
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1], help="the checkout to update")
    parser.add_argument("--write", action="store_true", help="update the checkout's pin")
    parser.add_argument("--body", type=Path, help="write the pull request body here")
    args = parser.parse_args(argv)

    pinned, bump = prepare(args.root, get)
    if bump is None:
        print(f"uBlock Origin {pinned.version} is the newest stable release.")
        write_outputs({"version": pinned.version, "title": ""})
        return 0
    if args.write:
        path = args.root / PIN
        path.write_text(move_pin(path.read_text(encoding="utf-8"), bump.new), encoding="utf-8")
    if args.body:
        args.body.write_text(render_body(bump), encoding="utf-8")
    write_outputs({"version": bump.new.version, "title": bump.title})
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except (BumpError, OSError) as error:
        print(error, file=sys.stderr)
        sys.exit(1)
