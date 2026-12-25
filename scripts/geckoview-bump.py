#!/usr/bin/env python3
"""Finds a newer stable GeckoView on maven.mozilla.org and prepares Fetch's bump to it.

.github/workflows/geckoview-bump.yml runs it weekly. It reads the version catalog, picks the
newest release of org.mozilla.geckoview:geckoview newer than the pinned one, reads that
release's POM (the kotlin-stdlib it is compiled against) and AAR metadata (minCompileSdk), and
writes the pull request body's Change section with what else the bump needs
(docs/rules/builds.md).

    geckoview-bump.py --toml gradle/libs.versions.toml [--write] [--body FILE]
    geckoview-bump.py --toml gradle/libs.versions.toml --set VERSION

`--set` writes a version already chosen, without the network. Outputs (to GITHUB_OUTPUT when
set): `current`, `version` (empty when Fetch is up to date) and `compatible`.
"""

from __future__ import annotations

import argparse
import io
import os
import re
import sys
import urllib.request
import xml.etree.ElementTree as ElementTree
import zipfile
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

MAVEN = "https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview"
# Release builds of the `geckoview` artifact are MAJOR.MINOR.BUILDID (a 14-digit timestamp);
# beta and nightly are separate artifacts, so anything else here is not a stable release.
VERSION_PATTERN = re.compile(r"(0|[1-9]\d*)\.(0|[1-9]\d*)\.(\d{14})")
USER_AGENT = "geckoview-bump (+https://github.com)"
POM_NAMESPACE = "{http://maven.apache.org/POM/4.0.0}"
AAR_METADATA = "META-INF/com/android/build/gradle/aar-metadata.properties"


class BumpError(Exception):
    """A state that must stop the bump, with a message for the workflow log."""


def version_key(version: str) -> tuple[int, int, int]:
    match = VERSION_PATTERN.fullmatch(version)
    if not match:
        raise BumpError(f"Not a GeckoView release version: {version!r}")
    return int(match[1]), int(match[2]), int(match[3])


def parse_metadata(xml: str) -> list[str]:
    """The release versions listed in maven-metadata.xml, in no particular order."""
    root = ElementTree.fromstring(xml)
    versions = [node.text or "" for node in root.iterfind("./versioning/versions/version")]
    return [version for version in versions if VERSION_PATTERN.fullmatch(version)]


def newest_after(versions: list[str], current: str) -> str | None:
    floor = version_key(current)
    newer = [version for version in versions if version_key(version) > floor]
    return max(newer, key=version_key) if newer else None


# --- the version catalog ------------------------------------------------------------------------


def catalog_versions(toml: str) -> dict[str, str]:
    """The simple `name = "value"` entries of the catalog's [versions] table."""
    section = re.search(r"^\[versions\]\s*$(.*?)(?=^\[|\Z)", toml, re.M | re.S)
    if not section:
        raise BumpError("The version catalog has no [versions] table.")
    return dict(re.findall(r'^([A-Za-z][\w-]*)\s*=\s*"([^"\n]*)"\s*(?:#.*)?$', section[1], re.M))


def set_catalog_version(toml: str, key: str, value: str) -> str:
    pattern = re.compile(rf'^({re.escape(key)}\s*=\s*")[^"\n]*(")', re.M)
    if len(pattern.findall(toml)) != 1:
        raise BumpError(f"Expected exactly one `{key} = \"...\"` line in the version catalog.")
    return pattern.sub(lambda match: f"{match[1]}{value}{match[2]}", toml)


# --- the release's requirements -----------------------------------------------------------------


def pom_kotlin(pom: str) -> str | None:
    """The kotlin-stdlib version the POM depends on, the one GeckoView is compiled against."""
    root = ElementTree.fromstring(pom)
    for dependency in root.iter(f"{POM_NAMESPACE}dependency"):
        group = dependency.findtext(f"{POM_NAMESPACE}groupId")
        artifact = dependency.findtext(f"{POM_NAMESPACE}artifactId")
        if group == "org.jetbrains.kotlin" and artifact == "kotlin-stdlib":
            return (dependency.findtext(f"{POM_NAMESPACE}version") or "").strip() or None
    return None


def parse_properties(text: str) -> dict[str, str]:
    values = {}
    for line in text.splitlines():
        line = line.strip()
        if line and not line.startswith(("#", "!")) and "=" in line:
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip()
    return values


def min_compile_sdk(properties: dict[str, str]) -> tuple[int, int] | None:
    if not properties.get("minCompileSdk", "").isdigit():
        return None
    minor = properties.get("minCompileMinorSdk", "0")
    return int(properties["minCompileSdk"]), int(minor) if minor.isdigit() else 0


def numeric_version(version: str) -> tuple[int, ...]:
    """Kotlin's release numbers for comparison; a pre-release suffix counts as its release."""
    match = re.match(r"(\d+(?:\.\d+)*)", version)
    if not match:
        raise BumpError(f"Unreadable version: {version!r}")
    parts = tuple(int(part) for part in match[1].split("."))
    return parts + (0,) * (3 - len(parts))


@dataclass
class Requirements:
    kotlin: str | None
    compile_sdk: tuple[int, int] | None
    problems: list[str]


def compatibility(catalog: dict[str, str], requirements: Requirements) -> tuple[list[str], list[str]]:
    """What the bump needs beyond the version line: (actions, checks that passed)."""
    actions: list[str] = list(requirements.problems)
    passed: list[str] = []
    kotlin = catalog.get("kotlin")
    if requirements.kotlin is None:
        actions.append("The POM names no `kotlin-stdlib`; check which Kotlin this GeckoView needs.")
    elif kotlin is None:
        actions.append("The version catalog has no `kotlin` version to compare.")
    elif numeric_version(requirements.kotlin) > numeric_version(kotlin):
        actions.append(
            f"GeckoView is compiled against `kotlin-stdlib` {requirements.kotlin}, newer than Fetch's "
            f"Kotlin {kotlin}. Raise `kotlin` (and the Compose compiler with it) to at least "
            f"{requirements.kotlin} in this PR, and check KSP."
        )
    else:
        passed.append(f"`kotlin-stdlib` {requirements.kotlin}: Fetch's Kotlin {kotlin} is at or above it.")
    if requirements.compile_sdk is None:
        if not requirements.problems:
            actions.append("The AAR declares no `minCompileSdk`; check the compileSdk it needs.")
    else:
        try:
            current = (int(catalog["compileSdk"]), int(catalog.get("compileSdkMinor", "0")))
        except (KeyError, ValueError):
            current = None
        needed = "{}.{}".format(*requirements.compile_sdk)
        if current is None:
            actions.append(f"The AAR needs compileSdk {needed}; the catalog's compileSdk is unreadable.")
        elif requirements.compile_sdk > current:
            actions.append(
                f"The AAR declares `minCompileSdk` {needed}, above Fetch's compileSdk "
                f"{current[0]}.{current[1]}. Raise `compileSdk`/`compileSdkMinor`, install "
                f"`platforms;android-{needed}` in `ci.yml`, `e2e.yml`, `release.yml`, `geckoview-bump.yml`, "
                "`darkreader-bump.yml` and `ublock-bump.yml`, and update ADR 0001."
            )
        else:
            passed.append(f"`minCompileSdk` {needed}: Fetch compiles against {current[0]}.{current[1]}.")
    return actions, passed


class RangeReader(io.RawIOBase):
    """A seekable view of a remote file through HTTP range requests, so reading the AAR's
    metadata entry fetches its zip directory and one entry instead of ~250 MB."""

    def __init__(self, url: str, open_url: Callable = urllib.request.urlopen):
        self.url, self.open_url, self.position = url, open_url, 0
        with open_url(request(url, method="HEAD"), timeout=60) as response:
            self.size = int(response.headers["Content-Length"])

    def readable(self) -> bool:
        return True

    def seekable(self) -> bool:
        return True

    def tell(self) -> int:
        return self.position

    def seek(self, offset: int, whence: int = io.SEEK_SET) -> int:
        base = {io.SEEK_SET: 0, io.SEEK_CUR: self.position, io.SEEK_END: self.size}[whence]
        self.position = base + offset
        return self.position

    def readinto(self, buffer) -> int:
        if self.position >= self.size:
            return 0
        end = min(self.size, self.position + len(buffer)) - 1
        ranged = request(self.url, headers={"Range": f"bytes={self.position}-{end}"})
        with self.open_url(ranged, timeout=60) as response:
            if response.status != 206:
                raise BumpError(f"{self.url} does not serve byte ranges.")
            data = response.read(len(buffer))
        if not data:
            raise BumpError(f"{self.url} ended early.")
        buffer[: len(data)] = data
        self.position += len(data)
        return len(data)


def request(url: str, method: str = "GET", headers: dict | None = None) -> urllib.request.Request:
    if not url.startswith(MAVEN + "/"):
        raise BumpError(f"Refusing to fetch outside GeckoView's Maven directory: {url}")
    return urllib.request.Request(url, method=method, headers={"User-Agent": USER_AGENT, **(headers or {})})


def fetch_text(url: str) -> str:
    with urllib.request.urlopen(request(url), timeout=60) as response:
        return response.read().decode("utf-8")


def fetch_aar_metadata(url: str) -> str:
    with zipfile.ZipFile(io.BufferedReader(RangeReader(url), 1 << 16)) as aar:
        return aar.read(AAR_METADATA).decode("utf-8")


def requirements_of(version: str, text: Callable[[str], str], aar: Callable[[str], str]) -> Requirements:
    base = f"{MAVEN}/{version}/geckoview-{version}"
    kotlin = pom_kotlin(text(f"{base}.pom"))
    problems = []
    try:
        compile_sdk = min_compile_sdk(parse_properties(aar(f"{base}.aar")))
    # Whatever goes wrong here (a CDN without byte ranges or lengths, a changed AAR layout), the
    # bump is still worth proposing; CI's build checks compileSdk anyway.
    except Exception as error:  # noqa: BLE001
        compile_sdk = None
        problems.append(f"Could not read the AAR's `minCompileSdk` ({error}); CI's build will tell.")
    return Requirements(kotlin, compile_sdk, problems)


def render_body(current: str, version: str, actions: list[str], passed: list[str]) -> str:
    major_changed = version_key(version)[0] != version_key(current)[0]
    lines = [
        "## Change",
        "",
        f"Bumps GeckoView from `{current}` to `{version}`, the newest stable release on "
        "maven.mozilla.org. GeckoView releases carry Firefox's security fixes "
        "([advisories](https://www.mozilla.org/security/advisories/)).",
        "",
    ]
    if major_changed:
        lines += [
            f"This is a new major ({version_key(version)[0]}): read the "
            "[API changelog](https://firefox-source-docs.mozilla.org/mobile/android/geckoview/consumer/"
            "api-changelog.html) and update the comments that name GeckoView "
            f"{version_key(current)[0]} (`gradle/libs.versions.toml`, ADR 0001, `ci.yml`, `release.yml`, "
            "`geckoview-bump.yml`, `darkreader-bump.yml`, `ublock-bump.yml`).",
            "",
        ]
    lines += ["### Compatibility", ""]
    if actions:
        lines += ["**Needs attention before merging:**", "", *[f"- {action}" for action in actions], ""]
    else:
        lines += ["No other change is needed.", ""]
    lines += [*[f"- {item}" for item in passed], ""] if passed else []
    # The workflow adds Validation (the check's result) and Review notes after this.
    return "\n".join(lines).rstrip("\n") + "\n"


def write_outputs(values: dict[str, str]) -> None:
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            output.writelines(f"{key}={value}\n" for key, value in values.items())
    for key, value in values.items():
        print(f"{key}={value}")


def main(argv: list[str], text: Callable[[str], str] = fetch_text, aar: Callable[[str], str] = fetch_aar_metadata) -> int:
    parser = argparse.ArgumentParser(prog="geckoview-bump.py", description=__doc__.split("\n")[0])
    parser.add_argument("--toml", required=True, type=Path)
    parser.add_argument("--write", action="store_true", help="update the catalog to the new version")
    parser.add_argument("--body", type=Path, help="write the pull request body here")
    parser.add_argument("--set", metavar="VERSION", help="write this version without the network")
    args = parser.parse_args(argv)

    toml = args.toml.read_text(encoding="utf-8")
    catalog = catalog_versions(toml)
    current = catalog.get("geckoview")
    if current is None:
        raise BumpError("The version catalog has no `geckoview` version.")
    version_key(current)
    if args.set is not None:
        version_key(args.set)
        args.toml.write_text(set_catalog_version(toml, "geckoview", args.set), encoding="utf-8")
        write_outputs({"current": current, "version": args.set})
        return 0

    version = newest_after(parse_metadata(text(f"{MAVEN}/maven-metadata.xml")), current)
    if version is None:
        print(f"GeckoView {current} is the newest stable release.")
        write_outputs({"current": current, "version": "", "compatible": "true"})
        return 0
    actions, passed = compatibility(catalog, requirements_of(version, text, aar))
    if args.write:
        args.toml.write_text(set_catalog_version(toml, "geckoview", version), encoding="utf-8")
    if args.body:
        args.body.write_text(render_body(current, version, actions, passed), encoding="utf-8")
    write_outputs({"current": current, "version": version, "compatible": "false" if actions else "true"})
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except (BumpError, OSError, ElementTree.ParseError) as error:
        print(error, file=sys.stderr)
        sys.exit(1)
