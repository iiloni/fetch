"""Tests for scripts/script-tests.py: which tests run, and that CI leaves the slow ones out only if that is certain."""

import importlib.util
import os
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from unittest import mock

import test_ci_reuse
from test_ci_reuse import REPOSITORY, ROOT, ci_reuse, skipped, step

spec = importlib.util.spec_from_file_location("script_tests", ROOT / "scripts" / "script-tests.py")
script_tests = importlib.util.module_from_spec(spec)
spec.loader.exec_module(script_tests)

GREEN = [step("check"), step("script-tests"), step("validation")]


class ChosenTest(unittest.TestCase):
    def test_every_file_is_either_slow_or_quick(self):
        there = {path.name for path in (ROOT / "scripts" / "tests").glob("test_*.py")}
        slow, quick = script_tests.chosen(["slow"]), script_tests.chosen(["quick"])
        self.assertEqual(slow, list(script_tests.SLOW))
        self.assertEqual(sorted(slow + quick), sorted(there))
        self.assertEqual(script_tests.chosen([]), slow + quick)

    def test_files_go_by_a_part_of_their_name(self):
        self.assertEqual(script_tests.chosen(["commit_runs", "dev_turns.py"]), ["test_dev_turns.py", "test_commit_runs.py"])
        with self.assertRaisesRegex(SystemExit, "'nothing'"):
            script_tests.chosen(["commit_runs", "nothing"])

    def test_a_renamed_slow_file_is_loud(self):
        with tempfile.TemporaryDirectory() as folder, self.assertRaisesRegex(SystemExit, "is in SLOW"):
            script_tests.chosen([], Path(folder))

    def test_a_failure_in_one_file_fails_the_run_and_is_shown(self):
        with tempfile.TemporaryDirectory() as folder:
            for name, result in (("good", "True"), ("bad", "False")):
                Path(folder, f"test_{name}.py").write_text(
                    f"import unittest\nclass T(unittest.TestCase):\n    def test(self): self.assertTrue({result})\n"
                )
            printed = StringIO()
            with mock.patch.object(script_tests, "TESTS", Path(folder)), mock.patch.object(script_tests, "SLOW", ()), \
                    mock.patch.object(script_tests, "chosen", return_value=["test_bad.py", "test_good.py"]), redirect_stdout(printed):
                self.assertEqual(script_tests.run([]), 1)
        self.assertRegex(printed.getvalue(), r"test_good\.py: passed")
        self.assertRegex(printed.getvalue(), r"(?s)test_bad\.py: FAILED.*False is not true.*Failed: test_bad\.py")


class UnreadTest(unittest.TestCase):
    def test_what_is_and_is_not_read(self):
        for path in ("AGENTS.md", "app/src/main/kotlin/New.kt", "docs/a/new.md", "scripts/release.sh", "scripts/tests/test_new.py",
                     "scripts/tests/dev_console.test.mjs", "scripts/tests/test_dev_console.py", ".github/workflows/e2e.yml", "build.gradle.kts"):
            self.assertTrue(script_tests.UNREAD.fullmatch(path), path)
        for path in ("scripts/dev.sh", "scripts/e2e.py", "scripts/new.py", "scripts/tests/fake_new.py", "scripts/tests/test_dev_new.py",
                     "scripts/tests/helper.py", "new/file.txt", "new.txt", ".github/workflows/new.yml", ".github/actions/setup/action.yml", ".gitignore", "", "docs", "docs/two\nlines.md",
                     # What decides, or runs them.
                     ".github/workflows/ci.yml", "scripts/script-tests.py", "scripts/ci-reuse.py", "scripts/commit-runs.py",
                     *(f"scripts/tests/{name}" for name in script_tests.SLOW)):
            self.assertFalse(script_tests.UNREAD.fullmatch(path), path)

    def test_every_listed_script_exists(self):
        group = script_tests.UNREAD.pattern.split("scripts/(")[1].split(")\n")[0]
        for name in group.replace(r"release\.(py|sh)", r"release\.py | release\.sh").replace("\\", "").split("|"):
            self.assertTrue((ROOT / "scripts" / name.strip()).is_file(), name)


class HideTest(unittest.TestCase):
    @unittest.skipIf(os.geteuid() == 0, "root reads everything")
    def test_only_what_the_slow_tests_read_is_left(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            paths = ["AGENTS.md", "app/src/a.kt", ".github/workflows/ci.yml", ".github/workflows/e2e.yml", "scripts/dev.sh", "scripts/release.py", "odd.txt"]
            for path in paths:
                (root / path).parent.mkdir(parents=True, exist_ok=True)
                (root / path).write_text("x")
            subprocess.run(["git", "init", "-q", folder], check=True)
            subprocess.run(["git", "add", "-A"], cwd=folder, check=True)
            try:
                with redirect_stdout(StringIO()):
                    script_tests.hide(root)
                readable = {path for path in paths if os.access(root / path, os.R_OK)}
                self.assertEqual(readable, {".github/workflows/ci.yml", "scripts/dev.sh", "odd.txt"})
                # Not even the names, where nothing in a folder is read.
                with self.assertRaises(PermissionError):
                    os.listdir(root / "app")
            finally:
                (root / "app").chmod(0o700)

    @unittest.skipIf(os.geteuid() == 0, "root reads everything")
    def test_a_hidden_script_cannot_be_imported_from_its_bytecode(self):
        with tempfile.TemporaryDirectory() as folder:
            tests = Path(folder, "scripts", "tests")
            tests.mkdir(parents=True)
            (tests / "test_hidden.py").write_text("")
            # Otherwise the whole folder would be hidden.
            (tests.parent / "dev.sh").write_text("")
            subprocess.run(["git", "init", "-q", folder], check=True)
            subprocess.run(["git", "add", "-A"], cwd=folder, check=True)
            load = [sys.executable, "-I", "-c", "import sys; sys.path.insert(0, sys.argv[1]); import test_hidden", str(tests)]
            subprocess.run(load, check=True)
            self.assertTrue((tests / "__pycache__").is_dir())
            with redirect_stdout(StringIO()):
                script_tests.hide(Path(folder))
            self.assertIn("PermissionError", subprocess.run(load, capture_output=True, text=True).stderr)

    def test_it_leaves_a_checkout_of_ones_own_alone(self):
        with mock.patch.dict(os.environ, {"GITHUB_ACTIONS": ""}), mock.patch.object(script_tests, "hide") as hide:
            with self.assertRaisesRegex(SystemExit, "on GitHub"):
                script_tests.main(["hide"])
        hide.assert_not_called()


class PlanTest(test_ci_reuse.Case):
    """A pull request that changes only the app, merged with a commit of main whose run 20 has passed."""

    def setUp(self):
        super().setUp()
        self.mains = [self.of_main()]
        self.jobs[20] = GREEN

    def of_main(self, **changed):
        return {
            "id": 20, "head_sha": self.base, "path": ".github/workflows/ci.yml", "event": "push", "head_branch": "main",
            "status": "completed", "conclusion": "success", "html_url": "https://run/20", **changed,
        }

    def api(self, *args):
        if args[-1] == f"repos/{REPOSITORY}/actions/workflows/ci.yml/runs?head_sha={self.base}&per_page=100":
            return {"workflow_runs": self.mains}
        return super().api(*args)

    def why(self, api=None, **environment):
        environment = {
            "GITHUB_EVENT_NAME": "pull_request", "GITHUB_RUN_ATTEMPT": "1", "GITHUB_REPOSITORY": REPOSITORY,
            "GITHUB_SHA": self.git("rev-parse", "HEAD"), **environment,
        }
        return script_tests.why_run(environment, self.root, ci_reuse, api or self.api)

    def changing(self, *paths):
        self.git("checkout", "-q", "--detach", self.base)
        for path in paths:
            self.write(path, "changed")
        self.merged(self.base, self.commit())

    def test_a_change_to_the_app_alone_leaves_them_out(self):
        self.assertIsNone(self.why())

    def test_what_they_read_runs_them_also_beside_other_changes(self):
        for path in ("scripts/dev.sh", "scripts/tests/fake_memory.py", ".github/workflows/ci.yml", "somewhere/new.txt"):
            with self.subTest(path):
                self.changing(path)
                self.assertIn(f"changes {path}", self.why())
                self.changing(path, "app/a.kt")
                self.assertIn(f"changes {path}", self.why())

    def test_a_deleted_or_moved_file_counts(self):
        self.git("checkout", "-q", "main")
        self.write("scripts/dev.sh", "one")
        self.base = self.commit()
        self.mains = [self.of_main()]
        self.git("checkout", "-q", "--detach", self.base)
        (self.root / "docs").mkdir()
        self.git("mv", "scripts/dev.sh", "docs/dev.sh")
        self.merged(self.base, self.commit())
        self.assertIn("changes scripts/dev.sh", self.why())

    def test_only_a_pull_requests_first_attempt_leaves_them_out(self):
        for event in ("push", "merge_group", "workflow_dispatch", "workflow_call"):
            self.assertIn("Only a pull request", self.why(GITHUB_EVENT_NAME=event))
        self.assertIn("run again", self.why(GITHUB_RUN_ATTEMPT="2"))

    def test_what_is_no_merge_runs_them(self):
        self.git("checkout", "-q", "--detach", self.head)
        self.assertIn("not a merge", self.why())

    def test_main_has_to_have_passed(self):
        """Main goes by this pull request's run later, which would otherwise turn a red main green."""
        for mains, jobs in (
            ([], GREEN),
            ([self.of_main(status="in_progress", conclusion=None)], GREEN),
            ([self.of_main(conclusion="failure")], GREEN),
            ([self.of_main(event="pull_request")], GREEN),
            # From before there was this job, or without its result.
            ([self.of_main()], [step("check"), step("validation")]),
            ([self.of_main()], [step("check"), step("script-tests", "failure"), step("validation")]),
        ):
            with self.subTest(mains=mains, jobs=jobs):
                self.mains, self.jobs[20] = mains, jobs
                self.assertIn("main's CI has not passed", self.why())

    def test_main_may_itself_have_gone_by_an_earlier_run(self):
        gate = {**step("validation"), "steps": [step("Require the checks of run 10")]}
        self.jobs[20] = [skipped(), {**skipped(), "name": "script-tests"}, gate]
        self.assertIsNone(self.why())
        self.jobs[10] = [step("check")]
        with redirect_stdout(StringIO()):
            self.assertIn("main's CI has not passed", self.why())

    def plan(self, api):
        """The script as CI starts it: its output, and what it prints."""
        self.git("checkout", "-q", "--detach", self.merge)
        with tempfile.TemporaryDirectory() as folder:
            output, printed = Path(folder) / "output", StringIO()
            environment = {
                "GITHUB_EVENT_NAME": "pull_request", "GITHUB_RUN_ATTEMPT": "1", "GITHUB_REPOSITORY": REPOSITORY, "GITHUB_SHA": self.merge,
                "GITHUB_OUTPUT": str(output), "GITHUB_STEP_SUMMARY": str(Path(folder) / "summary"),
            }
            with mock.patch.dict(os.environ, environment), mock.patch.object(ci_reuse.commit_runs, "gh_api", api), \
                    mock.patch.object(script_tests, "script", return_value=ci_reuse), \
                    mock.patch.object(Path, "cwd", return_value=self.root), redirect_stdout(printed):
                self.assertEqual(script_tests.plan(), 0)
            return output.read_text(), printed.getvalue()

    def test_the_plan_is_an_output(self):
        output, printed = self.plan(self.api)
        self.assertEqual(output, "slow=false\n")
        self.assertNotIn("::warning", printed)
        self.mains = []
        self.assertEqual(self.plan(self.api)[0], "slow=true\n")

    def test_whatever_goes_wrong_runs_them_with_a_warning(self):
        def refused(*_):
            raise subprocess.CalledProcessError(1, "gh")

        for api in (refused, lambda *_: None, lambda *_: {"message": "Not Found"}, lambda *_: "text"):
            output, printed = self.plan(api)
            self.assertEqual(output, "slow=true\n")
            self.assertIn("::warning title=", printed)


if __name__ == "__main__":
    unittest.main()
