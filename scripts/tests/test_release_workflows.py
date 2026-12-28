"""Structural checks of the GitHub workflows, the release ones above all: pinned actions,
least privilege, no expressions inside scripts, and the release contract that
docs/releases.md and the self-updater rely on."""

import importlib.util
import os
import re
import shlex
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
WORKFLOWS = ROOT / ".github" / "workflows"
SDK_WORKFLOWS = ("ci.yml", "darkreader-bump.yml", "e2e.yml", "geckoview-bump.yml", "release.yml", "ublock-bump.yml")
spec = importlib.util.spec_from_file_location("release", ROOT / "scripts" / "release.py")
release = importlib.util.module_from_spec(spec)
# Dataclasses look their module up in sys.modules while it executes (Python 3.14 needs it).
sys.modules[spec.name] = release
spec.loader.exec_module(release)

try:
    import yaml
except ImportError:  # pragma: no cover - depends on the host
    yaml = None
    if os.environ.get("GITHUB_ACTIONS") == "true":
        raise


def load(name):
    with open(WORKFLOWS / name, encoding="utf-8") as source:
        workflow = yaml.safe_load(source)
    # YAML 1.1 reads the bare key `on` as true.
    workflow["on"] = workflow.pop(True, workflow.get("on"))
    return workflow


def steps(workflow):
    for job_name, job in workflow["jobs"].items():
        for step in job.get("steps", []):
            yield job_name, step


def expand(text, env):
    """Resolves the `$NAME` references `env` defines, leaving the runner's own (ANDROID_HOME)."""
    return re.sub(r"\$\{?(\w+)\}?", lambda match: str(env.get(match[1], match[0])), text)


def sdk_packages(workflow):
    """The packages each sdkmanager step installs, as the shell passes them, by job."""
    packages = {}
    for job, step in steps(workflow):
        env = {**workflow.get("env", {}), **workflow["jobs"][job].get("env", {}), **step.get("env", {})}
        for line in step.get("run", "").replace("\\\n", " ").splitlines():
            words = shlex.split(line, comments=True) if "sdkmanager" in line else []
            if words and words[0].endswith("/sdkmanager"):
                found = [expand(word, env) for word in words[1:] if not word.startswith("--")]
                packages.setdefault(job, []).extend(found)
    return packages


@unittest.skipIf(yaml is None, "PyYAML is not installed; CI runs these checks.")
class AllWorkflowsTest(unittest.TestCase):
    def setUp(self):
        self.workflows = {path.name: load(path.name) for path in sorted(WORKFLOWS.glob("*.yml"))}

    def test_every_action_is_pinned_to_a_full_commit(self):
        for name, workflow in self.workflows.items():
            for job, step in steps(workflow):
                if "uses" in step:
                    with self.subTest(workflow=name, job=job, uses=step["uses"]):
                        self.assertRegex(step["uses"], r"^[\w.-]+/[\w./-]+@[0-9a-f]{40}$")

    def test_default_permissions_are_read_only(self):
        # The AI review workflow comments on PRs, so its default grants that and no more.
        for name, workflow in self.workflows.items():
            if name == "ai-review.yml":
                continue
            with self.subTest(workflow=name):
                self.assertEqual(workflow["permissions"], {"contents": "read"})

    def test_scripts_never_interpolate_expressions(self):
        # Inputs, tags and secrets reach scripts through env, never pasted into the shell text.
        for name, workflow in self.workflows.items():
            for job, step in steps(workflow):
                if "run" in step:
                    with self.subTest(workflow=name, job=job, step=step.get("name", step["run"][:40])):
                        self.assertNotIn("${{", step["run"])

    def test_sdkmanager_installs_packages_by_semicolon_id(self):
        # sdkmanager finds no package named by its directory, such as build-tools/36.0.0.
        for name in SDK_WORKFLOWS:
            packages = [package for found in sdk_packages(self.workflows[name]).values() for package in found]
            with self.subTest(workflow=name):
                self.assertTrue(any(package.startswith("build-tools;") for package in packages), packages)
                # The two whose id has no version in it.
                for package in set(packages) - {"emulator", "platform-tools"}:
                    self.assertRegex(package, r"^[a-z][a-z-]*(;[\w.-]+)+$")

    def test_every_workflow_that_builds_installs_the_same_sdk(self):
        installed = {}
        for name, workflow in self.workflows.items():
            for job, packages in sdk_packages(workflow).items():
                installed[f"{name}: {job}"] = sorted(p for p in packages if p.startswith(("platforms;", "build-tools;")))
        self.assertEqual({key.split(":")[0] for key in installed}, set(SDK_WORKFLOWS))
        self.assertEqual(len({tuple(packages) for packages in installed.values()}), 1, installed)

    def test_secrets_appear_only_in_step_environments(self):
        for name in self.workflows:
            text = (WORKFLOWS / name).read_text(encoding="utf-8")
            for line in text.splitlines():
                if "${{ secrets." in line:
                    with self.subTest(workflow=name, line=line.strip()):
                        self.assertRegex(line.strip(), r"^[A-Z0-9_]+: \$\{\{ secrets\.[A-Z0-9_]+ \}\}$")


def evaluate(expression, github, needs=None, cancelled=False):
    """What a workflow expression comes to, for the few operators the label conditions use.
    `needs` has the jobs an expression may ask about, as GitHub's own context does."""
    text = re.sub(r"^\$\{\{(.*)\}\}$", r"\1", expression.strip(), flags=re.DOTALL)
    text = text.replace("github.event.pull_request.labels.*.name", "labels")
    text = re.sub(r"!(?!=)", " not ", text.replace("&&", " and ").replace("||", " or "))

    def lookup(match):
        root, *names = match[0].split(".")
        value = {"github": github, "needs": needs}[root]
        for name in names:
            value = (value or {}).get(name)
        return repr(value)

    text = re.sub(r"\b(?:github|needs)(\.[\w-]+)+(?!\w)", lookup, text)
    labels = [label["name"] for label in github["event"].get("pull_request", {}).get("labels", [])]
    names = {"labels": labels, "contains": lambda values, wanted: wanted in values, "true": True, "false": False}
    names["format"] = lambda form, *values: form.format(*values)
    names.update(always=lambda: True, cancelled=lambda: cancelled)
    return eval(" ".join(text.split()), {"__builtins__": {}}, names)  # noqa: S307 - our own workflow


def pull_request(action, *labels, changed=None, run_id=7):
    event = {"action": action, "pull_request": {"number": 5, "labels": [{"name": name} for name in labels]}}
    if changed:
        event["label"] = {"name": changed}
    return {"event_name": "pull_request", "ref": "refs/pull/5/merge", "sha": "abc", "run_id": run_id, "event": event}


@unittest.skipIf(yaml is None, "PyYAML is not installed; CI runs these checks.")
class LabelTest(unittest.TestCase):
    """What the `run e2e` label starts, and what it and other labels leave alone."""

    def setUp(self):
        self.e2e, self.ci = load("e2e.yml"), load("ci.yml")

    def runs(self, github, plan=None, cancelled=False, mode="full"):
        """Whether the shards do. [plan] is what that job came to, where its own condition lets it run."""
        planned = evaluate(self.e2e["jobs"]["plan"]["if"], github)
        needs = {"plan": {"result": (plan or "success") if planned else "skipped", "outputs": {"mode": mode} if planned else {}}}
        return bool(evaluate(self.e2e["jobs"]["shard"]["if"], github, needs, cancelled))

    def group(self, workflow, github):
        name, expression = re.fullmatch(r"(\w+-)(\$\{\{.*\}\})", workflow["concurrency"]["group"], re.DOTALL).groups()
        return f"{name}{evaluate(expression, github)}"

    def test_the_label_runs_the_tests_now_and_on_later_pushes(self):
        self.assertTrue(self.runs(pull_request("labeled", "run e2e", changed="run e2e")))
        self.assertTrue(self.runs(pull_request("synchronize", "maintenance", "run e2e")))
        self.assertTrue(self.runs(pull_request("reopened", "run e2e")))
        groups = {self.group(self.e2e, pull_request(*event, run_id=run)) for run, event in enumerate(
            (("synchronize", "run e2e"), ("reopened", "run e2e")))}
        groups.add(self.group(self.e2e, pull_request("labeled", "run e2e", changed="run e2e")))
        self.assertEqual(groups, {"e2e-refs/pull/5/merge"})

    def test_nothing_else_on_a_pull_request_does(self):
        self.assertFalse(self.runs(pull_request("synchronize", "maintenance", "merge on pass")))
        self.assertFalse(self.runs(pull_request("labeled", "merge on pass", changed="merge on pass")))
        self.assertEqual(self.e2e["on"]["pull_request"], {"branches": ["main"], "types": ["labeled", "synchronize", "reopened"]})

    def test_another_label_neither_repeats_nor_cancels_a_run(self):
        for label in ("maintenance", "merge on pass"):
            with self.subTest(label):
                other = pull_request("labeled", "run e2e", label, changed=label)
                self.assertFalse(self.runs(other))
                self.assertEqual(self.group(self.e2e, other), "e2e-7")

    def test_a_push_without_the_label_leaves_a_run_that_has_begun(self):
        self.assertEqual(self.group(self.e2e, pull_request("synchronize", "maintenance")), "e2e-7")

    def test_main_runs_twice_a_day_and_not_after_a_merge(self):
        self.assertEqual(set(self.e2e["on"]), {"pull_request", "workflow_dispatch", "schedule"})
        schedule, weekly = self.e2e["on"]["schedule"]
        minute, hours, *days = schedule["cron"].split()
        first, second = map(int, hours.split(","))
        self.assertEqual((second - first, days), (12, ["*", "*", "*"]))
        self.assertNotEqual(int(minute), 0)
        # And once a week at full size, not at the same time.
        minute, hour, *days = weekly["cron"].split()
        self.assertNotIn(int(hour), (first, second))
        self.assertRegex(" ".join(days), r"^\* \* [0-6]$")

    def test_no_run_on_main_or_a_tag_cancels_another(self):
        for name, ref, kind in (
            ("schedule", "refs/heads/main", "branch"),
            ("workflow_dispatch", "refs/heads/main", "branch"),
            ("workflow_dispatch", "refs/tags/v1.0.0", "tag"),
        ):
            github = {"event_name": name, "ref": ref, "ref_type": kind, "sha": "abc", "run_id": 7, "event": {}}
            with self.subTest(name, ref=ref):
                self.assertTrue(self.runs(github))
                self.assertEqual(self.group(self.e2e, github), "e2e-7")

    def test_a_run_by_hand_on_a_branch_replaces_the_one_before(self):
        github = {"event_name": "workflow_dispatch", "ref": "refs/heads/x", "ref_type": "branch", "run_id": 7, "event": {}}
        self.assertTrue(self.runs(github, mode="chosen"))
        self.assertEqual(self.group(self.e2e, github), "e2e-refs/heads/x")

    def test_the_title_tells_a_run_of_chosen_tests(self):
        title = self.e2e["run-name"]
        usual, weekly = (each["cron"] for each in self.e2e["on"]["schedule"])
        for filter_, upgrade, full_size, cron, expected in (
            ("PageTest", False, False, None, "Chosen tests: PageTest"),
            ("PageTest", False, True, None, "Chosen tests: PageTest"),
            ("", True, False, None, "Chosen tests: uBlock Origin upgrade"),
            ("", False, False, None, ""),
            ("", False, True, None, release.commit_runs.FULL_SIZE_TITLE),
            (None, None, None, None, ""),
            (None, None, None, usual, ""),
            (None, None, None, weekly, release.commit_runs.FULL_SIZE_TITLE),
        ):
            with self.subTest(filter=filter_, upgrade=upgrade, full_size=full_size, cron=cron):
                def given(text):
                    text = text.replace("inputs.filter", repr(filter_)).replace("inputs.ublock_upgrade", repr(upgrade))
                    return evaluate(text.replace("inputs.full_size", repr(full_size)), {"event": {"schedule": cron}})

                self.assertEqual(given(title), expected)
                # What the run is called is what it is.
                self.assertEqual(given(self.e2e["env"]["FULL_SIZE"]), "yes" if full_size or cron == weekly else "")
        self.assertIn(f"'{release.commit_runs.CHOSEN_TITLE}{{0}}'", title)
        run = next(step for step in self.e2e["jobs"]["shard"]["steps"] if step.get("name") == "Run the tests")
        self.assertIn(" ${FULL_SIZE:+--full-size} ", run["run"])

    def test_a_scheduled_run_with_nothing_to_test_ends_with_its_plan(self):
        github = {"event_name": "schedule", "ref": "refs/heads/main", "ref_type": "branch", "run_id": 7, "event": {}}
        self.assertFalse(self.runs(github, mode="skip"))
        needs = {"plan": {"result": "success", "outputs": {"mode": "skip"}}, "shard": {"result": "skipped"}}
        self.assertFalse(evaluate(self.e2e["jobs"]["e2e"]["if"], github, needs))
        # A plan that broke is no reason to skip: the run is red.
        self.assertFalse(self.runs(github, plan="failure", mode=""))
        needs["plan"] = {"result": "failure", "outputs": {}}
        self.assertTrue(evaluate(self.e2e["jobs"]["e2e"]["if"], github, needs))

    def test_only_a_full_run_repeats_what_failed_and_has_the_time_for_it(self):
        shard = self.e2e["jobs"]["shard"]
        run = next(step for step in shard["steps"] if step.get("name") == "Run the tests")
        self.assertIn('${REPEAT_FAILED:+--repeat-failed "$REPEAT_FAILED"}', run["run"])
        for mode, repeats, minutes in (("full", "10", 90), ("chosen", "", 45), (None, "", 45)):
            needs = {"plan": {"outputs": {"mode": mode}}}
            self.assertEqual(evaluate(run["env"]["REPEAT_FAILED"], pull_request("synchronize"), needs), repeats)
            self.assertEqual(evaluate(shard["timeout-minutes"], pull_request("synchronize"), needs), minutes)

    def test_whoever_asks_gets_a_plan_and_none_goes_on_without_it(self):
        by_hand = {"event_name": "workflow_dispatch", "ref": "refs/heads/x", "sha": "abc", "run_id": 7, "event": {}}
        condition = self.e2e["jobs"]["plan"]["if"]
        self.assertTrue(evaluate(condition, by_hand))
        self.assertTrue(evaluate(condition, {**by_hand, "event_name": "schedule"}))
        self.assertTrue(evaluate(condition, pull_request("labeled", "run e2e", changed="run e2e")))
        self.assertFalse(evaluate(condition, pull_request("labeled", "run e2e", "maintenance", changed="maintenance")))
        for result in ("failure", "cancelled"):
            self.assertFalse(self.runs(by_hand, plan=result))
        self.assertFalse(self.runs(by_hand, cancelled=True))

    def test_the_plan_is_what_the_shards_run(self):
        plan, shard = self.e2e["jobs"]["plan"], self.e2e["jobs"]["shard"]
        step = next(step for step in plan["steps"] if step.get("id") == "plan")
        self.assertEqual(
            plan["outputs"],
            {
                "mode": "${{ steps.mode.outputs.mode }}",
                "shards": "${{ steps.plan.outputs.shards }}",
                "times": "${{ steps.times.outputs.times }}",
            },
        )
        # From one place, as shards with different times could both run a test, or neither.
        times = next(step for step in plan["steps"] if step.get("id") == "times")
        self.assertTrue(times["run"].endswith("scripts/e2e-main.py times"))
        self.assertFalse(any("e2e-main.py times" in step.get("run", "") for step in shard["steps"]))
        mode = next(step for step in plan["steps"] if step.get("id") == "mode")
        self.assertTrue(mode["run"].endswith("scripts/e2e-main.py plan"))
        for name in ("FILTER", "UPGRADE"):
            self.assertEqual(mode["env"][name], step["env"][name])
        self.assertIn("e2e.py plan ", step["run"])
        self.assertTrue(step["run"].endswith('>> "$GITHUB_OUTPUT"'))
        run = next(step for step in shard["steps"] if step.get("name") == "Run the tests")
        self.assertEqual(run["env"]["FETCH_E2E_TIMES"], "${{ needs.plan.outputs.times }}")
        for name in ("FILTER", "REPEAT"):
            self.assertEqual(step["env"][name], run["env"][name])
        for each in (step, run):
            self.assertIn('--repeat "$REPEAT" -- ${FILTER:+"$FILTER"}', each["run"])

    def test_the_upgrade_test_runs_only_when_asked_for_by_hand(self):
        asked = self.e2e["on"]["workflow_dispatch"]["inputs"]["ublock_upgrade"]
        self.assertEqual((asked["type"], asked["default"]), ("boolean", False))
        given = []
        for name, job in self.e2e["jobs"].items():
            for step in job["steps"]:
                if "--ublock-upgrade" in step.get("run", ""):
                    given.append(name)
                    # Empty without the input, which only a run by hand has.
                    self.assertEqual(step["env"]["UPGRADE"], "${{ inputs.ublock_upgrade && 'yes' || '' }}")
                    self.assertIn(" ${UPGRADE:+--ublock-upgrade} ", step["run"])
        self.assertEqual(given, ["plan", "shard"])

    def test_a_skipped_job_does_not_have_the_name_of_a_run(self):
        # GitHub shows the text of the expression. Should it evaluate it one day, it is no result either.
        name = self.e2e["jobs"]["e2e"]["name"]
        for plan, shard, expected in (
            ("skipped", "skipped", "not asked for"),
            ("chosen", "failure", "e2e"),
            ("failure", "skipped", "e2e"),
            # What scripts/commit-runs.py looks for, and only for a full run on main or a tag.
            ("full", "success", release.commit_runs.FULL_RUN_JOB),
            ("full", "failure", release.commit_runs.FULL_RUN_JOB),
        ):
            with self.subTest(plan=plan, shard=shard):
                outputs = {"mode": plan} if plan in ("full", "chosen") else {}
                needs = {"plan": {"result": "success" if outputs else plan, "outputs": outputs}, "shard": {"result": shard}}
                self.assertEqual(evaluate(name, pull_request("synchronize"), needs), expected)
        self.assertIn("${{", self.e2e["jobs"]["shard"]["name"])

    def test_the_result_is_that_of_all_shards(self):
        shard, result = self.e2e["jobs"]["shard"], self.e2e["jobs"]["e2e"]
        shards = "${{ fromJSON(needs.plan.outputs.shards) }}"
        self.assertEqual(shard["strategy"], {"fail-fast": False, "matrix": {"shard": shards}})
        self.assertEqual(result["needs"], ["plan", "shard"])

        def reports(plan, shard, cancelled=False):
            needs = {"plan": {"result": plan}, "shard": {"result": shard}}
            return bool(evaluate(result["if"], pull_request("synchronize"), needs, cancelled))

        # Reported whatever the plan and the shards came to, unless nobody asked for them or the run was replaced.
        for came_to in ("success", "failure", "cancelled"):
            self.assertTrue(reports("success", came_to))
        self.assertTrue(reports("failure", "skipped"))
        self.assertFalse(reports("skipped", "skipped"))
        self.assertFalse(reports("success", "cancelled", cancelled=True))
        *verdict, step = result["steps"]
        self.assertNotIn("if", step)
        self.assertTrue(all("needs.plan.outputs.mode == 'full'" in each["if"] for each in verdict))
        self.assertTrue(any("scripts/e2e-main.py verdict outcomes" in each.get("run", "") for each in verdict))
        self.assertEqual(step["env"], {"RESULT": "${{ needs.shard.result }}"})
        self.assertEqual(step["run"], 'test "$RESULT" = success')

    def test_every_shard_runs_its_own_part_and_keeps_its_own_reports(self):
        steps = self.e2e["jobs"]["shard"]["steps"]
        run = next(step for step in steps if step.get("name") == "Run the tests")
        self.assertEqual(run["env"]["SHARD"], "${{ matrix.shard }}/${{ strategy.job-total }}")
        self.assertIn('--shard "$SHARD"', run["run"])
        # What is typed into the form is a value, never part of the script nor an option.
        self.assertEqual(run["env"]["FILTER"], "${{ inputs.filter }}")
        self.assertIn(' -- ${FILTER:+"$FILTER"}', run["run"])
        self.assertNotIn("${{", run["run"])
        upload = next(step for step in steps if step.get("uses", "").startswith("actions/upload-artifact@"))
        self.assertIn("${{ matrix.shard }}", upload["with"]["name"])
        # A job whose time is up is cancelled, and then its reports are all there is to go by.
        self.assertTrue(upload["if"].startswith("${{ failure() || cancelled() || "))
        # And those of an emulator that was lost say why, though the tests then passed on another.
        self.assertIn("|| hashFiles('app/build/reports/e2e/lost-emulator.*/**') != '' ||", upload["if"])
        self.assertIn('LOST_FOLDER = "lost-emulator"\n', (WORKFLOWS.parents[1] / "scripts/e2e.py").read_text(encoding="utf-8"))

    def test_a_pull_request_from_a_fork_gets_nothing_to_misuse(self):
        self.assertNotIn("pull_request_target", self.e2e["on"])
        self.assertEqual(self.e2e["permissions"], {"contents": "read"})
        self.assertNotIn("permissions", self.e2e["jobs"]["shard"])
        for name in ("plan", "e2e"):
            self.assertEqual(self.e2e["jobs"][name]["permissions"], {"contents": "read", "actions": "read"})
        self.assertNotIn("secrets", (WORKFLOWS / "e2e.yml").read_text(encoding="utf-8"))
        checkout = next(step for _, step in steps(self.e2e) if step.get("uses", "").startswith("actions/checkout@"))
        self.assertIs(checkout["with"]["persist-credentials"], False)

    def test_the_label_leaves_ci_alone(self):
        # Without its first job, nothing in CI runs (test_ci_validation.py).
        first = self.ci["jobs"]["gate-name"]["if"]
        for action in ("labeled", "unlabeled"):
            with self.subTest(action):
                github = pull_request(action, "merge on pass", changed="run e2e")
                self.assertFalse(evaluate(first, github))
                self.assertEqual(self.group(self.ci, github), "ci-7")
        self.assertTrue(evaluate(first, pull_request("synchronize", "run e2e")))
        self.assertEqual(self.group(self.ci, pull_request("synchronize", "run e2e")), "ci-pr-5")


@unittest.skipIf(yaml is None, "PyYAML is not installed; CI runs these checks.")
class ReleaseWorkflowTest(unittest.TestCase):
    def setUp(self):
        self.release = load("release.yml")
        self.jobs = self.release["jobs"]

    def test_runs_on_release_tags_one_at_a_time(self):
        self.assertEqual(self.release["on"]["push"], {"tags": ["v*"]})
        self.assertEqual(self.release["concurrency"]["group"], "fetch-release")
        self.assertFalse(self.release["concurrency"]["cancel-in-progress"])

    def test_nothing_builds_until_releases_are_enabled(self):
        self.assertEqual(self.jobs["checks"]["if"], "needs.version.outputs.enabled == 'true'")
        self.assertEqual(self.jobs["emulator-tests"]["if"], "needs.version.outputs.enabled == 'true'")
        self.assertEqual(self.jobs["android"]["needs"], ["version", "checks", "emulator-tests"])
        self.assertEqual(self.jobs["publish"]["needs"], ["version", "android"])
        gate = next(step for _, step in steps(self.release) if step.get("id") == "gate")
        self.assertEqual(gate["env"]["ENABLED"], "${{ vars.RELEASES_ENABLED }}")
        self.assertIn('if [[ "$ENABLED" == true ]]', gate["run"])

    def test_waits_for_the_end_to_end_tests_for_as_long_as_they_may_take(self):
        job, e2e = self.jobs["emulator-tests"], load("e2e.yml")["jobs"]
        checkout, wait = job["steps"]
        self.assertEqual(checkout["with"]["fetch-depth"], 0)
        self.assertTrue(wait["run"].endswith("scripts/release.py wait-for-e2e"))
        longest = int(re.search(r"&& (\d+) \|\|", e2e["shard"]["timeout-minutes"])[1])
        longest += e2e["plan"]["timeout-minutes"] + e2e["e2e"]["timeout-minutes"]
        # And at least a quarter of an hour in the queue.
        self.assertGreaterEqual(release.E2E_TIMEOUT / 60, longest + 15)
        # Once for a run in progress, and once more for its own.
        self.assertGreater(job["timeout-minutes"], 2 * release.E2E_TIMEOUT / 60)

    def test_releases_only_commits_on_the_default_branch(self):
        names = [step.get("name") for step in self.jobs["version"]["steps"]]
        gate = self.jobs["version"]["steps"][names.index("Require a commit on the default branch")]
        self.assertIn('git merge-base --is-ancestor "$GITHUB_SHA" "origin/$DEFAULT_BRANCH"', gate["run"])
        self.assertLess(names.index("Require a commit on the default branch"), names.index("Validate Android signing secrets"))

    def test_requires_all_four_signing_secrets(self):
        validate = next(step for _, step in steps(self.release) if step.get("name") == "Validate Android signing secrets")
        names = {"ANDROID_KEYSTORE_BASE64", "ANDROID_KEYSTORE_PASSWORD", "ANDROID_KEY_ALIAS", "ANDROID_KEY_PASSWORD"}
        self.assertEqual(set(validate["env"]), names)
        for name in names:
            self.assertIn(name, validate["run"])

    def test_only_the_android_job_sees_the_key_and_removes_it(self):
        for job_name, step in steps(self.release):
            if "secrets." in str(step.get("env", {})):
                self.assertIn(job_name, ("version", "android"))
        last = self.jobs["android"]["steps"][-1]
        self.assertEqual(last["if"], "always()")
        self.assertIn('rm -f "$RUNNER_TEMP/fetch-release.keystore"', last["run"])

    def test_permissions_are_least_privilege(self):
        self.assertNotIn("permissions", self.jobs["version"])
        self.assertEqual(self.jobs["checks"]["permissions"], {"contents": "read", "actions": "write"})
        self.assertEqual(self.jobs["emulator-tests"]["permissions"], {"contents": "read", "actions": "write"})
        self.assertNotIn("permissions", self.jobs["android"])
        self.assertEqual(self.jobs["publish"]["permissions"], {"contents": "write"})

    def test_job_outputs_never_carry_the_app_name(self):
        # A secret such as the key alias would make GitHub drop an output containing it.
        for job in self.jobs.values():
            for value in job.get("outputs", {}).values():
                self.assertNotIn("fetch", value.lower())

    def test_builds_without_caches_and_packages_through_the_helper(self):
        build = next(step for _, step in steps(self.release) if step.get("name") == "Build signed APKs")
        self.assertIn("--no-configuration-cache", build["run"])
        self.assertIn("--no-build-cache", build["run"])
        self.assertIn('./scripts/dev.sh build "$CHANNEL" release', build["run"])
        package = next(step for _, step in steps(self.release) if step.get("name") == "Verify, name and checksum APKs")
        self.assertIn("scripts/release.py package", package["run"])

    def test_packages_with_the_installed_build_tools(self):
        android = self.jobs["android"]
        installed = [package for package in sdk_packages(self.release)["android"] if package.startswith("build-tools;")]
        self.assertEqual(len(installed), 1)
        package = next(step for step in android["steps"] if step.get("name") == "Verify, name and checksum APKs")
        path = re.search(r'--build-tools "([^"]+)"', package["run"])[1]
        self.assertEqual(expand(path, android["env"]), "$ANDROID_HOME/" + installed[0].replace(";", "/"))

    def test_publishes_only_while_the_tag_names_the_built_commit(self):
        publish = [step for step in self.jobs["publish"]["steps"] if "run" in step]
        names = [step.get("name") for step in publish]
        require = names.index("Require the tag at the built commit")
        self.assertLess(require, names.index("Create or resume draft release"))
        self.assertIn("release.py require-tag", publish[names.index("Publish completed release")]["run"])
        self.assertIn('--title "Fetch $VERSION"', publish[names.index("Create or resume draft release")]["run"])

    def test_helper_commands_exist(self):
        commands = {"tag", "changelog", "metadata", "promotion", "wait-for-ci", "wait-for-e2e", "require-tag", "package", "keytool-sha256"}
        for name in ("release.yml", "tag-release.yml"):
            for match in re.findall(r"scripts/release\.py\"? ([a-z0-9-]+)", (WORKFLOWS / name).read_text()):
                self.assertIn(match, commands)


@unittest.skipIf(yaml is None, "PyYAML is not installed; CI runs these checks.")
class TaggingWorkflowsTest(unittest.TestCase):
    def test_tagging_shares_one_queue_and_requires_the_switch(self):
        for name in ("tag-release.yml", "promote-release.yml"):
            workflow = load(name)
            with self.subTest(workflow=name):
                self.assertEqual(workflow["concurrency"]["group"], "fetch-tag-release")
                first = next(iter(workflow["jobs"].values()))["steps"][0]
                self.assertEqual(first["name"], "Require releases to be enabled")
                self.assertEqual(first["env"]["ENABLED"], "${{ vars.RELEASES_ENABLED }}")
                self.assertIn('[[ "$ENABLED" != true ]]', first["run"])

    def test_tag_release_runs_the_default_branch_helper_without_write_access(self):
        workflow = load("tag-release.yml")
        prepare = workflow["jobs"]["prepare"]
        self.assertNotIn("permissions", prepare)
        checkout = next(step for step in prepare["steps"] if step.get("name") == "Checkout trusted release helper")
        self.assertEqual(checkout["with"]["ref"], "${{ steps.trusted.outputs.sha }}")
        self.assertEqual(workflow["jobs"]["tag"]["permissions"], {"contents": "write", "actions": "write"})
        self.assertNotIn("actions/checkout", str(workflow["jobs"]["tag"]))

    def test_tag_release_runs_only_on_the_default_branch(self):
        steps_ = load("tag-release.yml")["jobs"]["prepare"]["steps"]
        gate = next(step for step in steps_ if step.get("name") == "Require the default branch")
        self.assertEqual(gate["env"]["REF"], "${{ github.ref }}")
        self.assertIn('[[ "$REF" != "refs/heads/$DEFAULT_BRANCH" ]]', gate["run"])

    def test_promotion_requires_a_default_branch_commit_before_tagging(self):
        text = (WORKFLOWS / "promote-release.yml").read_text()
        self.assertLess(text.index("compareCommitsWithBasehead"), text.index("git.createTag"))
        self.assertIn("basehead: `${branch}...${target.sha}`", text)

    def test_tags_follow_the_release_tag_grammar(self):
        for name in ("tag-release.yml", "promote-release.yml"):
            text = (WORKFLOWS / name).read_text()
            self.assertIn(r"/^v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)", text)
            self.assertIn("message: `Fetch ${tag.slice(1)}`", text)
            self.assertIn("workflow_id: 'release.yml'", text)


@unittest.skipIf(yaml is None, "PyYAML is not installed; CI runs these checks.")
class GeckoViewBumpWorkflowTest(unittest.TestCase):
    def setUp(self):
        self.workflow = load("geckoview-bump.yml")
        self.jobs = self.workflow["jobs"]

    def test_runs_weekly_and_on_request(self):
        self.assertEqual(len(self.workflow["on"]["schedule"]), 1)
        self.assertRegex(self.workflow["on"]["schedule"][0]["cron"], r"^\d+ \d+ \* \* [0-6]$")
        self.assertIn("workflow_dispatch", self.workflow["on"])

    def test_only_the_pr_job_can_write_and_it_runs_no_repository_code(self):
        self.assertEqual(self.jobs["plan"]["permissions"], {"contents": "read", "pull-requests": "read"})
        self.assertNotIn("permissions", self.jobs["check"])
        self.assertEqual(self.jobs["pr"]["permissions"], {"contents": "write", "pull-requests": "write"})
        for step in self.jobs["pr"]["steps"]:
            for line in step.get("run", "").splitlines():
                with self.subTest(line=line):
                    self.assertNotRegex(line, r"^\s*(\S*python3?\b|\S*scripts/|\S*gradlew\b|bash\s)")

    def test_tests_the_bump_with_the_full_check(self):
        runs = [step.get("run", "") for step in self.jobs["check"]["steps"]]
        self.assertIn("./scripts/dev.sh check --console=plain", runs)
        self.assertTrue(any("geckoview-bump.py" in run and "--set" in run for run in runs))

    def test_never_overwrites_the_branch_or_reopens_a_declined_version(self):
        steps_ = {step.get("id") or step.get("name"): step for step in self.jobs["pr"]["steps"]}
        self.assertIn("--force-with-lease", steps_["Push the branch"]["run"])
        self.assertNotRegex(steps_["Push the branch"]["run"], r"--force(?!-with-lease)")
        plan = {step.get("id"): step for step in self.jobs["plan"]["steps"]}
        self.assertIn("-f state=closed", plan["declined"]["run"])
        for job in ("check", "pr"):
            self.assertIn("needs.plan.outputs.declined == 'false'", self.jobs[job]["if"])
        # Anyone can open a PR from a fork's branch of the same name; gh pr list would match it.
        for _, step in steps(self.workflow):
            run = step.get("run", "")
            self.assertNotIn("gh pr list", run)
            self.assertEqual(run.count("/pulls\""), run.count('-f head="$GITHUB_REPOSITORY_OWNER:$BRANCH"'))
        self.assertIn("authors=$(git log --format='%ae%n%ce'", steps_["commit"]["run"])
        self.assertNotRegex(self.jobs["pr"]["steps"][-1]["run"], r"--base main\b")

    def test_opens_the_conventional_maintenance_pr(self):
        text = (WORKFLOWS / "geckoview-bump.yml").read_text()
        self.assertIn('title="chore(engine): bump GeckoView to $VERSION"', text)
        self.assertIn("--label maintenance", text)
        self.assertIn('git commit --quiet -am "chore(engine): bump GeckoView to $VERSION"', text)


@unittest.skipIf(yaml is None, "PyYAML is not installed; CI runs these checks.")
class DarkReaderBumpWorkflowTest(unittest.TestCase):
    def setUp(self):
        self.workflow = load("darkreader-bump.yml")
        self.jobs = self.workflow["jobs"]

    def test_runs_weekly_and_on_request(self):
        self.assertEqual(len(self.workflow["on"]["schedule"]), 1)
        self.assertRegex(self.workflow["on"]["schedule"][0]["cron"], r"^\d+ \d+ \* \* [0-6]$")
        self.assertIn("workflow_dispatch", self.workflow["on"])

    def test_shares_nothing_with_the_geckoview_bump(self):
        other = load("geckoview-bump.yml")
        self.assertNotEqual(self.workflow["concurrency"]["group"], other["concurrency"]["group"])
        self.assertNotEqual(self.workflow["env"]["BRANCH"], other["env"]["BRANCH"])
        self.assertNotEqual(self.workflow["on"]["schedule"], other["on"]["schedule"])

    def test_uses_the_action_versions_the_other_workflows_pin(self):
        def pins(workflow):
            return {step["uses"] for _, step in steps(workflow) if "uses" in step}

        self.assertLessEqual(pins(self.workflow), pins(load("geckoview-bump.yml")))

    def test_only_the_pr_job_can_write_and_it_runs_no_repository_code(self):
        self.assertEqual(self.jobs["plan"]["permissions"], {"contents": "read", "pull-requests": "read"})
        self.assertNotIn("permissions", self.jobs["check"])
        self.assertEqual(self.jobs["pr"]["permissions"], {"contents": "write", "pull-requests": "write"})
        for step in self.jobs["pr"]["steps"]:
            for line in step.get("run", "").splitlines():
                with self.subTest(line=line):
                    self.assertNotRegex(line, r"^\s*(\S*python3?\b|\S*scripts/\S+\.(sh|py)\s|\S*gradlew\b|bash\s|node\s)")

    def test_downloads_once_and_tests_the_patch_that_is_committed(self):
        for job in ("check", "pr"):
            self.assertNotIn("darkreader-bump.py", str([step.get("run") for step in self.jobs[job]["steps"]]))
            names = [step["with"]["name"] for step in self.jobs[job]["steps"] if "download-artifact" in step.get("uses", "")]
            self.assertEqual(names, ["darkreader-bump"])
        runs = [step.get("run", "") for step in self.jobs["check"]["steps"]]
        self.assertLess(
            runs.index('git apply "$RUNNER_TEMP/bump/bump.patch"'), runs.index("./scripts/dev.sh check --console=plain")
        )

    def test_never_overwrites_the_branch_or_reopens_declined_versions(self):
        steps_ = {step.get("id") or step.get("name"): step for step in self.jobs["pr"]["steps"]}
        self.assertIn("--force-with-lease", steps_["Push the branch"]["run"])
        self.assertNotRegex(steps_["Push the branch"]["run"], r"--force(?!-with-lease)")
        plan = {step.get("id"): step for step in self.jobs["plan"]["steps"]}
        self.assertIn("-f state=closed", plan["declined"]["run"])
        for job in ("check", "pr"):
            self.assertIn("needs.plan.outputs.declined == 'false'", self.jobs[job]["if"])
        # Anyone can open a PR from a fork's branch of the same name; gh pr list would match it.
        for _, step in steps(self.workflow):
            run = step.get("run", "")
            self.assertNotIn("gh pr list", run)
            self.assertEqual(run.count("/pulls\""), run.count('-f head="$GITHUB_REPOSITORY_OWNER:$BRANCH"'))
        self.assertNotRegex(self.jobs["pr"]["steps"][-1]["run"], r"--base main\b")

    def test_opens_a_maintenance_pr_without_issue_keys(self):
        run = self.jobs["pr"]["steps"][-1]["run"]
        self.assertIn('--title "$TITLE"', run)
        self.assertIn("--label maintenance", run)
        self.assertNotRegex((WORKFLOWS / "darkreader-bump.yml").read_text(), r"\bFET-\d")


@unittest.skipIf(yaml is None, "PyYAML is not installed; CI runs these checks.")
class UBlockBumpWorkflowTest(unittest.TestCase):
    def setUp(self):
        self.workflow = load("ublock-bump.yml")
        self.jobs = self.workflow["jobs"]

    def test_runs_weekly_and_on_request(self):
        self.assertEqual(len(self.workflow["on"]["schedule"]), 1)
        self.assertRegex(self.workflow["on"]["schedule"][0]["cron"], r"^\d+ \d+ \* \* [0-6]$")
        self.assertIn("workflow_dispatch", self.workflow["on"])

    def test_shares_nothing_with_the_other_bumps(self):
        for name in ("geckoview-bump.yml", "darkreader-bump.yml"):
            other = load(name)
            self.assertNotEqual(self.workflow["concurrency"]["group"], other["concurrency"]["group"])
            self.assertNotEqual(self.workflow["env"]["BRANCH"], other["env"]["BRANCH"])
            self.assertNotEqual(self.workflow["on"]["schedule"], other["on"]["schedule"])

    def test_uses_the_action_versions_the_other_workflows_pin(self):
        def pins(workflow):
            return {step["uses"] for _, step in steps(workflow) if "uses" in step}

        self.assertLessEqual(pins(self.workflow), pins(load("geckoview-bump.yml")))

    def test_only_the_pr_job_can_write_and_it_runs_no_repository_code(self):
        self.assertEqual(self.jobs["plan"]["permissions"], {"contents": "read", "pull-requests": "read"})
        self.assertNotIn("permissions", self.jobs["check"])
        self.assertEqual(self.jobs["pr"]["permissions"], {"contents": "write", "pull-requests": "write"})
        for step in self.jobs["pr"]["steps"]:
            for line in step.get("run", "").splitlines():
                with self.subTest(line=line):
                    self.assertNotRegex(line, r"^\s*(\S*python3?\b|\S*scripts/\S+\.(sh|py)\s|\S*gradlew\b|bash\s|node\s)")

    def test_asks_amo_once_and_tests_the_patch_that_is_committed(self):
        for job in ("check", "pr"):
            self.assertNotIn("ublock-bump.py", str([step.get("run") for step in self.jobs[job]["steps"]]))
            names = [step["with"]["name"] for step in self.jobs[job]["steps"] if "download-artifact" in step.get("uses", "")]
            self.assertEqual(names, ["ublock-bump"])
        runs = [step.get("run", "") for step in self.jobs["check"]["steps"]]
        self.assertLess(
            runs.index('git apply "$RUNNER_TEMP/bump/bump.patch"'), runs.index("./scripts/dev.sh check --console=plain")
        )

    def test_hands_over_the_patch_and_the_body_alone(self):
        # The add-on is GPL-3.0: an artifact with it would have Fetch distribute it (ADR 0004).
        plan = {step.get("id") or step.get("name"): step for step in self.jobs["plan"]["steps"]}
        self.assertEqual(plan["plan"]["run"].count("$RUNNER_TEMP/bump/"), 2)
        self.assertNotIn("env", plan["plan"])
        self.assertNotIn(".xpi", str(self.jobs["plan"]))

    def test_never_overwrites_the_branch_or_reopens_a_declined_version(self):
        steps_ = {step.get("id") or step.get("name"): step for step in self.jobs["pr"]["steps"]}
        self.assertIn("--force-with-lease", steps_["Push the branch"]["run"])
        self.assertNotRegex(steps_["Push the branch"]["run"], r"--force(?!-with-lease)")
        plan = {step.get("id"): step for step in self.jobs["plan"]["steps"]}
        self.assertIn("-f state=closed", plan["declined"]["run"])
        for job in ("check", "pr"):
            self.assertIn("needs.plan.outputs.declined == 'false'", self.jobs[job]["if"])
        # Anyone can open a PR from a fork's branch of the same name; gh pr list would match it.
        for _, step in steps(self.workflow):
            run = step.get("run", "")
            self.assertNotIn("gh pr list", run)
            self.assertEqual(run.count("/pulls\""), run.count('-f head="$GITHUB_REPOSITORY_OWNER:$BRANCH"'))
        self.assertNotRegex(self.jobs["pr"]["steps"][-1]["run"], r"--base main\b")

    def test_opens_a_maintenance_pr_without_issue_keys(self):
        run = self.jobs["pr"]["steps"][-1]["run"]
        self.assertIn('--title "$TITLE"', run)
        self.assertIn("--label maintenance", run)
        self.assertNotRegex((WORKFLOWS / "ublock-bump.yml").read_text(), r"\bFET-\d")


class ReleaseDownloadsTest(unittest.TestCase):
    """What a release build downloads is in the cache that CI writes, and a refusal is waited out."""

    TASK = "downloadPublishedDependencies"

    def test_check_downloads_what_only_a_release_needs(self):
        script = (ROOT / "scripts" / "dev.sh").read_text(encoding="utf-8").replace("\\\n", " ")
        check = next(line for line in script.splitlines() if line.split()[:2] == ["gradle", "spotlessCheck"] and "assembleDevDebug" in line)
        self.assertIn(self.TASK, check.split())
        self.assertIn(f'tasks.register("{self.TASK}")', (ROOT / "app" / "build.gradle.kts").read_text(encoding="utf-8"))

    def test_the_task_does_not_turn_check_into_a_release_build(self):
        # app/build.gradle.kts splits and signs when a requested task's name contains "release".
        self.assertNotIn("release", self.TASK.lower())

    @unittest.skipIf(yaml is None, "PyYAML is not installed; CI runs these checks.")
    def test_ci_writes_the_cache_that_a_release_only_reads(self):
        def cache_options(workflow, job):
            found = [step for step in load(workflow)["jobs"][job]["steps"] if "gradle/actions/setup-gradle@" in step.get("uses", "")]
            self.assertEqual(len(found), 1)
            return found[0].get("with", {})

        self.assertEqual(cache_options("ci.yml", "check"), {})
        self.assertEqual(cache_options("release.yml", "android"), {"cache-read-only": True})

    def test_gradle_waits_out_a_refused_download(self):
        lines = (ROOT / "gradle.properties").read_text(encoding="utf-8").splitlines()
        properties = dict(line.split("=", 1) for line in lines if "=" in line and not line.startswith("#"))
        prefix = "systemProp.org.gradle.internal.repository."
        tries, backoff = int(properties[prefix + "max.tentatives"]), int(properties[prefix + "initial.backoff"])
        # The wait doubles after each failed try but the last.
        seconds = backoff * (2 ** (tries - 1) - 1) / 1000
        self.assertGreaterEqual(seconds, 60)
        self.assertLessEqual(seconds, 300)


class ReleaseDocsTest(unittest.TestCase):
    def test_docs_describe_the_asset_contract(self):
        docs = (ROOT / "docs" / "releases.md").read_text(encoding="utf-8")
        for text in (
            release.apk_asset_name("<version>", "arm64-v8a"),
            release.apk_asset_name("<version>", "universal"),
            release.MANIFEST_NAME,
            "ANDROID_KEYSTORE_BASE64",
            "RELEASES_ENABLED",
            "1,200,000,000",
        ):
            with self.subTest(text=text):
                self.assertIn(text, docs)


if __name__ == "__main__":
    unittest.main()
