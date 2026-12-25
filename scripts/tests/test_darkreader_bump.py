"""Tests for scripts/darkreader-bump.py, the weekly Dark Reader bump's helper, and for the step of
its workflow that commits the result. No network."""

import base64
import hashlib
import http.client
import importlib.util
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import unittest
import urllib.error
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts" / "darkreader-bump.py"
spec = importlib.util.spec_from_file_location("darkreader_bump", SCRIPT)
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

BUNDLED = f"{bump.EXTENSION}/darkreader"
TEXTS = (bump.MANIFEST, bump.LICENSES, bump.LICENSE_COPY, bump.DECISION, bump.PINS)
CHANGEABLE = {*TEXTS, f"{BUNDLED}/{bump.ENGINE_FILE}", *(f"{BUNDLED}/{name}" for name in bump.LIST_FILES)}
ENGINE, LISTS = "4.9.135", "4.9.137"
COMMIT = "c" * 40
DETECTOR, URL_TS, PARSE = bump.PORTED


def tarball(version, engine=b"engine\n", name="darkreader", extra=()):
    buffer = io.BytesIO()
    with tarfile.open(fileobj=buffer, mode="w:gz") as archive:
        described = json.dumps({"name": name, "version": version}).encode()
        for path, data in [("package/package.json", described), ("package/darkreader.js", engine), *extra]:
            member = tarfile.TarInfo(path)
            member.size = len(data)
            archive.addfile(member, io.BytesIO(data))
    return buffer.getvalue()


def integrity(data):
    return "sha512-" + base64.b64encode(hashlib.sha512(data).digest()).decode()


def git_blob(data):
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()


class Upstream:
    """npm and GitHub, as the helper asks them."""

    def __init__(self, engine=ENGINE, lists=LISTS, license_text=None):
        self.engine, self.tag = engine, f"v{lists}"
        self.tarball = tarball(engine, f"engine {engine}\n".encode())
        self.integrity = integrity(self.tarball)
        self.files = {path: f"{name} {lists}\n".encode() for name, path in bump.LIST_FILES.items()}
        self.files["LICENSE"] = license_text or (ROOT / bump.LICENSE_COPY).read_bytes()
        self.blobs = {path: git_blob(data) for path, data in self.files.items()}
        self.comparison = {"status": "ahead", "files": [{"filename": "package.json", "status": "modified"}]}
        self.asked = []

    def changed(self, *paths, status="modified", **more):
        self.comparison["files"] += [{"filename": path, "status": status, **more} for path in paths]
        return self

    def __call__(self, url):
        self.asked.append(url)
        if url == f"{bump.NPM}/latest":
            return json.dumps({"version": self.engine, "dist": {"integrity": self.integrity}}).encode()
        if url == f"{bump.NPM}/-/darkreader-{self.engine}.tgz":
            return self.tarball
        if url == f"{bump.API}/releases/latest":
            return json.dumps({"tag_name": self.tag}).encode()
        if url == f"{bump.API}/commits/tags/{self.tag}":
            return json.dumps({"sha": COMMIT}).encode()
        if url == f"{bump.API}/git/trees/{COMMIT}?recursive=1":
            blobs = [{"path": path, "type": "blob", "sha": sha} for path, sha in self.blobs.items()]
            return json.dumps({"tree": [{"path": "src", "type": "tree", "sha": COMMIT}, *blobs]}).encode()
        if url.startswith(f"{bump.API}/compare/"):
            if isinstance(self.comparison, Exception):
                raise self.comparison
            return json.dumps(self.comparison).encode()
        if url.startswith(f"{bump.RAW}/{COMMIT}/"):
            return self.files[url.removeprefix(f"{bump.RAW}/{COMMIT}/")]
        raise AssertionError(f"unexpected request: {url}")


class CheckoutTest(unittest.TestCase):
    """A copy of the files a bump touches, set to known versions, so later bumps of the real ones
    do not change what these tests see."""

    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)
        self.checkout = self.root / "checkout"
        for path in CHANGEABLE:
            (self.checkout / path).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(ROOT / path, self.checkout / path)
        tree = bump.Tree(self.checkout)
        bump.set_version(tree, bump.ENGINE_VERSIONS, ENGINE)
        bump.set_version(tree, bump.LIST_VERSIONS, LISTS)
        bump.set_version(tree, bump.PORT_VERSIONS, LISTS)
        tree.set_value(bump.MANIFEST, bump.MANIFEST_VERSION, "1.9")
        tree.write()
        self.before = self.snapshot()
        self.output = self.root / "output"
        self.body = self.root / "body.md"
        patcher = mock.patch.dict(os.environ, {"GITHUB_OUTPUT": str(self.output)})
        patcher.start()
        self.addCleanup(patcher.stop)

    def snapshot(self):
        return {path: (self.checkout / path).read_bytes() for path in CHANGEABLE}

    def read(self, path):
        return (self.checkout / path).read_text(encoding="utf-8")

    def changes(self):
        return {path for path, data in self.snapshot().items() if data != self.before[path]}

    def run_bump(self, upstream, *args):
        """Runs the helper with --write and returns its outputs."""
        self.output.write_text("")
        with mock.patch("sys.stdout", io.StringIO()):
            bump.main(["--root", str(self.checkout), "--body", str(self.body), *(args or ["--write"])], get=upstream)
        return dict(line.split("=", 1) for line in self.output.read_text().splitlines())

    def assert_pins_match(self):
        pins = dict(re.findall(r'"([\w.-]+)": "([0-9a-f]{64})"', self.read(bump.PINS)))
        actual = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in (self.checkout / BUNDLED).iterdir()}
        self.assertEqual(pins, actual)

    def versions(self):
        tree = bump.Tree(self.checkout)
        return tuple(bump.pinned_version(tree, p) for p in (bump.ENGINE_VERSIONS, bump.LIST_VERSIONS, bump.PORT_VERSIONS))


class RealFilesTest(unittest.TestCase):
    def test_every_place_a_version_is_written_is_found(self):
        tree = bump.Tree(ROOT)
        for places in (bump.ENGINE_VERSIONS, bump.LIST_VERSIONS, bump.PORT_VERSIONS):
            bump.version_key(bump.pinned_version(tree, places))
        self.assertRegex(tree.value(bump.MANIFEST, bump.MANIFEST_VERSION), r"^\d+(\.\d+)*$")

    def test_the_bundled_engine_says_the_pinned_version(self):
        version = bump.pinned_version(bump.Tree(ROOT), bump.ENGINE_VERSIONS)
        self.assertIn(f"Dark Reader v{version}\n", (ROOT / BUNDLED / bump.ENGINE_FILE).read_text()[:200])

    def test_covers_every_bundled_file_and_existing_ports(self):
        names = {path.name for path in (ROOT / BUNDLED).iterdir()}
        self.assertEqual(names, {bump.ENGINE_FILE, *bump.LIST_FILES})
        for port in bump.PORTED.values():
            self.assertTrue((ROOT / bump.EXTENSION / port).is_file(), port)


class BumpTest(CheckoutTest):
    def test_nothing_to_do_when_both_are_up_to_date(self):
        upstream = Upstream()
        outputs = self.run_bump(upstream)
        self.assertEqual(outputs, {"engine": ENGINE, "lists": LISTS, "title": "", "ports": "unchanged"})
        self.assertEqual(self.changes(), set())
        self.assertFalse(self.body.exists())
        self.assertEqual(upstream.asked, [f"{bump.NPM}/latest", f"{bump.API}/releases/latest"])

    def test_never_goes_back_and_compares_numerically(self):
        self.assertEqual(self.run_bump(Upstream("4.9.99", "4.9.136"))["title"], "")
        self.assertEqual(self.changes(), set())
        self.assertGreater(bump.version_key("4.10.0"), bump.version_key("4.9.137"))

    def test_a_new_engine_alone_leaves_the_lists(self):
        upstream = Upstream(engine="4.9.138")
        outputs = self.run_bump(upstream)
        self.assertEqual(outputs["title"], f"chore(engine): bump Dark Reader to engine 4.9.138 and lists {LISTS}")
        self.assertEqual(
            self.changes(),
            {f"{BUNDLED}/darkreader.js", bump.MANIFEST, bump.LICENSES, bump.DECISION, bump.PINS},
        )
        self.assertEqual(self.read(f"{BUNDLED}/darkreader.js"), "engine 4.9.138\n")
        self.assertEqual(self.versions(), ("4.9.138", LISTS, LISTS))
        self.assert_pins_match()
        self.assertFalse([url for url in upstream.asked if "/compare/" in url or url.startswith(bump.RAW)])
        self.assertIn("| Site lists and license (GitHub) | 4.9.137 | unchanged |", self.body.read_text())
        self.assertNotIn("[!WARNING]", self.body.read_text())

    def test_new_lists_alone_leave_the_engine(self):
        upstream = Upstream(lists="4.9.138")
        outputs = self.run_bump(upstream)
        self.assertEqual(outputs["title"], f"chore(engine): bump Dark Reader to engine {ENGINE} and lists 4.9.138")
        self.assertEqual(outputs["ports"], "unchanged")
        lists = {f"{BUNDLED}/{name}" for name in bump.LIST_FILES if name != "LICENSE"}
        self.assertEqual(self.changes(), {*lists, bump.MANIFEST, bump.LICENSES, bump.DECISION, bump.PINS})
        for name in bump.LIST_FILES:
            self.assertEqual(self.read(f"{BUNDLED}/{name}").encode(), upstream.files[bump.LIST_FILES[name]])
        self.assertEqual(self.versions(), (ENGINE, "4.9.138", "4.9.138"))
        self.assert_pins_match()
        self.assertNotIn(f"{bump.NPM}/-/darkreader-{ENGINE}.tgz", upstream.asked)
        self.assertIn("| Engine (`darkreader.js`, npm) | 4.9.135 | unchanged |", self.body.read_text())

    def test_both_move_in_one_bump_to_their_own_versions(self):
        self.run_bump(Upstream("4.9.138", "4.10.0"))
        self.assertEqual(self.versions(), ("4.9.138", "4.10.0", "4.10.0"))
        self.assert_pins_match()

    def test_the_extension_version_goes_up_once_and_stays_valid_json(self):
        self.run_bump(Upstream("4.9.138", "4.9.138"))
        manifest = json.loads(self.read(bump.MANIFEST))
        self.assertEqual((manifest["version"], manifest["manifest_version"]), ("1.10", 2))
        self.assertIn("version becomes 1.10", self.body.read_text())

    def test_a_changed_license_is_copied_and_flagged(self):
        self.run_bump(Upstream(lists="4.9.138", license_text=b"MIT License\n\nCopyright (c) 2027\n"))
        self.assertEqual(self.read(bump.LICENSE_COPY), "MIT License\n\nCopyright (c) 2027\n")
        self.assertEqual(self.read(bump.LICENSE_COPY), self.read(f"{BUNDLED}/LICENSE"))
        self.assert_pins_match()
        self.assertIn("license text changed", self.body.read_text())

    def test_an_unchanged_license_is_not_flagged(self):
        self.run_bump(Upstream(lists="4.9.138"))
        self.assertNotIn(bump.LICENSE_COPY, self.changes())
        self.assertNotIn("license text changed", self.body.read_text())

    def test_without_write_only_the_body_is_written(self):
        outputs = self.run_bump(Upstream("4.9.138", "4.9.138"), "--body", str(self.body))
        self.assertNotEqual(outputs["title"], "")
        self.assertEqual(self.changes(), set())
        self.assertTrue(self.body.read_text().startswith("## Change\n"))

    def test_a_failure_halfway_changes_nothing(self):
        upstream = Upstream("4.9.138", "4.9.138")
        upstream.files["src/config/dynamic-theme-fixes.config"] = b"4.9"
        with self.assertRaisesRegex(bump.BumpError, "dynamic-theme-fixes.config does not match"):
            self.run_bump(upstream)
        self.assertEqual(self.changes(), set())

    def test_refuses_files_that_disagree_or_lost_a_version(self):
        path = self.checkout / bump.DECISION
        text = path.read_text()
        path.write_text(text.replace(f"(npm, {ENGINE})", "(npm, 4.9.1)"))
        with self.assertRaisesRegex(bump.BumpError, "different Dark Reader versions"):
            self.run_bump(Upstream(engine="4.9.138"))
        path.write_text(text.replace(f"(npm, {ENGINE})", ""))
        with self.assertRaisesRegex(bump.BumpError, "found 0"):
            self.run_bump(Upstream(engine="4.9.138"))

    def test_the_body_is_the_change_section_without_issue_keys(self):
        self.run_bump(Upstream("4.9.138", "4.9.138").changed(*bump.PORTED))
        text = self.body.read_text()
        self.assertTrue(text.startswith("## Change\n"))
        self.assertNotIn("## Validation", text)
        self.assertNotIn("## Review notes", text)
        self.assertNotRegex(text, r"[A-Z]{2,}-\d")


class PortsTest(CheckoutTest):
    def ports(self, upstream):
        outputs = self.run_bump(upstream)
        return outputs["ports"], self.body.read_text()

    def test_unrelated_changes_are_not_flagged(self):
        status, body = self.ports(Upstream(lists="4.9.138").changed("src/inject/index.ts", "tests/src/utils/url.ts"))
        self.assertEqual(status, "unchanged")
        self.assertNotIn("[!WARNING]", body)
        self.assertNotIn("- [ ]", body)

    def test_each_original_is_flagged_with_its_port(self):
        for path, port in bump.PORTED.items():
            with self.subTest(path=path):
                tree = bump.Tree(self.checkout)
                for data_path, data in self.before.items():
                    tree.put(data_path, data)
                tree.write()
                status, body = self.ports(Upstream(lists="4.9.138").changed(path))
                self.assertEqual(status, "changed")
                self.assertIn("> [!WARNING]\n> **`detector.js` and `sites.js` must be reviewed", body)
                self.assertIn("An agent may do it, ", body)
                self.assertIn("any change to how pages look or behave goes to the owner before merging", body)
                self.assertIn(f"- [ ] `{path}` changed ([diff]({bump.WEB}/compare/v4.9.137...v4.9.138#diff-", body)
                self.assertIn(f": review and update `{port}`", body)
                for other in set(bump.PORTED) - {path}:
                    self.assertNotIn(f"- [ ] `{other}`", body)

    def test_an_unreviewed_change_comes_up_again_with_the_next_lists(self):
        self.ports(Upstream(lists="4.9.138").changed(DETECTOR))
        self.assertEqual(self.versions(), (ENGINE, "4.9.138", LISTS))
        upstream = Upstream(lists="4.9.139").changed(DETECTOR)
        status, body = self.ports(upstream)
        self.assertIn(f"{bump.API}/compare/v{LISTS}...{COMMIT}", upstream.asked)
        self.assertEqual(status, "changed")
        self.assertIn("from 4.9.137 to 4.9.139", body)

    def test_an_unreviewed_change_comes_up_with_a_new_engine_too(self):
        self.ports(Upstream(lists="4.9.138").changed(DETECTOR))
        status, body = self.ports(Upstream("4.9.140", "4.9.138").changed(DETECTOR))
        self.assertEqual(status, "changed")
        self.assertIn(f"- [ ] `{DETECTOR}` changed", body)
        self.assertIn("from 4.9.137 to 4.9.138", body)

    def test_moved_and_removed_originals_are_flagged(self):
        upstream = Upstream(lists="4.9.138").changed(URL_TS, status="removed")
        upstream.changed("src/detector/index.ts", status="renamed", previous_filename=DETECTOR)
        _, body = self.ports(upstream)
        self.assertIn(f"- [ ] `{URL_TS}` was removed", body)
        self.assertIn(f"- [ ] `{DETECTOR}` moved", body)
        self.assertIn("Point `PORTED`", body)

    def test_a_comparison_that_cannot_tell_asks_for_every_original(self):
        many = [{"filename": f"{i}.ts", "status": "modified"} for i in range(bump.MAX_COMPARED_FILES)]
        for comparison, reason in (
            (OSError("reset"), "could not be read"),
            (bump.BumpError("cut short"), "could not be read"),
            ({"message": "no files"}, "could not be read"),
            ({"status": "ahead", "files": many}, "too long to be complete"),
            ({"status": "diverged", "files": []}, "does not descend from"),
        ):
            with self.subTest(reason=reason):
                upstream = Upstream(lists="4.9.138")
                upstream.comparison = comparison
                review = bump.review_ports(upstream, LISTS, "4.9.138", COMMIT)
                self.assertEqual(review.status, "unknown")
                body = "\n".join(bump.render_ports(bump.Bump(ENGINE, ENGINE, LISTS, "4.9.138", "1.2", False, review)))
                self.assertIn(reason, body)
                self.assertIn("[!WARNING]", body)
                for path in bump.PORTED:
                    self.assertIn(f"- [ ] `{path}` may have changed", body)

    def test_the_ports_stay_behind_when_unknown(self):
        upstream = Upstream(lists="4.9.138")
        upstream.comparison = OSError("reset")
        self.assertEqual(self.ports(upstream)[0], "unknown")
        self.assertEqual(self.versions(), (ENGINE, "4.9.138", LISTS))


class SourcesTest(unittest.TestCase):
    def package(self, data, version="4.9.138"):
        return bump.package_engine(data, bump.Package(version, integrity(data)))

    def test_reads_the_engine_from_a_verified_package(self):
        self.assertEqual(self.package(tarball("4.9.138")), b"engine\n")

    def test_refuses_a_package_that_does_not_match_the_registry(self):
        data = tarball("4.9.138")
        for value in (integrity(b"other"), "", "sha1-abcd", "sha512-!", f"{integrity(data)} {integrity(b'other')}"):
            with self.subTest(integrity=value), self.assertRaises(bump.BumpError):
                bump.package_engine(data, bump.Package("4.9.138", value))

    def test_refuses_an_unexpected_package(self):
        link = io.BytesIO()
        with tarfile.open(fileobj=link, mode="w:gz") as archive:
            described = json.dumps({"name": "darkreader", "version": "4.9.138"}).encode()
            member = tarfile.TarInfo("package/package.json")
            member.size = len(described)
            archive.addfile(member, io.BytesIO(described))
            member = tarfile.TarInfo("package/darkreader.js")
            member.type, member.linkname = tarfile.SYMTYPE, "/etc/passwd"
            archive.addfile(member)
        for case, data in {
            "another version": tarball("4.9.137"),
            "another name": tarball("4.9.138", name="other"),
            "two engines": tarball("4.9.138", extra=[("package/darkreader.js", b"second")]),
            "a link": link.getvalue(),
            "an empty engine": tarball("4.9.138", engine=b"\n"),
            "not text": tarball("4.9.138", engine=b"\xff\xfe"),
            "not a tarball": b"<html>",
            "cut short": tarball("4.9.138", engine=os.urandom(5000))[:-2000],
        }.items():
            with self.subTest(case), self.assertRaises(bump.BumpError):
                self.package(data)

    def test_takes_only_stable_versions(self):
        for version in ("4.9.138-beta.1", "4.9", "04.9.1", "4.9.138\nx=1", "None"):
            with self.subTest(version), self.assertRaises(bump.BumpError):
                bump.latest_package(Upstream(engine=version))
            with self.subTest(version), self.assertRaises(bump.BumpError):
                bump.latest_release(Upstream(lists=version))
        upstream = Upstream()
        upstream.tag = "4.9.138"
        with self.assertRaisesRegex(bump.BumpError, "no longer look like"):
            bump.latest_release(upstream)

    def test_refuses_answers_that_are_not_json_objects(self):
        for answer in (b"<html>", b"[]"):
            with self.assertRaises(bump.BumpError):
                bump.fetch_json(lambda url: answer, f"{bump.NPM}/latest")

    def test_fetches_only_from_dark_readers_places(self):
        for url in (
            "https://example.com/darkreader",
            f"{bump.NPM}-evil/latest",
            f"{bump.API}-evil/releases/latest",
            "https://raw.githubusercontent.com/other/darkreader/main/LICENSE",
        ):
            with self.subTest(url), self.assertRaises(bump.BumpError):
                bump.request(url)

    def test_the_token_goes_to_githubs_api_alone(self):
        self.assertEqual(bump.request(f"{bump.API}/releases/latest", "t").get_header("Authorization"), "Bearer t")
        for url in (f"{bump.NPM}/latest", f"{bump.RAW}/{COMMIT}/LICENSE"):
            self.assertIsNone(bump.request(url, "t").get_header("Authorization"))

    def test_a_file_must_be_the_one_in_the_repository(self):
        upstream = Upstream()
        self.assertEqual(set(bump.fetch_lists(upstream, COMMIT)), set(bump.LIST_FILES))
        del upstream.blobs["LICENSE"]
        with self.assertRaisesRegex(bump.BumpError, "LICENSE does not match"):
            bump.fetch_lists(upstream, COMMIT)
        upstream = Upstream()
        upstream.files["LICENSE"] = b""
        upstream.blobs["LICENSE"] = git_blob(b"")
        with self.assertRaisesRegex(bump.BumpError, "LICENSE is empty"):
            bump.fetch_lists(upstream, COMMIT)

    def test_an_interrupted_answer_is_a_bump_error(self):
        response = mock.MagicMock()
        response.__enter__.return_value.read.side_effect = http.client.IncompleteRead(b"{")
        with mock.patch.object(bump.urllib.request, "build_opener") as opener:
            opener.return_value.open.return_value = response
            with self.assertRaisesRegex(bump.BumpError, "did not answer in full"):
                bump.fetch(f"{bump.NPM}/latest")

    def test_follows_no_redirects(self):
        handler = bump.NoRedirects()
        request = bump.request(f"{bump.API}/releases/latest", "t")
        self.assertIsNone(handler.redirect_request(request, None, 302, "Found", {}, "https://example.com/"))


@unittest.skipIf(yaml is None, "PyYAML is not installed; CI runs these checks.")
class CommitStepTest(CheckoutTest):
    """Runs the workflow's own commit and push steps against a local origin."""

    def setUp(self):
        super().setUp()
        workflow = yaml.safe_load((ROOT / ".github/workflows/darkreader-bump.yml").read_text())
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

    def plan(self, upstream):
        """What the plan job hands over; the checkout is clean again after it."""
        self.git("switch", "--quiet", "--detach", self.environment["SHA"])
        self.environment["TITLE"] = self.run_bump(upstream)["title"]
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
        self.plan(Upstream("4.9.138", "4.10.0"))
        self.assertEqual(self.step("Validate the plan").returncode, 0)
        for title in ("", "chore(engine): bump Dark Reader to engine 1 and lists 2", self.environment["TITLE"] + "\nx"):
            with self.subTest(title):
                self.assertNotEqual(self.step("Validate the plan", TITLE=title).returncode, 0)

    def test_commits_everything_the_helper_can_change(self):
        self.plan(Upstream("4.9.138", "4.9.138", license_text=b"New license\n"))
        result, outputs = self.commit()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertEqual(outputs, {"push": "true", "lease": ""})
        self.assertEqual(set(self.git("diff", "--name-only", "HEAD~1").splitlines()), CHANGEABLE)
        self.assertEqual(self.git("log", "-1", "--format=%s"), self.environment["TITLE"])
        self.push(outputs)
        self.assertEqual(self.git("ls-remote", "origin", self.branch).split()[0], self.git("rev-parse", "HEAD"))

    def test_the_same_bump_is_not_pushed_twice_and_a_newer_one_replaces_it(self):
        self.plan(Upstream(lists="4.9.138"))
        _, outputs = self.commit()
        self.push(outputs)
        first = self.git("rev-parse", "HEAD")
        self.plan(Upstream(lists="4.9.138"))
        result, outputs = self.commit()
        self.assertEqual((result.returncode, outputs), (0, {"push": "false"}), result.stderr)
        self.git("reset", "--quiet", "--hard")
        self.plan(Upstream(lists="4.9.139"))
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
        self.plan(Upstream(lists="4.9.139"))
        result, outputs = self.commit()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("commits from someone other than this workflow", result.stdout, result.stderr)
        self.assertEqual(outputs, {})

    def test_never_overwrites_someone_elses_commits(self):
        tip = self.by_hand("--allow-empty", "-m", "by hand")
        for pulls in ("", f"open {tip}\n", f"open {tip}\nclosed {tip}\n", f"closed {COMMIT}\n"):
            with self.subTest(pulls=pulls):
                self.pulls.write_text(pulls)
                self.assert_refuses_to_overwrite()

    def test_never_overwrites_the_bots_commit_once_someone_amended_it(self):
        self.plan(Upstream(lists="4.9.138"))
        _, outputs = self.commit()
        self.push(outputs)
        self.by_hand("--amend", "-m", "with the ports")
        self.assertIn("github-actions[bot]", self.git("log", "-1", "--format=%ae"))
        self.assert_refuses_to_overwrite()

    def test_replaces_a_branch_left_over_from_a_closed_pr(self):
        tip = self.by_hand("--allow-empty", "-m", "by hand")
        self.pulls.write_text(f"closed {tip}\n")
        self.plan(Upstream(lists="4.9.138"))
        result, outputs = self.commit()
        self.assertEqual((result.returncode, outputs), (0, {"push": "true", "lease": tip}), result.stderr)
        self.push(outputs)

    def test_refuses_a_patch_that_changes_anything_else(self):
        self.plan(Upstream(lists="4.9.138"))
        good = self.patch.read_bytes()
        created = "diff --git a/{0} b/{0}\nnew file mode 100644\n--- /dev/null\n+++ b/{0}\n@@ -0,0 +1 @@\n+x\n"
        mode = "diff --git a/{0} b/{0}\nold mode 100644\nnew mode 100755\n".format(bump.LICENSE_COPY)
        for extra in (created.format("scripts/dev.sh"), created.format(f"{BUNDLED}/more.js"), mode):
            with self.subTest(extra=extra.splitlines()[0]):
                self.patch.write_bytes(good + extra.encode())
                result, outputs = self.commit()
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("may only change the contents", result.stdout, result.stderr)
                self.assertEqual(outputs, {})
                self.git("reset", "--quiet", "--hard")


if __name__ == "__main__":
    unittest.main()
