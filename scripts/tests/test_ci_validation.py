"""CI's gate job: the name it reports under, and when it passes. Each test takes an event
through ci.yml's own conditions and names and through scripts/ci-validation.sh, with GitHub's
answers standing in."""

import os
import subprocess
import tempfile
import unittest
from pathlib import Path

import test_release_workflows as workflows
from test_release_workflows import evaluate, pull_request

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "scripts" / "ci-validation.sh"
APPROVAL = "merge on pass"
BEFORE_APPROVAL = "checks before approval"

# Applies the query's own conclusion filter to the conclusions in $CONCLUSIONS, once it has failed as often as asked.
FAKE_GH = """#!/usr/bin/env bash
printf '%s\\n' "$*" >> "$CALLS"
[[ $(wc -l < "$CALLS") -gt ${FAILURES:-0} ]] || { echo 'HTTP 502' >&2; exit 1; }
[[ "$*" == *'select(.conclusion == "success")'* ]] || exit 3
for conclusion in $CONCLUSIONS; do [[ $conclusion != success ]] || echo 1; done
"""


def other_event(name, ref="refs/heads/main"):
    return {"event_name": name, "ref": ref, "sha": "abc", "run_id": 7, "event": {}}


class Gate:
    """What a run reports: `name` and `passed`, or no name when its gate is skipped."""

    def __init__(self, name=None, passed=None, output="", calls=()):
        self.name, self.passed, self.output, self.calls = name, passed, output, calls


@unittest.skipIf(workflows.yaml is None, "PyYAML is not installed; CI runs these checks.")
class GateTest(unittest.TestCase):
    def setUp(self):
        self.ci = workflows.load("ci.yml")
        self.jobs = self.ci["jobs"]
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        gh = self.folder / "gh"
        gh.write_text(FAKE_GH, encoding="utf-8")
        gh.chmod(0o755)

    def script(self, step, github, needs, *args, **extra):
        """Runs ci-validation.sh with the environment `step` gives it."""
        env = {"PATH": f"{self.folder}:{os.environ['PATH']}", "GITHUB_REPOSITORY": "o/r", "RETRY_SECONDS": "0"}
        for name, value in step["env"].items():
            if name not in ("GH_TOKEN", "PR_APPROVED_NOW"):
                result = evaluate(value, github, needs)
                env[name] = "" if result is None else str(result).lower() if isinstance(result, bool) else str(result)
        env.update(extra)
        return subprocess.run(["bash", str(SCRIPT), *args], env=env, capture_output=True, text=True, timeout=30)

    def run_ci(self, github, check="success", cancelled=False, before=(), failures=0, approved_now=None, source="",
               script_tests="success"):
        """`check` and `script_tests` are how those jobs end if they run, `before` the conclusions of the `validation`
        runs its commit already has, `failures` how often GitHub fails to list them, and `source`
        the earlier run that scripts/ci-reuse.py found."""
        if github["event_name"] == "pull_request":
            github["event"]["pull_request"]["head"] = {"sha": "f00d"}
        calls = self.folder / "calls"
        calls.write_text("", encoding="utf-8")
        needs = {}
        naming = self.jobs["gate-name"]
        if evaluate(naming["if"], github, cancelled=cancelled):
            step = next(step for step in naming["steps"] if step.get("id") == "plan")
            named = self.script(step, github, needs, "plan", CALLS=str(calls), CONCLUSIONS=" ".join(before), FAILURES=str(failures))
            outputs = dict(line.split("=", 1) for line in named.stdout.splitlines())
            outputs["source"] = source
            needs["gate-name"] = {"result": "failure" if named.returncode else "success", "outputs": outputs}
        else:
            needs["gate-name"] = {"result": "skipped", "outputs": {}}
        self.assertEqual(self.jobs["check"]["needs"], ["gate-name"])
        # Without a status function in its condition, a job also needs those before it to succeed.
        self.checks = needs["gate-name"]["result"] == "success" and evaluate(self.jobs["check"]["if"], github, needs)
        needs["check"] = {"result": check if self.checks else "skipped"}
        self.assertEqual(self.jobs["script-tests"]["needs"], ["gate-name"])
        needs["script-tests"] = {"result": script_tests if self.checks else "skipped"}
        gate = self.jobs["gate"]
        name = evaluate(gate["name"], github, needs)
        if not evaluate(gate["if"], github, needs, cancelled):
            self.assertNotEqual(name, "validation", "A skipped job named validation passes as a required check.")
            return Gate()
        labels = [label["name"] for label in github["event"].get("pull_request", {}).get("labels", [])]
        if approved_now is None:
            approved_now = APPROVAL in labels
        verified = "" if APPROVAL not in labels else str(approved_now).lower()
        ended = self.script(gate["steps"][-1], github, needs, PR_APPROVED_NOW=verified)
        return Gate(name, ended.returncode == 0, ended.stdout + ended.stderr, calls.read_text(encoding="utf-8").splitlines())

    def assertGate(self, gate, name, passed):
        self.assertEqual((gate.name, gate.passed), (name, passed), gate.output)

    def test_before_approval_the_gate_has_the_result_of_check(self):
        for action in ("opened", "synchronize", "reopened"):
            for check, passed in (("success", True), ("failure", False), ("cancelled", False)):
                with self.subTest(action=action, check=check):
                    self.assertGate(self.run_ci(pull_request(action, "maintenance"), check), BEFORE_APPROVAL, passed)

    def test_before_approval_a_superseded_run_reports_nothing(self):
        for check in ("cancelled", "success", "failure"):
            with self.subTest(check):
                self.assertIsNone(self.run_ci(pull_request("synchronize"), check, cancelled=True).name)

    def test_with_approval_only_a_passed_check_validates(self):
        for github in (
            pull_request("labeled", APPROVAL, changed=APPROVAL),
            pull_request("synchronize", APPROVAL),
            pull_request("reopened", "maintenance", APPROVAL),
        ):
            for check in ("success", "failure", "cancelled", "skipped", ""):
                with self.subTest(action=github["event"]["action"], check=check):
                    self.assertGate(self.run_ci(github, check), "validation", check == "success")
            self.assertGate(self.run_ci(github, "cancelled", cancelled=True), "validation", False)

    def test_approval_withdrawn_meanwhile_does_not_validate(self):
        github = pull_request("labeled", APPROVAL, changed=APPROVAL)
        self.assertGate(self.run_ci(github, approved_now=False), "validation", False)
        self.assertGate(self.run_ci(github, approved_now=False, cancelled=True), "validation", False)

    def test_removing_the_label_fails_validation(self):
        github = pull_request("unlabeled", "maintenance", changed=APPROVAL)
        for before in ((), ("failure",), ("success",)):
            for cancelled in (False, True):
                with self.subTest(before=before, cancelled=cancelled):
                    self.assertGate(self.run_ci(github, before=before, cancelled=cancelled), "validation", False)
                    # A pass is taken back at once; a commit without one still gets its test.
                    self.assertEqual(self.checks, "success" not in before)

    def test_adding_the_label_again_validates_the_same_commit(self):
        github = pull_request("labeled", APPROVAL, changed=APPROVAL)
        self.assertGate(self.run_ci(github, before=("failure", "success")), "validation", True)
        self.assertTrue(self.checks)

    def test_an_old_pass_is_replaced_whatever_brought_the_commit_back(self):
        for action in ("reopened", "opened", "synchronize"):
            for cancelled in (False, True):
                with self.subTest(action=action, cancelled=cancelled):
                    gate = self.run_ci(pull_request(action), before=("failure", "success"), cancelled=cancelled)
                    self.assertGate(gate, "validation", False)
                    self.assertFalse(self.checks, "The old pass would stand until check ends.")
                    self.assertIn("commits/f00d/check-runs?check_name=validation&filter=all", gate.calls[0])

    def test_an_old_failure_needs_no_replacing(self):
        self.assertGate(self.run_ci(pull_request("reopened"), before=("failure", "cancelled")), BEFORE_APPROVAL, True)

    def test_without_an_answer_about_old_passes_validation_fails(self):
        gate = self.run_ci(pull_request("synchronize"), failures=2)
        self.assertGate(gate, BEFORE_APPROVAL, True)
        self.assertEqual(len(gate.calls), 3)
        for cancelled in (False, True):
            gate = self.run_ci(pull_request("synchronize"), failures=3, cancelled=cancelled)
            self.assertGate(gate, "validation", False)
            self.assertIn("re-run it", gate.output)

    def test_an_unrelated_label_reports_nothing_under_either_name(self):
        for action in ("labeled", "unlabeled"):
            for labels in ((), (APPROVAL,)):
                with self.subTest(action=action, labels=labels):
                    github = pull_request(action, *labels, changed="maintenance")
                    self.assertIsNone(self.run_ci(github).name)
                    self.assertFalse(self.checks)
                    self.assertEqual(evaluate(self.jobs["gate"]["name"], github, {"gate-name": {"result": "skipped"}}), "Unrelated label")

    def test_everything_but_a_pull_request_reports_validation(self):
        for event in ("push", "merge_group", "workflow_dispatch", "workflow_call"):
            for check, passed in (("success", True), ("failure", False), ("cancelled", False), ("skipped", False)):
                with self.subTest(event=event, check=check):
                    gate = self.run_ci(other_event(event), check)
                    self.assertGate(gate, "validation", passed)
                    self.assertEqual(gate.calls, [])
        self.assertGate(self.run_ci(other_event("push"), "cancelled", cancelled=True), "validation", False)
        self.assertGate(self.run_ci(other_event("schedule")), "validation", False)

    def test_a_run_by_hand_validates_only_main_and_tags(self):
        for ref in ("refs/heads/main", "refs/tags/v1.2.3", "refs/tags/v1.2.3-preview"):
            with self.subTest(ref):
                self.assertGate(self.run_ci(other_event("workflow_dispatch", ref)), "validation", True)
        # A branch may be a PR's, and may be named after anything.
        for ref in ("refs/heads/fix/a-bug", "refs/heads/main2", "refs/heads/refs/tags/v1", ""):
            for check, passed in (("success", True), ("failure", False)):
                with self.subTest(ref=ref, check=check):
                    self.assertGate(self.run_ci(other_event("workflow_dispatch", ref), check), BEFORE_APPROVAL, passed)

    def test_releases_require_the_names_ci_reports(self):
        self.assertEqual(workflows.release.commit_runs.REQUIRED_CI_JOBS, ("check", "script-tests", "validation"))
        for job in ("check", "script-tests"):
            self.assertNotIn("name", self.jobs[job])

    def test_failed_script_tests_fail_the_gate_like_check(self):
        for github, name in (
            (pull_request("synchronize"), BEFORE_APPROVAL),
            (pull_request("labeled", APPROVAL, changed=APPROVAL), "validation"),
            (other_event("push"), "validation"),
        ):
            for ended in ("failure", "cancelled", "skipped", ""):
                with self.subTest(event=github["event_name"], name=name, ended=ended):
                    gate = self.run_ci(github, script_tests=ended)
                    self.assertGate(gate, name, False)
                    self.assertIn("'script-tests' must pass", gate.output)

    def test_the_scripts_tests_run_in_their_own_job(self):
        """Quick ones always. Slow ones unless the plan, by main's scripts and before anything of the change runs, says
        otherwise, and then without the files that the plan goes by them not reading."""
        self.assertIn("./scripts/dev.sh check --without-script-tests --console=plain", [step.get("run") for step in self.jobs["check"]["steps"]])
        job = self.jobs["script-tests"]
        checkout, _, plan, java, quick, hide, slow = job["steps"]
        self.assertEqual(checkout["with"], {"persist-credentials": False, "fetch-depth": 2})
        self.assertEqual(
            plan["run"].splitlines(),
            ['git worktree add --quiet --detach "$RUNNER_TEMP/before" HEAD^1', 'python3 -I "$RUNNER_TEMP/before/scripts/script-tests.py" plan'],
        )
        self.assertTrue(plan["continue-on-error"])
        self.assertLess(plan["timeout-minutes"], job["timeout-minutes"])
        self.assertEqual((plan["id"], plan["if"]), ("plan", "github.event_name == 'pull_request'"))
        self.assertIn("setup-java", java["uses"])
        self.assertEqual((quick["run"], quick.get("if")), ("./scripts/dev.sh script-tests quick", None))
        self.assertEqual(hide["run"], "python3 -I scripts/script-tests.py hide")
        self.assertEqual(slow["run"], "./scripts/dev.sh script-tests slow")
        for step in (hide, slow):
            self.assertEqual(step["if"], "steps.plan.outputs.slow != 'false'")
            self.assertNotIn("continue-on-error", step)
        self.assertEqual(set(job["permissions"].values()), {"read"})

    def test_an_earlier_pass_of_the_same_files_is_not_repeated(self):
        for github in (other_event("push"), pull_request("labeled", APPROVAL, changed=APPROVAL)):
            with self.subTest(github["event_name"]):
                gate = self.run_ci(github, source="123")
                self.assertGate(gate, "validation", True)
                self.assertFalse(self.checks)
                self.assertIn("https://github.com/o/r/actions/runs/123", gate.output)

    def test_an_earlier_pass_does_not_stand_in_for_the_approval(self):
        labeled = pull_request("labeled", APPROVAL, changed=APPROVAL)
        self.assertGate(self.run_ci(labeled, source="123", approved_now=False), "validation", False)
        self.assertGate(self.run_ci(pull_request("unlabeled", changed=APPROVAL), source="123"), "validation", False)
        for before in ((), ("success",)):
            gate = self.run_ci(pull_request("reopened"), before=before, source="123")
            self.assertGate(gate, "validation" if before else BEFORE_APPROVAL, not before)

    def test_only_skipped_jobs_may_go_by_an_earlier_pass(self):
        step = self.jobs["gate"]["steps"][-1]
        github = other_event("push")
        for source, result, passed in (
            ("123", "skipped", True), ("123", "failure", False), ("123", "cancelled", False), ("123", "", False),
            ("", "skipped", False), ("none", "skipped", False), ("0", "skipped", False), ("1 2", "skipped", False),
            ("", "success", True),
        ):
            with self.subTest(source=source, result=result):
                needs = {"gate-name": {"result": "success", "outputs": {"name": "validation", "source": source}},
                         "check": {"result": result}, "script-tests": {"result": result}}
                self.assertEqual(self.script(step, github, needs).returncode == 0, passed)

    def test_every_job_that_tests_the_content_is_required(self):
        """One more goes in CONTENT_JOBS, in the gate's `needs` and in its CHECK_RESULTS."""
        content = workflows.release.commit_runs.CONTENT_JOBS
        step = self.jobs["gate"]["steps"][-1]
        self.assertEqual(set(self.jobs["gate"]["needs"]), {*content, "gate-name"})
        github = other_event("push")
        for failing in (None, *content):
            needs = {name: {"result": "failure" if name == failing else "success"} for name in content}
            needs["gate-name"] = {"result": "success", "outputs": {"name": "validation"}}
            self.assertEqual(self.script(step, github, needs).returncode == 0, failing is None, failing)
        self.assertNotEqual(self.script(step, github, needs, CHECK_RESULTS="").returncode, 0)
        self.assertNotEqual(self.script(step, github, needs, CHECK_RESULTS="check=success other=failure").returncode, 0)

    def test_the_names_that_later_runs_look_for(self):
        """scripts/commit-runs.py finds the tested commit and the reused run by the names of steps."""
        commit_runs = workflows.release.commit_runs
        sha = "a" * 40
        for job in commit_runs.CONTENT_JOBS:
            names = [step.get("name", "") for step in self.jobs[job]["steps"]]
            found = [name for name in names if commit_runs.TESTED.fullmatch(name.replace("${{ github.sha }}", sha))]
            self.assertEqual(len(found), 1, names)
            step = self.jobs[job]["steps"][names.index(found[0])]
            self.assertEqual(step["run"], 'test "$(git rev-parse HEAD)" = "$GITHUB_SHA"')
            self.assertEqual(self.jobs[job]["if"], self.jobs["check"]["if"])
        for step in (step for job in self.jobs.values() for step in job["steps"]):
            self.assertNotIn("if", step if step.get("name", "").startswith("Test commit") else {})
        name = self.jobs["gate"]["steps"][-1]["name"]
        for source, expected in (("123", "123"), ("", None)):
            match = commit_runs.REUSED.fullmatch(evaluate(name, other_event("push"), {"gate-name": {"outputs": {"source": source}}}))
            self.assertEqual(match and match[1], expected)

    def test_a_change_does_not_decide_whether_it_is_tested(self):
        """The scripts that do are main's from before it, and run before anything of the change does."""
        naming = self.jobs["gate-name"]
        checkout, earlier, *others = naming["steps"]
        self.assertEqual(checkout["with"]["fetch-depth"], 2)
        self.assertEqual(earlier["id"], "earlier")
        self.assertEqual(naming["outputs"]["source"], "${{ steps.earlier.outputs.source }}")
        self.assertEqual(
            earlier["run"].splitlines(),
            ['git worktree add --quiet --detach "$RUNNER_TEMP/before" HEAD^1', 'python3 -I "$RUNNER_TEMP/before/scripts/ci-reuse.py"'],
        )
        self.assertTrue(earlier["continue-on-error"])
        # So the gate's name is still found out if it hangs.
        self.assertLess(earlier["timeout-minutes"], naming["timeout-minutes"])
        self.assertTrue(evaluate(earlier["if"], other_event("push")) and evaluate(earlier["if"], pull_request("labeled")))
        self.assertFalse(evaluate(earlier["if"], other_event("workflow_dispatch")))

    def test_marking_ready_starts_no_run_to_cancel_the_approved_one(self):
        self.assertEqual(
            self.ci["on"]["pull_request"]["types"], ["opened", "synchronize", "reopened", "labeled", "unlabeled"]
        )

    def test_the_gate_only_reads(self):
        for job in ("gate-name", "gate"):
            self.assertEqual(set(self.jobs[job]["permissions"].values()), {"read"})


if __name__ == "__main__":
    unittest.main()
