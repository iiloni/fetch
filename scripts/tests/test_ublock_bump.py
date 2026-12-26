"""Tests for scripts/ublock-bump.py, the weekly uBlock Origin bump's helper, and for the step of its
workflow that commits the result. No network, and no uBlock Origin: its add-on is GPL-3.0, so the
ones here are made up (ADR 0004)."""

import copy
import hashlib
import http.client
import importlib.util
import io
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
import urllib.error
import warnings
import zipfile
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts" / "ublock-bump.py"
spec = importlib.util.spec_from_file_location("ublock_bump", SCRIPT)
bump = importlib.util.module_from_spec(spec)
# Dataclasses look their module up in sys.modules while it executes (Python 3.14 needs it).
sys.modules[spec.name] = bump
spec.loader.exec_module(bump)

try:
    import yaml
except ImportError:  # pragma: no cover - depends on the host
    yaml = None
    if os.environ.get("GITHUB_ACTIONS") == "true":
        raise

ADDON_ID = "uBlock0@raymondhill.net"
OLD, NEW = "1.77.4", "1.78.2"


def manifest(version, **changes):
    value = {
        "manifest_version": 2,
        "name": "Made up",
        "version": version,
        "permissions": ["storage", "<all_urls>"],
        "content_scripts": [{"js": ["a.js"], "matches": ["https://*/*"]}],
        "browser_specific_settings": {
            "gecko": {
                "id": ADDON_ID,
                "strict_min_version": "115.0",
                "data_collection_permissions": {"required": ["none"]},
            },
            "gecko_android": {"strict_min_version": "115.0"},
        },
    }
    value.update(changes)
    return value


def with_gecko(version, key="gecko", **changes):
    value = manifest(version)
    value["browser_specific_settings"][key].update(changes)
    return value


def xpi(*members):
    buffer = io.BytesIO()
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")  # Duplicate names, which one test needs.
        with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as archive:
            for name, data in members:
                # A fixed date: by default the current time goes in, and with it into the checksum.
                member = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
                archive.writestr(member, data, compress_type=zipfile.ZIP_DEFLATED)
    return buffer.getvalue()


def file_url(version, number=None):
    number = number or 1 + int(version.replace(".", ""))
    return f"https://addons.mozilla.org/firefox/downloads/file/{number}/ublock_origin-{version}.xpi"


class Amo:
    """addons.mozilla.org, with made-up add-ons."""

    def __init__(self, *manifests):
        self.files, self.entries, self.requests = {}, [], []
        for value in manifests or (manifest(NEW), manifest(OLD)):
            self.add(value["version"], xpi(("manifest.json", json.dumps(value))))

    def add(self, version, data):
        self.files[file_url(version)] = data
        self.entries.append(
            {
                "channel": "listed",
                "version": version,
                "file": {
                    "status": "public",
                    "url": file_url(version),
                    "hash": f"sha256:{hashlib.sha256(data).hexdigest()}",
                    "created": "2026-12-23T14:30:47Z",
                },
            }
        )

    def entry(self, version):
        return next(entry for entry in self.entries if entry["version"] == version)

    def withdraw(self, version):
        self.entries.remove(self.entry(version))
        del self.files[file_url(version)]

    def __call__(self, url):
        self.requests.append(url)
        if url == bump.VERSIONS:
            return json.dumps({"results": self.entries}).encode()
        if url not in self.files:
            raise urllib.error.HTTPError(url, 404, "Not Found", None, None)
        return self.files[url]


class CheckoutTest(unittest.TestCase):
    """A copy of the files the bump reads, with a made-up pin, so later bumps of the real one do not
    change what these tests see."""

    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)
        self.checkout = self.root / "checkout"
        for path in (bump.PIN, bump.CATALOG):
            (self.checkout / path).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / path, self.checkout / path)
        catalog = self.checkout / bump.CATALOG
        text = catalog.read_text()
        match = bump.find(text, bump.GECKOVIEW, bump.CATALOG)
        catalog.write_text(text.replace(match[0], '\ngeckoview = "162.0.20261214154921"\n'))
        self.pin(OLD)
        self.output = self.root / "output"
        self.body = self.root / "body.md"
        patcher = mock.patch.dict(os.environ, {"GITHUB_OUTPUT": str(self.output)})
        patcher.start()
        self.addCleanup(patcher.stop)

    def pin(self, version, amo=None):
        entry = (amo or Amo(manifest(version))).entry(version)
        release = bump.Release(version, entry["file"]["url"], entry["file"]["hash"].removeprefix("sha256:"))
        path = self.checkout / bump.PIN
        path.write_text(bump.move_pin(path.read_text(), release))
        self.before = path.read_text()

    def source(self):
        return (self.checkout / bump.PIN).read_text()

    def run_bump(self, amo, *args):
        """Runs the helper with --write and returns its outputs."""
        self.output.write_text("")
        with mock.patch("sys.stdout", io.StringIO()):
            bump.main(["--root", str(self.checkout), "--body", str(self.body), *(args or ["--write"])], get=amo)
        return dict(line.split("=", 1) for line in self.output.read_text().splitlines())

    def body_for(self, *manifests):
        """The body for these manifests, the last of which is the pinned release's."""
        amo = Amo(*manifests)
        self.pin(OLD, amo)
        self.run_bump(amo, "--root", str(self.checkout))
        return self.body.read_text()


class MadeUpAddOnTest(unittest.TestCase):
    def test_the_same_add_on_has_the_same_checksum_at_any_time(self):
        builds = []
        for now in (1_800_000_000, 1_800_000_060):
            with mock.patch("time.time", return_value=now):
                builds.append(xpi(("manifest.json", "{}")))
        self.assertEqual(*builds)


class RealFilesTest(unittest.TestCase):
    def test_the_pin_the_id_and_geckoview_are_found(self):
        source = (ROOT / bump.PIN).read_text()
        bump.pinned_release(source)
        self.assertEqual(bump.find(source, bump.ADDON_ID, bump.PIN)[1], ADDON_ID)
        bump.find((ROOT / bump.CATALOG).read_text(), bump.GECKOVIEW, bump.CATALOG)


class BumpTest(CheckoutTest):
    def test_moves_the_three_values_together_and_nothing_else(self):
        amo = Amo()
        outputs = self.run_bump(amo)
        self.assertEqual(outputs, {"version": NEW, "title": f"chore(engine): bump uBlock Origin to {NEW}"})
        digest = hashlib.sha256(amo.files[file_url(NEW)]).hexdigest()
        self.assertEqual(bump.pinned_release(self.source()), bump.Release(NEW, file_url(NEW), digest))
        old, new = self.before.splitlines(), self.source().splitlines()
        self.assertEqual(len(old), len(new))
        self.assertEqual(sum(a != b for a, b in zip(old, new)), 3)

    def test_nothing_to_do_when_up_to_date(self):
        amo = Amo(manifest(OLD), manifest("1.9.9"))
        self.assertEqual(self.run_bump(amo), {"version": OLD, "title": ""})
        self.assertEqual(self.source(), self.before)
        self.assertFalse(self.body.exists())
        self.assertEqual(amo.requests, [bump.VERSIONS])

    def test_takes_the_newest_by_number_whatever_the_order(self):
        amo = Amo(manifest("1.78.9"), manifest("1.78.10"), manifest(OLD))
        self.assertEqual(self.run_bump(amo)["version"], "1.78.10")
        self.assertIn("Also includes: [1.78.9]", self.body.read_text())

    def test_skips_what_is_not_a_public_listed_stable_release(self):
        amo = Amo(manifest(OLD))
        for version in ("1.79.0.1", "1.79.0b1", "1.79.0rc2", "1.79"):
            amo.entries.append({**copy.deepcopy(amo.entry(OLD)), "version": version})
        for version, change in (("1.80.0", {"channel": "unlisted"}), ("1.81.0", {"file": {"status": "disabled"}})):
            amo.entries.append({**copy.deepcopy(amo.entry(OLD)), "version": version, **change})
        self.assertEqual(self.run_bump(amo), {"version": OLD, "title": ""})

    def test_without_write_only_the_body_is_written(self):
        self.run_bump(Amo(), "--root", str(self.checkout))
        self.assertEqual(self.source(), self.before)
        self.assertTrue(self.body.read_text().startswith("## Change\n"))

    def test_leaves_no_add_on_behind(self):
        folder = self.root / "tmp"
        folder.mkdir()
        with mock.patch.object(tempfile, "tempdir", str(folder)):
            self.run_bump(Amo())
        self.assertEqual(list(folder.iterdir()), [])
        self.assertEqual([path for path in self.root.rglob("*") if path.suffix == ".xpi"], [])

    def test_a_withdrawn_pin_is_replaced_and_said(self):
        amo = Amo()
        amo.withdraw(OLD)
        self.assertEqual(self.run_bump(amo)["version"], NEW)
        body = self.body.read_text()
        self.assertIn("no longer lists the pinned file", body)
        self.assertIn("permissions could not be compared", body)
        self.assertIn("- permission: `storage`", body)
        self.assertIn("Not compared", body)

    def test_a_withdrawn_pin_with_nothing_newer_is_an_error(self):
        amo = Amo(manifest("1.77.2"))
        with self.assertRaisesRegex(bump.BumpError, "no longer lists"):
            self.run_bump(amo)

    def test_refuses_a_pin_that_disagrees_or_is_not_found(self):
        path = self.checkout / bump.PIN
        for text in (
            self.before.replace(f'version = "{OLD}"', 'version = "1.77.2"'),
            self.before.replace(f'version = "{OLD}"', f'release = "{OLD}"'),
            self.before + self.before,
        ):
            path.write_text(text)
            with self.assertRaises(bump.BumpError):
                self.run_bump(Amo())
            self.assertEqual(path.read_text(), text)


class AmoAnswersTest(CheckoutTest):
    def assert_refused(self, amo, message):
        with self.assertRaisesRegex(bump.BumpError, message):
            self.run_bump(amo)
        self.assertEqual(self.source(), self.before)
        self.assertFalse(self.body.exists())

    def test_refuses_a_file_that_does_not_match_amos_hash(self):
        amo = Amo()
        amo.files[file_url(NEW)] += b"x"
        self.assert_refused(amo, "does not match its SHA-256")

    def test_refuses_another_add_on_or_version(self):
        self.assert_refused(Amo(with_gecko(NEW, id="other@example.com"), manifest(OLD)), "says it is 'other@example.com'")
        amo = Amo(manifest(OLD))
        amo.add(NEW, xpi(("manifest.json", json.dumps(manifest("1.78.1")))))
        self.assert_refused(amo, "says it is .* '1.78.1'")

    def test_refuses_unreadable_add_ons(self):
        good = json.dumps(manifest(NEW))
        for data, message in (
            (b"not a zip", "not a readable add-on"),
            (xpi(("other.json", good)), "no single manifest.json"),
            (xpi(("manifest.json", good), ("manifest.json", good)), "no single manifest.json"),
            (xpi(("manifest.json", " " * (bump.MAX_MANIFEST_BYTES + 1))), "no single manifest.json"),
            (xpi(("manifest.json", "{")), "not readable JSON"),
            (xpi(("manifest.json", "[" * 200_000)), "not readable JSON"),
            (xpi(("manifest.json", "[]")), "not a JSON object"),
            (xpi(("manifest.json", '{"browser_specific_settings": []}')), "says it is None"),
        ):
            with self.subTest(data=data[:40]):
                amo = Amo(manifest(OLD))
                amo.add(NEW, data)
                self.assert_refused(amo, message)

    def test_refuses_values_of_another_form(self):
        for key, value in (
            ("url", "https://example.com/ublock_origin-1.78.2.xpi"),
            ("url", file_url(NEW).replace("https:", "http:")),
            ("url", file_url("1.78.0")),
            ("url", file_url(NEW) + '"\n'),
            ("url", file_url(NEW).replace("/file/", "/file/../")),
            ("hash", "sha1:" + "a" * 40),
            ("hash", "sha256:" + "a" * 63),
            ("hash", "sha256:" + "a" * 64 + "\n"),
            ("created", "today](https://example.com)"),
        ):
            with self.subTest(key=key, value=value):
                amo = Amo()
                amo.entry(NEW)["file"][key] = value
                self.assert_refused(amo, "in another form")

    def test_refuses_lists_of_another_form(self):
        for answer in (b"", b"[]", b"{}", b'{"results": []}', b'{"results": [1]}', b'{"results": [{"channel": "listed"}]}'):
            with self.subTest(answer), self.assertRaises(bump.BumpError):
                bump.listed_releases(lambda url: answer)


class BodyTest(CheckoutTest):
    def test_says_what_it_is_and_links_the_release_notes(self):
        body = self.body_for()
        self.assertIn(f"from {OLD} to **{NEW}**, published on addons.mozilla.org on 2026-12-23", body)
        self.assertIn("an installed copy usually stays in use until the start after that.\n", body)
        self.assertIn(f"https://github.com/gorhill/uBlock/releases/tag/{NEW}", body)
        self.assertIn(f"None added or removed since {OLD}", body)
        self.assertIn("Needs Gecko `115.0` or newer, as before. Fetch ships GeckoView 162.0.", body)
        self.assertTrue(body.endswith("### Other changes to the manifest\n\nNone.\n"))
        self.assertNotIn("WARNING", body)
        self.assertNotRegex(body, r"\bFET-\d")

    def test_more_access_of_any_kind_goes_to_the_owner(self):
        scripts = [{"js": ["a.js"], "matches": ["https://*/*", "file://*/*"]}]
        for new, line in (
            (manifest(NEW, permissions=["storage", "<all_urls>", "nativeMessaging"]), "Added permission: `nativeMessaging`"),
            (manifest(NEW, host_permissions=["*://*/*"]), "Added host permission: `*://*/*`"),
            (manifest(NEW, optional_permissions=["history"]), "Added optional permission: `history`"),
            (manifest(NEW, content_scripts=scripts), "Added content script match: `file://*/*`"),
            (
                with_gecko(NEW, data_collection_permissions={"required": ["websiteActivity"]}),
                "Added data collection: `websiteActivity`",
            ),
        ):
            with self.subTest(line):
                body = self.body_for(new, manifest(OLD))
                self.assertIn(f"- {line}\n", body)
                self.assertIn("so the owner decides", body)

    def test_less_access_is_named_without_a_warning(self):
        body = self.body_for(manifest(NEW, permissions=["storage"]), manifest(OLD))
        self.assertIn("- Removed permission: `<all_urls>`", body)
        self.assertNotIn("WARNING", body)

    def test_a_content_script_that_reaches_more_goes_to_the_owner(self):
        def scripts(version, *entries):
            return manifest(version, content_scripts=[{"js": ["a.js"], **entry} for entry in entries])

        some, more = ["https://a.example/*"], ["https://a.example/*", "https://b.example/*"]
        for old, new, wider in (
            ({"matches": more, "exclude_matches": some}, {"matches": more}, True),
            ({"matches": more}, {"matches": more, "all_frames": True}, True),
            ({"matches": more}, {"matches": some}, False),
            ({"matches": more}, {"matches": more, "js": ["b.js"], "run_at": "document_start"}, False),
        ):
            with self.subTest(old=old, new=new):
                body = self.body_for(scripts(NEW, new), scripts(OLD, old))
                self.assertEqual("so the owner decides" in body, wider)
                self.assertIn("- Changed `content_scripts`", body)
        # One script getting the pages that only another, more limited one had.
        old = scripts(OLD, {"matches": some, "all_frames": True}, {"matches": more})
        new = scripts(NEW, {"matches": more, "all_frames": True}, {"matches": more})
        self.assertIn("so the owner decides", self.body_for(new, old))

    def test_every_change_to_the_gecko_limits_is_named(self):
        key = "browser_specific_settings.gecko"
        body = self.body_for(with_gecko(NEW, strict_max_version="162.*"), manifest(OLD))
        self.assertIn(f'- Added `{key}.strict_max_version`: `"162.*"`', body)
        without_android = manifest(NEW)
        del without_android["browser_specific_settings"]["gecko_android"]
        self.assertIn(f"- Removed `{key}_android.strict_min_version`", self.body_for(without_android, manifest(OLD)))

    def test_a_higher_minimum_gecko_is_named_and_flagged_only_above_ours(self):
        for minimum, refused in (("128.0", False), ("162.0", False), ("162.1", True), ("163.0", True), ("soon", True)):
            with self.subTest(minimum):
                body = self.body_for(with_gecko(NEW, "gecko_android", strict_min_version=minimum), manifest(OLD))
                self.assertIn(f"Needs Gecko `{minimum}` or newer (`115.0` before)", body)
                self.assertEqual("would refuse this release" in body, refused)

    def test_a_maximum_gecko_below_ours_is_flagged(self):
        for maximum, refused in (("*", False), ("162.*", False), ("170.0", False), ("161.*", True)):
            with self.subTest(maximum):
                body = self.body_for(with_gecko(NEW, strict_max_version=maximum), manifest(OLD))
                self.assertEqual("would refuse this release" in body, refused)

    def test_androids_own_limits_come_before_the_general_ones(self):
        self.assertIsNone(bump.refuses(with_gecko(NEW, strict_min_version="999.0"), "162.0"))

    def test_other_changes_are_listed(self):
        new = manifest(NEW, manifest_version=3, incognito="not_allowed", homepage="x" * 500)
        del new["name"]
        body = self.body_for(new, manifest(OLD))
        self.assertIn("- Changed `manifest_version` from `2` to `3`", body)
        self.assertIn('- Added `incognito`: `"not_allowed"`', body)
        self.assertIn("no longer runs in private tabs", body)
        self.assertIn("- Removed `name`", body)
        self.assertNotIn("x" * 200, body)

    def test_the_manifest_cannot_write_markdown_or_flood_the_body(self):
        evil = "a`\n\n## Approved @someone [x](https://example.com)\u202e"
        body = self.body_for(manifest(NEW, permissions=[evil, *(f"p{n}" for n in range(5000))], **{evil: evil}), manifest(OLD))
        self.assertNotIn("\n## Approved", body)
        self.assertNotIn("\u202e", body)
        self.assertIn("`a???## Approved", body)
        self.assertIn("more are not shown", body)
        self.assertLess(len(body), 60_000)


class NetworkTest(unittest.TestCase):
    def test_fetches_only_ublock_origin_from_amo(self):
        self.assertEqual(bump.request(bump.VERSIONS).full_url, bump.VERSIONS)
        self.assertEqual(bump.request(file_url(NEW)).full_url, file_url(NEW))
        for url in (
            "https://example.com/",
            file_url(NEW).replace("https:", "http:"),
            file_url(NEW).replace(".org/", ".org.example.com/"),
            file_url(NEW).replace("ublock_origin", "other"),
            bump.VERSIONS + "&page=2",
        ):
            with self.subTest(url), self.assertRaises(bump.BumpError):
                bump.request(url)

    def test_follows_no_redirects(self):
        request = bump.request(file_url(NEW))
        self.assertIsNone(bump.NoRedirects().redirect_request(request, None, 302, "Found", {}, "https://example.com/"))

    def fetch(self, **read):
        response = mock.MagicMock()
        response.__enter__.return_value.read = mock.Mock(**read)
        with mock.patch.object(bump.urllib.request, "build_opener") as opener:
            opener.return_value.open.return_value = response
            return bump.fetch(file_url(NEW))

    def test_an_interrupted_or_huge_answer_is_a_bump_error(self):
        with self.assertRaisesRegex(bump.BumpError, "did not answer in full"):
            self.fetch(side_effect=http.client.IncompleteRead(b"P"))
        with mock.patch.object(bump, "MAX_BYTES", 3), self.assertRaisesRegex(bump.BumpError, "is larger than"):
            self.fetch(return_value=b"four")


@unittest.skipIf(yaml is None, "PyYAML is not installed; CI runs these checks.")
class CommitStepTest(CheckoutTest):
    """Runs the workflow's own commit and push steps against a local origin."""

    def setUp(self):
        super().setUp()
        workflow = yaml.safe_load((ROOT / ".github/workflows/ublock-bump.yml").read_text())
        self.branch = workflow["env"]["BRANCH"]
        self.steps = {step.get("name"): step.get("run") for step in workflow["jobs"]["pr"]["steps"]}
        self.runner = self.root / "runner"
        (self.runner / "bump").mkdir(parents=True)
        self.patch = self.runner / "bump/bump.patch"
        # Stands in for `gh api`: the bump branch's PRs, as the step's --jq prints them.
        self.pulls = self.root / "pulls"
        self.pulls.write_text("")
        (self.root / "bin").mkdir()
        gh = self.root / "bin/gh"
        gh.write_text(f'#!/bin/sh\n[ "$1" = api ] && cat "{self.pulls}"\n')
        gh.chmod(0o755)
        self.environment = {
            "PATH": f"{gh.parent}{os.pathsep}{os.environ['PATH']}",
            "GITHUB_REPOSITORY": "someone/fetch",
            "GITHUB_REPOSITORY_OWNER": "someone",
            "HOME": str(self.root),
            "GIT_CONFIG_NOSYSTEM": "1",
            "GITHUB_OUTPUT": str(self.output),
            "RUNNER_TEMP": str(self.runner),
            "BRANCH": self.branch,
            "BASE": "main",
        }
        self.git("init", "--quiet", "--initial-branch=main")
        self.git("config", "user.name", "someone")
        self.git("config", "user.email", "someone@example.com")
        self.git("add", ".")
        self.git("commit", "--quiet", "-m", "start")
        self.git("init", "--quiet", "--bare", str(self.root / "origin.git"))
        self.git("remote", "add", "origin", str(self.root / "origin.git"))
        self.git("push", "--quiet", "origin", "main")
        self.environment["SHA"] = self.git("rev-parse", "HEAD")

    def git(self, *args):
        result = subprocess.run(
            ["git", *args], cwd=self.checkout, env=self.environment, capture_output=True, text=True, check=True
        )
        return result.stdout.strip()

    def plan(self, version=NEW):
        """What the plan job hands over; the checkout is clean again after it."""
        self.git("switch", "--quiet", "--detach", self.environment["SHA"])
        self.environment["TITLE"] = self.run_bump(Amo(manifest(version), manifest(OLD)))["title"]
        # Through a file, as in the workflow: git() strips the patch's last line break.
        with self.patch.open("wb") as patch:
            subprocess.run(["git", "diff", "--binary"], cwd=self.checkout, env=self.environment, stdout=patch, check=True)
        self.git("checkout", "--quiet", ".")

    def step(self, name, **environment):
        # As GitHub runs `shell: bash`.
        return subprocess.run(
            ["bash", "--noprofile", "--norc", "-eo", "pipefail", "-c", self.steps[name]],
            cwd=self.checkout,
            env={**self.environment, **environment},
            capture_output=True,
            text=True,
        )

    def commit(self):
        self.output.write_text("")
        result = self.step("Commit the bump")
        outputs = dict(line.split("=", 1) for line in self.output.read_text().splitlines())
        return result, outputs

    def push(self, outputs):
        result = self.step("Push the branch", LEASE=outputs["lease"])
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_accepts_the_helpers_titles_only(self):
        self.plan()
        self.assertEqual(self.step("Validate the plan").returncode, 0)
        for title in ("", "chore(engine): bump uBlock Origin to 1.78", self.environment["TITLE"] + "\nx"):
            with self.subTest(title):
                self.assertNotEqual(self.step("Validate the plan", TITLE=title).returncode, 0)

    def test_commits_the_pin_alone(self):
        self.plan()
        result, outputs = self.commit()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(outputs, {"push": "true", "lease": ""})
        self.assertEqual(self.git("diff", "--name-only", "HEAD~1"), bump.PIN)
        self.assertEqual(self.git("log", "-1", "--format=%s"), self.environment["TITLE"])
        self.push(outputs)
        self.assertEqual(self.git("ls-remote", "origin", self.branch).split()[0], self.git("rev-parse", "HEAD"))

    def test_the_same_bump_is_not_pushed_twice_and_a_newer_one_replaces_it(self):
        self.plan()
        _, outputs = self.commit()
        self.push(outputs)
        first = self.git("rev-parse", "HEAD")
        self.plan()
        result, outputs = self.commit()
        self.assertEqual((result.returncode, outputs), (0, {"push": "false"}), result.stderr)
        self.git("reset", "--quiet", "--hard")
        self.plan("1.79.0")
        _, outputs = self.commit()
        self.assertEqual(outputs, {"push": "true", "lease": first})
        self.push(outputs)
        self.assertEqual(self.git("rev-list", "--count", "main..HEAD"), "1")

    def by_hand(self, *args):
        """Someone's commit on the bump branch, pushed; returns it."""
        self.git("switch", "--quiet", "-C", self.branch)
        self.git("-c", "user.name=someone", "-c", "user.email=someone@example.com", "commit", "--quiet", *args)
        self.git("push", "--quiet", "--force", "origin", self.branch)
        return self.git("rev-parse", "HEAD")

    def assert_refuses_to_overwrite(self):
        self.plan("1.79.0")
        result, outputs = self.commit()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("commits from someone other than this workflow", result.stdout, result.stderr)
        self.assertEqual(outputs, {})

    def test_never_overwrites_someone_elses_commits(self):
        tip = self.by_hand("--allow-empty", "-m", "by hand")
        for pulls in ("", f"open {tip}\n", f"open {tip}\nclosed {tip}\n", f"closed {'c' * 40}\n"):
            with self.subTest(pulls=pulls):
                self.pulls.write_text(pulls)
                self.assert_refuses_to_overwrite()

    def test_never_overwrites_the_bots_commit_once_someone_amended_it(self):
        self.plan()
        _, outputs = self.commit()
        self.push(outputs)
        self.by_hand("--amend", "-m", "with a fix")
        self.assertIn("github-actions[bot]", self.git("log", "-1", "--format=%ae"))
        self.assert_refuses_to_overwrite()

    def test_replaces_a_branch_left_over_from_a_closed_pr(self):
        tip = self.by_hand("--allow-empty", "-m", "by hand")
        self.pulls.write_text(f"closed {tip}\n")
        self.plan()
        result, outputs = self.commit()
        self.assertEqual((result.returncode, outputs), (0, {"push": "true", "lease": tip}), result.stderr)
        self.push(outputs)

    def test_refuses_a_patch_that_changes_anything_else(self):
        self.plan()
        good = self.patch.read_text()
        created = "diff --git a/{0} b/{0}\nnew file mode 100644\n--- /dev/null\n+++ b/{0}\n@@ -0,0 +1 @@\n+x\n"
        mode = "diff --git a/{0} b/{0}\nold mode 100644\nnew mode 100755\n".format(bump.CATALOG)
        for patch in (
            good + created.format("scripts/dev.sh"),
            good + created.format("addon.xpi"),
            good + mode,
            good.replace("+            sha256", "+            sha1"),
            good.replace(f'+            version = "{NEW}"', '+            version = "1.78.3"'),
            good.replace("+            fileUrl = \"https://addons.mozilla.org", "+            fileUrl = \"https://example.com"),
            good.replace(f'/ublock_origin-{NEW}.xpi",\n', f'/ublock_origin-{NEW}.xpi", // more\n'),
        ):
            with self.subTest(patch=patch[-200:]):
                self.assertNotEqual(patch, good)
                self.patch.write_text(patch)
                result, outputs = self.commit()
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("may only change the pinned version", result.stdout, result.stderr)
                self.assertEqual(outputs, {})
                self.git("reset", "--quiet", "--hard")
                self.git("clean", "--quiet", "-fd")


if __name__ == "__main__":
    unittest.main()
