"""Tests for scripts/release.py: versions, tags, changelogs, the CI gate and APK packaging."""

import contextlib
import importlib.util
import io
import json
import os
import shutil
import sys
import stat
import subprocess
import tempfile
import unittest
import zipfile
from argparse import Namespace
from pathlib import Path
from unittest import mock

SCRIPT = Path(__file__).resolve().parents[1] / "release.py"
spec = importlib.util.spec_from_file_location("release", SCRIPT)
release = importlib.util.module_from_spec(spec)
# Dataclasses look their module up in sys.modules while it executes (Python 3.14 needs it).
sys.modules[spec.name] = release
spec.loader.exec_module(release)

CERT = "6e360b0d8a01a82026079d24e3292a4e477e7b663d7aeaba8f4d6dc3242b49eb"
SHA = "7c1c1663c0645f2685fa9ac8793963414494435f"

# Real `apksigner verify --verbose --print-certs` output for a release-signed APK.
APKSIGNER = f"""Verifies
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): true
Verified using v3 scheme (APK Signature Scheme v3): false
Verified using v3.1 scheme (APK Signature Scheme v3.1): false
Verified using v4 scheme (APK Signature Scheme v4): false
Verified for SourceStamp: false
Number of signers: 1
Signer #1 certificate DN: CN=Fetch ephemeral test
Signer #1 certificate SHA-256 digest: {CERT}
Signer #1 certificate SHA-1 digest: e7cd2b69d444545c40303bcd1c1b3a2dbf86c762
Signer #1 key algorithm: RSA
"""


def badging(package="org.iloni.fetch.preview", code=1200000007, name="0.1.0-preview"):
    return (
        f"package: name='{package}' versionCode='{code}' versionName='{name}' "
        "platformBuildVersionName='17' platformBuildVersionCode='37'\nsdkVersion:'31'\n"
    )


def keytool(cert=CERT):
    colons = ":".join(cert[i : i + 2] for i in range(0, 64, 2)).upper()
    return (
        "Alias name: fetch-release\nCertificate fingerprints:\n"
        f"\t SHA1: E7:CD:2B:69:D4:44:54:5C:40:30:3B:CD:1C:1B:3A:2D:BF:86:C7:62\n\t SHA256: {colons}\n"
        "Signature algorithm name: SHA384withRSA\n"
    )


class TagTest(unittest.TestCase):
    def test_parses_stable_and_preview_tags(self):
        tag = release.parse_release_tag("v1.20.3-preview")
        self.assertEqual((tag.version, tag.channel, tag.parts), ("1.20.3-preview", "preview", (1, 20, 3)))
        self.assertEqual(release.parse_release_tag("v0.1.0").channel, "stable")

    def test_rejects_other_tags(self):
        for tag in ["1.0.0", "v1.0", "v01.0.0", "v1.0.0-preview.1", "v1.0.0-beta", " v1.0.0", "v1.0.0\n", None]:
            with self.subTest(tag=tag), self.assertRaises(release.ReleaseError):
                release.parse_release_tag(tag)

    def test_orders_numerically_with_stable_after_its_preview(self):
        tags = ["v0.10.0", "v0.9.0", "v0.10.0-preview", "nightly", "v0.2.0-preview"]
        self.assertEqual(release.release_tags(tags), ["v0.2.0-preview", "v0.9.0", "v0.10.0-preview", "v0.10.0"])

    def test_next_tag_bumps_from_the_highest_of_either_channel(self):
        self.assertEqual(release.next_release_tag([], "preview", "patch"), ("v0.0.1-preview", "v0.0.0"))
        self.assertEqual(release.next_release_tag(["v0.1.2"], "preview", "minor"), ("v0.2.0-preview", "v0.1.2"))
        self.assertEqual(release.next_release_tag(["v0.1.2", "v0.2.0-preview"], "stable", "major")[0], "v1.0.0")
        with self.assertRaises(release.ReleaseError):
            release.next_release_tag([], "dev", "patch")

    def test_promotion_drops_the_suffix_of_a_preview_only(self):
        self.assertEqual(release.promote_preview_tag("v0.3.0-preview"), "v0.3.0")
        with self.assertRaises(release.ReleaseError):
            release.promote_preview_tag("v0.3.0")

    def test_should_promote_only_the_channels_newest(self):
        releases = [
            {"tagName": "v0.2.0", "isDraft": False},
            {"tagName": "v0.5.0-preview", "isDraft": False},
            {"tagName": "v0.9.0", "isDraft": True},
            {"tagName": "something-else", "isDraft": False},
        ]
        self.assertTrue(release.should_promote("v0.3.0", releases))
        self.assertFalse(release.should_promote("v0.4.0-preview", releases))
        self.assertTrue(release.should_promote("v0.1.1", [{"tagName": "v0.1.1", "isDraft": True}]))
        with self.assertRaisesRegex(release.ReleaseError, "already published"):
            release.should_promote("v0.2.0", releases)
        with self.assertRaises(release.ReleaseError):
            release.should_promote("v0.2.0", [{"tagName": "v0.1.0"}])


class MetadataTest(unittest.TestCase):
    def test_derives_the_channel_task_and_version_code(self):
        meta = release.release_metadata("v0.4.0-preview", "owner/repo", "17")
        self.assertEqual(
            meta,
            {
                "tag": "v0.4.0-preview",
                "version": "0.4.0-preview",
                "channel": "preview",
                "prerelease": True,
                "flavor": "preview",
                "gradle_task": "assemblePreviewRelease",
                "version_code": 1_200_000_017,
            },
        )
        self.assertEqual(release.release_metadata("v1.0.0", "o/r", "1")["gradle_task"], "assembleStableRelease")

    def test_outputs_never_name_the_app(self):
        # GitHub drops a job output that contains a secret's value, such as a key alias "fetch".
        meta = release.release_metadata("v1.0.0", "owner/repo", "99999999")
        self.assertFalse(any("fetch" in str(value).lower() for value in meta.values()))
        self.assertLess(meta["version_code"], 2_100_000_000)

    def test_rejects_bad_run_numbers_and_repositories(self):
        for run in ["0", "-1", "01", "1e3", "100000000", None]:
            with self.subTest(run=run), self.assertRaises(release.ReleaseError):
                release.release_metadata("v1.0.0", "owner/repo", run)
        with self.assertRaises(release.ReleaseError):
            release.release_metadata("v1.0.0", "owner/repo/x", "1")

    def test_asset_names(self):
        self.assertEqual(release.apk_asset_name("0.2.0-preview", "arm64-v8a"), "fetch-0.2.0-preview-arm64-v8a.apk")
        self.assertEqual(release.apk_asset_name("1.0.0", "universal"), "fetch-1.0.0-universal.apk")
        with self.assertRaises(release.ReleaseError):
            release.apk_asset_name("1.0.0", "x86")


class GitRepoTest(unittest.TestCase):
    """A scratch repository with release tags, isolated from the user's Git configuration."""

    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)
        environment = {
            "GIT_CONFIG_GLOBAL": os.devnull,
            "GIT_CONFIG_NOSYSTEM": "1",
            "GIT_AUTHOR_NAME": "Release test",
            "GIT_AUTHOR_EMAIL": "release@example.com",
            "GIT_COMMITTER_NAME": "Release test",
            "GIT_COMMITTER_EMAIL": "release@example.com",
        }
        patcher = mock.patch.dict(os.environ, environment)
        patcher.start()
        self.addCleanup(patcher.stop)
        os.environ.pop("GITHUB_OUTPUT", None)
        self.git("init", "--quiet", "--initial-branch=main")

    def git(self, *args):
        return release.git(self.root, "-c", "commit.gpgSign=false", "-c", "tag.gpgSign=false", *args)

    def commit(self, subject, body=""):
        message = subject + (f"\n\n{body}" if body else "")
        self.git("commit", "--quiet", "--allow-empty", "-m", message)
        return self.git("rev-parse", "HEAD")


class CreateTagTest(GitRepoTest):
    def test_creates_an_annotated_tag_without_pushing(self):
        head = self.commit("feat: first")
        with mock.patch("sys.stdout", io.StringIO()) as out:
            tag = release.create_tag(self.root, "preview", "minor", None, dry_run=False)
        self.assertEqual(tag, "v0.1.0-preview")
        self.assertEqual(self.git("cat-file", "-t", tag), "tag")
        self.assertEqual(self.git("rev-parse", f"{tag}^{{commit}}"), head)
        self.assertEqual(self.git("tag", "-l", "--format=%(contents:subject)", tag), "Fetch 0.1.0-preview")
        self.assertIn("git push origin v0.1.0-preview", out.getvalue())

    def test_dry_run_and_dirty_trees(self):
        self.commit("feat: first")
        (self.root / "file").write_text("dirty")
        with mock.patch("sys.stdout", io.StringIO()):
            self.assertEqual(release.create_tag(self.root, "stable", "patch", None, dry_run=True), "v0.0.1")
            self.assertEqual(self.git("tag"), "")
            with self.assertRaisesRegex(release.ReleaseError, "Commit or stash"):
                release.create_tag(self.root, "stable", "patch", None, dry_run=False)

    def test_promotes_the_preview_commit_and_never_overwrites(self):
        tagged = self.commit("feat: first")
        self.git("tag", "-a", "-m", "x", "v0.2.0-preview")
        self.commit("fix: later")
        with mock.patch("sys.stdout", io.StringIO()):
            self.assertEqual(release.create_tag(self.root, "stable", "promote", "v0.2.0-preview", False), "v0.2.0")
            self.assertEqual(self.git("rev-parse", "v0.2.0^{commit}"), tagged)
            with self.assertRaisesRegex(release.ReleaseError, "already exists"):
                release.create_tag(self.root, "stable", "promote", "v0.2.0-preview", False)
            with self.assertRaisesRegex(release.ReleaseError, "no preview tag"):
                release.create_tag(self.root, "stable", "promote", None, False)

    def test_writes_the_tag_to_github_output(self):
        self.commit("feat: first")
        output = self.root / "output"
        with mock.patch.dict(os.environ, {"GITHUB_OUTPUT": str(output)}), mock.patch("sys.stdout", io.StringIO()):
            release.create_tag(self.root, "preview", "patch", None, False)
        self.assertEqual(output.read_text(), "tag=v0.0.1-preview\n")


class ChangelogTest(GitRepoTest):
    def test_parses_conventional_commits(self):
        entry = release.parse_commit(
            {
                "commit": SHA,
                "date": "2026-12-20",
                "subject": "feat(bar)!: drop the old pill (#12)",
                "body": "BREAKING CHANGE: the pill\nmoves up.\n\nCo-Authored-By: x",
            },
            "owner/repo",
        )
        self.assertEqual((entry["type"], entry["scope"], entry["description"]), ("feat", "bar", "drop the old pill"))
        self.assertTrue(entry["breaking"])
        self.assertEqual(entry["breakingNote"], "the pill moves up.")
        self.assertEqual(entry["url"], "https://github.com/owner/repo/pull/12")
        plain = release.parse_commit({"commit": SHA, "date": "", "subject": "Initial import", "body": ""}, "o/r")
        self.assertIsNone(plain["type"])
        self.assertEqual(plain["url"], f"https://github.com/o/r/commit/{SHA}")

    def test_escapes_markup_outside_code(self):
        self.assertEqual(release.inline("a <b> [c](d) `<e>`"), "a &lt;b> \\[c\\](d) `<e>`")

    def test_annotations_and_handles_never_mention_anyone(self):
        self.assertEqual(release.inline("hoist @Composable state"), "hoist `@Composable` state")
        self.assertEqual(release.inline("thanks @some-one and @org/team"), "thanks `@some-one` and `@org/team`")
        self.assertEqual(release.inline("mail a@b.com, `@Keep` stays"), "mail a@b.com, `@Keep` stays")

    def test_renders_sections_in_reading_order(self):
        self.commit("chore: initial")
        self.git("tag", "-a", "-m", "x", "v0.1.0-preview")
        self.commit("fix(engine): keep the session (#3)")
        self.commit("feat(bar): pill gestures (#2)")
        self.commit("docs: explain <things>")
        self.git("tag", "-a", "-m", "x", "v0.2.0-preview")
        notes = release.render_release(release.repository_changelog(self.root, "owner/repo", "v0.2.0-preview", "preview"))
        self.assertTrue(notes.startswith("Changes since [0.1.0-preview](https://github.com/owner/repo/releases/tag/v0.1.0-preview)."))
        self.assertLess(notes.index("### Features"), notes.index("### Fixes"))
        self.assertIn("- **bar:** pill gestures ([#2](https://github.com/owner/repo/pull/2))", notes)
        self.assertIn("<details><summary>Other changes (1)</summary>", notes)
        self.assertIn("- docs: explain &lt;things>", notes)
        self.assertNotIn("initial", notes)
        self.assertTrue(notes.endswith("**Full changelog:** https://github.com/owner/repo/compare/v0.1.0-preview...v0.2.0-preview\n"))

    def test_stable_promotion_folds_in_previews_since_the_last_stable(self):
        self.commit("feat: one")
        self.git("tag", "-a", "-m", "x", "v0.1.0")
        self.commit("feat: two")
        self.git("tag", "-a", "-m", "x", "v0.2.0-preview")
        self.commit("fix: three")
        self.git("tag", "-a", "-m", "x", "v0.3.0-preview")
        self.git("tag", "-a", "-m", "x", "v0.3.0")
        data = release.repository_changelog(self.root, "o/r", "v0.3.0", "stable")
        self.assertEqual((data["previous"], data["previews"], data["promotedFrom"]), ("v0.1.0", ["v0.2.0-preview", "v0.3.0-preview"], "v0.3.0-preview"))
        notes = release.render_release(data)
        self.assertIn("Promotes [0.3.0-preview]", notes)
        self.assertIn("Includes the changes from [0.2.0-preview]", notes)
        self.assertIn("- two", notes)
        self.assertIn("- three", notes)

    def test_first_release_and_unreleased_changes(self):
        self.commit("feat: one")
        self.git("tag", "-a", "-m", "x", "v0.1.0-preview")
        self.assertTrue(release.render_release(release.repository_changelog(self.root, "o/r", "v0.1.0-preview", "preview")).startswith("First release."))
        self.commit("fix: two")
        unreleased = release.render_release(release.repository_changelog(self.root, "o/r", None, "preview"))
        self.assertTrue(unreleased.startswith("Unreleased changes since [0.1.0-preview]"))
        with self.assertRaisesRegex(release.ReleaseError, "does not exist locally"):
            release.repository_changelog(self.root, "o/r", "v9.0.0", "stable")


def run(id, conclusion="success", status="completed", event="push", branch="main", sha=SHA):
    return {
        "id": id,
        "head_sha": sha,
        "head_branch": branch,
        "path": ".github/workflows/ci.yml",
        "event": event,
        "status": status,
        "conclusion": conclusion,
        "html_url": f"https://ci/{id}",
    }


GREEN_JOBS = [
    {"name": "check", "status": "completed", "conclusion": "success"},
    {"name": "script-tests", "status": "completed", "conclusion": "success"},
    {"name": "validation", "status": "completed", "conclusion": "success"},
]


class Clock:
    def __init__(self):
        self.time = 0.0

    def now(self):
        return self.time

    def sleep(self, seconds):
        self.time += max(seconds, 1)


class WaitForCiTest(unittest.TestCase):
    def wait(self, sequence, jobs=lambda _: GREEN_JOBS, start=True, timeout=600, branch="main"):
        clock = Clock()
        calls = iter(sequence)
        last = []

        def runs():
            nonlocal last
            last = next(calls, last)
            return last

        started = []
        url = release.wait_for_ci(
            SHA,
            runs,
            jobs,
            (lambda: started.append(clock.time)) if start else None,
            now=clock.now,
            sleep=clock.sleep,
            timeout=timeout,
            branch=branch,
        )
        return url, started

    def test_reuses_main_push_ci_with_every_required_job(self):
        self.assertEqual(self.wait([[run(5)]]), ("https://ci/5", []))

    def test_ignores_pull_request_and_other_branch_runs(self):
        with self.assertRaisesRegex(release.ReleaseError, "Timed out"):
            self.wait([[run(1, event="pull_request"), run(2, branch="feature")]], start=False, timeout=30)

    def test_a_run_on_main_may_go_by_the_pull_requests_checks(self):
        step = lambda name: {"name": name, "status": "completed", "conclusion": "success"}  # noqa: E731
        skipped = {"name": "check", "status": "completed", "conclusion": "skipped", "steps": []}
        gate = {**step("validation"), "steps": [step("Set up job"), step("Require the checks of run 3")]}
        tested = {**step("check"), "steps": [step(f"Test commit {'b' * 40}")]}
        # The same for the other job.
        beside = lambda jobs: [*jobs, *({**job, "name": "script-tests"} for job in jobs if job["name"] == "check")]  # noqa: E731
        jobs = {5: beside([skipped, gate]), 3: beside([tested]), 6: GREEN_JOBS}
        self.assertEqual(self.wait([[run(5)]], jobs=jobs.get), ("https://ci/5", []))

        # Otherwise CI tests the commit itself, once.
        requested = run(6, event="workflow_dispatch")
        failed, unread = {**tested, "conclusion": "failure"}, None
        for main, source in (
            ([skipped, gate], [failed]),
            ([skipped, gate], [skipped]),
            ([skipped, gate], [tested, tested]),
            ([skipped, gate], [step("check")]),
            ([skipped, gate], []),
            ([skipped, gate], unread),
            # A renamed job or step, or a gate that did not pass.
            ([gate], [tested]),
            ([{**skipped, "name": "checks"}, gate], [tested]),
            ([skipped, step("validation")], [tested]),
            ([skipped, {**gate, "conclusion": "failure"}], [tested]),
            ([skipped, {**gate, "name": "checks before approval"}], [tested]),
            ([{**skipped, "conclusion": "failure"}, gate], [tested]),
        ):
            with self.subTest(main=main, source=source):
                jobs = {5: beside(main), 3: source and beside(source), 6: GREEN_JOBS}
                self.assertEqual(self.wait([[run(5)], [requested, run(5)]], jobs=jobs.get), ("https://ci/6", [0.0]))
        # One of the two alone is not enough, on either side.
        for main, source in (([skipped, gate], beside([tested])), (beside([skipped, gate]), [tested])):
            jobs = {5: main, 3: source, 6: GREEN_JOBS}
            self.assertEqual(self.wait([[run(5)], [requested, run(5)]], jobs=jobs.get), ("https://ci/6", [0.0]))
        # Nor may a run by hand skip anything.
        with self.assertRaisesRegex(release.ReleaseError, "https://ci/5"):
            self.wait([[run(5, event="workflow_dispatch")]], jobs={5: beside([skipped, gate]), 3: beside([tested])}.get, start=False)

    def test_waits_for_a_running_ci(self):
        url, started = self.wait([[run(5, status="in_progress", conclusion=None)], [run(5)]])
        self.assertEqual((url, started), ("https://ci/5", []))

    def test_a_failed_run_needs_an_explicit_rerun(self):
        with self.assertRaisesRegex(release.ReleaseError, "https://ci/5"):
            self.wait([[run(5, conclusion="failure")]])

    def test_requests_ci_once_for_a_green_run_missing_jobs(self):
        partial = lambda id: [GREEN_JOBS[0]] if id == 5 else GREEN_JOBS
        url, started = self.wait(
            [[run(5)], [run(5)], [run(6, event="workflow_dispatch", status="queued", conclusion=None), run(5)], [run(6, event="workflow_dispatch"), run(5)]],
            jobs=partial,
        )
        self.assertEqual((url, len(started)), ("https://ci/6", 1))

    def test_requests_ci_when_no_run_appears_within_a_minute(self):
        url, started = self.wait([[]] * 10 + [[run(9, event="workflow_dispatch")]])
        self.assertEqual(url, "https://ci/9")
        self.assertEqual(len(started), 1)
        self.assertGreaterEqual(started[0], 60)

    def test_a_failed_requested_run_stops_the_release(self):
        with self.assertRaisesRegex(release.ReleaseError, "https://ci/6"):
            self.wait([[]] * 10 + [[run(6, event="workflow_dispatch", conclusion="failure")]])

    def test_follows_the_default_branch(self):
        self.assertEqual(self.wait([[run(5, branch="trunk")]], branch="trunk"), ("https://ci/5", []))
        with self.assertRaisesRegex(release.ReleaseError, "Timed out"):
            self.wait([[run(5)]], start=False, timeout=30, branch="trunk")

    def test_requests_ci_once_after_a_cancelled_run(self):
        url, started = self.wait(
            [[run(5, conclusion="cancelled")], [run(6, event="workflow_dispatch"), run(5, conclusion="cancelled")]]
        )
        self.assertEqual((url, len(started)), ("https://ci/6", 1))

    def test_a_cancelled_requested_run_stops_the_release(self):
        with self.assertRaisesRegex(release.ReleaseError, "https://ci/6"):
            self.wait([[run(5, conclusion="cancelled")], [run(6, event="workflow_dispatch", conclusion="cancelled"), run(5, conclusion="cancelled")]])

    def test_rejects_short_shas(self):
        with self.assertRaises(release.ReleaseError):
            release.wait_for_ci("abc", lambda: [], lambda _: [])


class WaitForE2eTest(unittest.TestCase):
    """The waiting. What decides is tested with scripts/commit-runs.py."""

    @staticmethod
    def contains(commit, earlier):
        return commit == earlier

    def wait(self, *polls, timeout=release.E2E_TIMEOUT, refused=0):
        clock, started, calls = Clock(), [], iter(polls)
        self.clock, self.started = clock, started
        self.requests = 0

        def start(full_size):
            self.requests += 1
            if self.requests <= refused:
                raise subprocess.TimeoutExpired("gh", 60)
            started.append(full_size)

        last = []

        def runs():
            nonlocal last
            last = next(calls, last)
            if isinstance(last, Exception):
                raise last
            return last

        commits = mock.Mock()
        commits.have_the_same_app.side_effect = lambda one, other: one == other
        commits.contains.side_effect = self.contains
        self.printed = io.StringIO()
        with contextlib.redirect_stdout(self.printed):
            found = release.wait_for_e2e(
                SHA, runs, commits, start, now=clock.now, sleep=clock.sleep, timeout=timeout
            )
        self.found = [run.id for run in found]
        return self.found[0], len(started)

    def full(self, id, state, sha=SHA, is_full_size=False):
        return release.commit_runs.FullRun(id, sha, "main", "schedule", "", f"https://run/{id}", state, is_full_size=is_full_size)

    def test_a_pass_releases_at_once(self):
        self.assertEqual(self.wait([self.full(1, "passed")]), (1, 0))

    def test_requests_one_run_and_waits_for_it(self):
        other = self.full(1, "passed", "b" * 40)
        polls = [[other], [other], [self.full(2, "running"), other], [self.full(2, "running"), other], [self.full(2, "passed"), other]]
        self.assertEqual(self.wait(*polls), (2, 1))

    def test_a_failure_ends_the_release_and_says_what_to_read(self):
        with self.assertRaisesRegex(release.ReleaseError, "https://run/2[\\s\\S]*docs/releases.md"):
            self.wait([], [self.full(2, "failed")])
        with self.assertRaisesRegex(release.ReleaseError, "https://run/3"):
            self.wait([self.full(3, "failed", "b" * 40), self.full(2, "passed")])

    def test_waits_as_long_as_a_run_may_take_and_no_longer(self):
        with self.assertRaisesRegex(release.ReleaseError, "Timed out"):
            self.wait([self.full(1, "running")])

    def test_a_bad_answer_is_asked_again_but_not_for_ever(self):
        error = subprocess.CalledProcessError(1, "gh")
        self.assertEqual(self.wait(error, error, [self.full(1, "passed")]), (1, 0))
        with self.assertRaisesRegex(release.ReleaseError, "does not answer"):
            self.wait(error)

    def test_a_request_without_an_answer_is_made_again_only_if_no_run_came_of_it(self):
        self.assertEqual(self.wait([], [], [self.full(2, "passed")], refused=1), (2, 1))
        self.assertEqual(self.requests, 2)
        self.assertEqual(self.wait([], [self.full(2, "running")], [self.full(2, "passed")], refused=1), (2, 0))
        self.assertEqual(self.requests, 1)
        with self.assertRaisesRegex(release.ReleaseError, "does not answer"):
            self.wait([], refused=9)

    def test_its_own_run_gets_the_whole_time(self):
        first = [[self.full(1, "running")]] * 100
        self.assertEqual(self.wait(*first, *[[self.full(1, "unfinished")]] * 90, [self.full(2, "passed")]), (2, 1))

    def test_no_release_waits_for_the_weekly_run_at_full_size(self):
        usual = self.full(1, "passed")
        for state in ("running", "unfinished", "passed"):
            self.assertEqual(self.wait([self.full(2, state, is_full_size=True), usual]), (1, 0))
        # Nor does it stand in for the usual one.
        with self.assertRaisesRegex(release.ReleaseError, "Timed out"):
            self.wait([self.full(2, "passed", is_full_size=True)])
        self.assertIn("No full end-to-end run has tested this commit.", self.printed.getvalue())

    def test_a_failure_at_full_size_is_not_hidden_by_a_later_pass_at_half_size(self):
        with self.assertRaisesRegex(release.ReleaseError, "At full size: .*https://run/1"):
            self.wait([self.full(2, "passed"), self.full(1, "failed", is_full_size=True)])
        # Nor the other way round.
        with self.assertRaisesRegex(release.ReleaseError, "https://run/1"):
            self.wait([self.full(2, "passed", is_full_size=True), self.full(1, "failed")])

    def test_after_a_failure_at_full_size_a_later_commit_has_to_pass_there_too(self):
        failed, usual = self.full(1, "failed", "b" * 40, is_full_size=True), self.full(2, "passed")
        own = [self.full(3, state, is_full_size=True) for state in ("running", "passed", "failed")]
        older = mock.Mock()
        older.side_effect = lambda commit, earlier: commit == earlier or commit == SHA
        with mock.patch.object(self, "contains", older):
            self.assertEqual(self.wait([usual, failed], [usual, failed], [own[0], usual, failed], [own[1], usual, failed]), (2, 1))
            self.assertEqual((self.started, self.found), ([True], [2, 3]))
            with self.assertRaisesRegex(release.ReleaseError, "At full size: .*https://run/3"):
                self.wait([usual, failed], [own[2], usual, failed])
            # Both at once, where the commit has no run at all yet.
            self.wait([failed], [own[0], self.full(4, "running"), failed], [own[1], self.full(4, "passed"), failed])
            self.assertEqual((sorted(self.started), self.found), ([False, True], [4, 3]))

    def test_two_runs_of_its_own_do_not_outlast_the_job(self):
        broke_off, failed = self.full(1, "unfinished"), self.full(3, "failed", "b" * 40, is_full_size=True)
        own = self.full(2, "running")
        polls = [[self.full(1, "running")]] * 115 + [[broke_off]] + [[own, broke_off]] * 84
        with mock.patch.object(self, "contains", lambda commit, earlier: commit == earlier or commit == SHA):
            with self.assertRaisesRegex(release.ReleaseError, "Timed out .* rerun the release"):
                self.wait(*polls, [failed, own, broke_off])
        self.assertEqual(self.started, [False, True])
        self.assertEqual(self.clock.now(), 2 * release.E2E_TIMEOUT)

    def test_rejects_short_shas(self):
        with self.assertRaises(release.ReleaseError):
            release.wait_for_e2e("abc", list, None, self.fail)


class ApkVerificationTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)

    def apk(self, name, abis):
        path = self.root / name
        with zipfile.ZipFile(path, "w") as apk:
            apk.writestr("AndroidManifest.xml", "manifest")
            apk.writestr("classes.dex", "dex")
            for abi in abis:
                apk.writestr(f"lib/{abi}/libxul.so", abi)
        return path

    def verify(self, abi="arm64-v8a", abis=("arm64-v8a",), **overrides):
        options = {
            "package": "org.iloni.fetch.preview",
            "version_code": 1200000007,
            "version_name": "0.1.0-preview",
            "cert_sha256": CERT,
            "badging": badging(),
            "signature": APKSIGNER,
            "abis": abis if isinstance(abis, dict) else {abi: {"libxul.so", "libmozglue.so"} for abi in abis},
        }
        options.update(overrides)
        release.verify_apk(Path("fetch.apk"), abi, **options)

    def test_parsers(self):
        self.assertEqual(release.parse_badging(badging()), {"package": "org.iloni.fetch.preview", "versionCode": 1200000007, "versionName": "0.1.0-preview"})
        signed = release.parse_apksigner(APKSIGNER)
        self.assertEqual((signed["verified"], signed["schemes"]["v2"], signed["signers"], signed["digests"]), (True, True, 1, [CERT]))
        self.assertEqual(release.parse_keytool_sha256(keytool()), CERT)
        with self.assertRaises(release.ReleaseError):
            release.parse_keytool_sha256("no fingerprint")

    def test_accepts_the_release_signed_apk(self):
        self.verify()
        self.verify(abi="universal", abis=release.GECKO_ABIS)

    def test_rejects_wrong_apks(self):
        cases = {
            "package": {"badging": badging(package="org.iloni.fetch.dev")},
            "version code": {"badging": badging(code=1200000008)},
            "version name": {"badging": badging(name="0.1.0")},
            "unverified": {"signature": "DOES NOT VERIFY\nERROR: Missing META-INF/MANIFEST.MF\n"},
            "no v2": {"signature": APKSIGNER.replace("v2): true", "v2): false")},
            "other key": {"cert_sha256": "a" * 64},
            "debug key": {"signature": APKSIGNER.replace("CN=Fetch ephemeral test", "C=US, O=Android, CN=Android Debug")},
            "two signers": {"signature": APKSIGNER.replace("signers: 1", "signers: 2")},
            "missing abi": {"abi": "universal"},
            "extra abi": {"abis": ("arm64-v8a", "x86_64")},
            "x86 without the engine": {
                "abi": "universal",
                "abis": {**{abi: {"libxul.so"} for abi in release.GECKO_ABIS}, "x86": {"libandroidx.graphics.path.so"}},
            },
            "abi without the engine": {"abis": {"arm64-v8a": {"libandroidx.graphics.path.so"}}},
        }
        for name, overrides in cases.items():
            with self.subTest(name), self.assertRaises(release.ReleaseError):
                self.verify(**overrides)

    def test_reads_packaged_abis(self):
        self.assertEqual(
            release.apk_abis(self.apk("a.apk", ["arm64-v8a", "x86"])),
            {"arm64-v8a": {"libxul.so"}, "x86": {"libxul.so"}},
        )

    def test_checksum_line_matches_sha256sum(self):
        path = self.root / "fetch-1.0.0-universal.apk"
        path.write_bytes(b"apk")
        line = release.checksum_line(release.sha256_file(path), path.name)
        (self.root / f"{path.name}.sha256").write_text(line)
        if shutil.which("sha256sum"):
            subprocess.run(["sha256sum", "--check", "--strict", "--quiet", f"{path.name}.sha256"], cwd=self.root, check=True)
        self.assertRegex(line, r"^[0-9a-f]{64}  fetch-1\.0\.0-universal\.apk\n$")

    def test_package_verifies_names_checksums_and_describes_the_release(self):
        built = self.root / "build"
        built.mkdir()
        shutil.move(self.apk("app-preview-arm64-v8a-release.apk", ["arm64-v8a"]), built)
        shutil.move(self.apk("app-preview-universal-release.apk", release.GECKO_ABIS), built)
        tools = self.root / "tools"
        tools.mkdir()
        for tool, text in {"aapt2": badging(), "apksigner": APKSIGNER}.items():
            script = tools / tool
            script.write_text(f"#!/bin/sh\ncat <<'EOF'\n{text}EOF\n")
            script.chmod(script.stat().st_mode | stat.S_IXUSR)
        out = self.root / "assets"
        args = Namespace(
            channel="preview",
            version="0.1.0-preview",
            version_code=1200000007,
            apk_dir=str(built),
            out=str(out),
            build_tools=str(tools),
            cert_sha256=":".join(CERT[i : i + 2] for i in range(0, 64, 2)).upper(),
            commit=SHA,
        )
        with mock.patch("sys.stdout", io.StringIO()):
            release.package_command(args)
        self.assertEqual(
            sorted(path.name for path in out.iterdir()),
            [
                "fetch-0.1.0-preview-arm64-v8a.apk",
                "fetch-0.1.0-preview-arm64-v8a.apk.sha256",
                "fetch-0.1.0-preview-universal.apk",
                "fetch-0.1.0-preview-universal.apk.sha256",
                "fetch-release.json",
            ],
        )
        manifest = json.loads((out / "fetch-release.json").read_text())
        self.assertEqual(
            {key: manifest[key] for key in ("schemaVersion", "tag", "channel", "applicationId", "versionCode", "commit", "signingCertSha256")},
            {
                "schemaVersion": 1,
                "tag": "v0.1.0-preview",
                "channel": "preview",
                "applicationId": "org.iloni.fetch.preview",
                "versionCode": 1200000007,
                "commit": SHA,
                "signingCertSha256": CERT,
            },
        )
        arm = manifest["apks"][0]
        self.assertEqual((arm["abi"], arm["name"]), ("arm64-v8a", "fetch-0.1.0-preview-arm64-v8a.apk"))
        self.assertEqual(arm["sha256"], release.sha256_file(out / arm["name"]))
        self.assertEqual((out / f"{arm['name']}.sha256").read_text(), f"{arm['sha256']}  {arm['name']}\n")

        for change in [{"channel": "stable"}, {"version_code": 1300000000}, {"commit": "abc"}]:
            with self.subTest(change), self.assertRaises(release.ReleaseError):
                release.package_command(Namespace(**{**vars(args), **change}))


class CommandLineTest(unittest.TestCase):
    def test_metadata_writes_github_outputs(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "output"
            environment = {"GITHUB_OUTPUT": str(output), "GITHUB_REPOSITORY": "owner/repo", "GITHUB_RUN_NUMBER": "3", "GITHUB_REF_NAME": "v1.2.3"}
            with mock.patch.dict(os.environ, environment), mock.patch("sys.stdout", io.StringIO()):
                release.main(["metadata"])
            self.assertIn("version_code=1200000003\n", output.read_text())
            self.assertIn("prerelease=false\n", output.read_text())

    def test_reports_errors_without_a_traceback(self):
        result = subprocess.run(
            ["python3", "-I", str(SCRIPT), "promotion", "v1.0.0", "/nonexistent/releases.json"],
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 1)
        self.assertNotIn("Traceback", result.stderr)


if __name__ == "__main__":
    unittest.main()
