# Pull requests and CI

How a change gets from a branch into `main`. [The agent guide](../AGENTS.md) has the short version, and what the owner's words
mean.

## Checks

Fetch's [CI workflow](../.github/workflows/ci.yml) runs `./scripts/dev.sh check` on every push to a pull request and to `main`, unless it
[has passed on the same files](#the-same-content-is-checked-once): brand
validation, launcher icon drift, shellcheck, ktlint (Spotless), Android lint, every module's unit
tests and `assembleDevDebug`. It also compiles the end-to-end tests, and downloads what only release builds need, so that `main`'s CI
caches it for them. The scripts' tests, which `check` includes on your own machine, have [a job of their own](#the-scripts-tests).

Its gate job ([`scripts/ci-validation.sh`](../scripts/ci-validation.sh)) reports the result under one of two names:

| Check | When | What it means |
| --- | --- | --- |
| `checks before approval` | The PR has no `merge on pass` | The result of `check` and `script-tests`. Red means that something failed |
| `validation` | `merge on pass` is on, and on `main` | Merging needs it. It passes when both did and the approval still holds for the tested commit |

Removing `merge on pass` fails `validation` until the next push or approval. A documentation-only change runs the same checks
and needs the same approval.

`main` has a **PR Checks** ruleset without any bypass: changes reach it only through a pull request, squash is the only merge
method, `validation` is required, and `main` can be neither force-pushed nor deleted. No approving review is required, and a branch need not be up
to date. Auto-merge is off, so whoever finishes the PR merges it.

### The app's unit tests

On GitHub they run in two processes at once, as set in `app/build.gradle.kts`. Everywhere else it is one, because `scripts/build-memory.py` sets
memory aside for one. So tests must not share files, ports or anything else outside their process, nor depend on how fast the machine is.

In a trial in December 2026 (75 runs, FET-210), two made `check` about 1.3 minutes (14%) faster on the same type of processor, and three no faster than two.

### The scripts' tests

The job `script-tests` runs `scripts/tests` beside `check`. [`scripts/script-tests.py`](../scripts/script-tests.py) has two groups:

- **The quick ones always run.** They read much of the repository, such as the workflows, `AGENTS.md`, `docs/rules`, the built-in extensions and the end-to-end
  tests' sources, and take seconds.
- **The slow ones** (`SLOW`: the five files that try out `dev.sh`) read only a few scripts. A pull request that changes nothing but files in the list `UNREAD` leaves
  them out, if `main`'s CI has passed on the commit it is merged with. Everywhere else they run, also for a path that nobody has listed and without an answer from GitHub.

How the rest is kept safe:

- **A wrong entry in the list is loud:** before the slow tests run, the job makes every file in it unreadable, so a test that opens one fails. Only a script
  that carries on without a file it cannot read would hide that.
- **The job itself is never skipped** for this, as a skipped one does not count as passed.
- **To have them run anyway,** run the whole run again, or `./scripts/dev.sh script-tests slow` on your machine.

### The same content is checked once

If `check` and `script-tests` have already passed on exactly the files a run is about to test, they are skipped, and the gate reports what the earlier run
found. The gate's log and summary link that run. [`scripts/ci-reuse.py`](../scripts/ci-reuse.py) decides it, in the job `gate-name`, and only for two runs:

| Run | Both are skipped if | It runs all the same if |
| --- | --- | --- |
| A pull request's, above all when `merge on pass` is added | both passed in the pull request's newest run, on the same merge with `main` | `main` has moved since |
| `main`'s, after a merge | both passed in the pull request's newest run, on the files `main` now has, as the branch's own or as its merge with `main` | the last Gradle cache that a passing run wrote is over 12 hours old, or a build file (`gradle/`, `*.gradle.kts`) has changed since |

- **The approval is still checked each time.** An earlier pass stands in for these two jobs, never for `merge on pass`.
- **Whatever is unclear runs everything:** a failed, cancelled or unfinished newest run, a run that was run again, a fork, no answer from
  GitHub, or a change to the files that decide this (`DECIDING` in the script). If a name in the workflow no longer fits, the run also has a warning.
- **No change decides about itself:** CI runs the script as `main` had it before the change, and goes only by what GitHub recorded about
  the earlier run, never by an output or artifact of it.
- **To have it all tested anyway,** run the whole run again (`gh run rerun <run>`), or start CI by hand (`gh workflow run ci.yml --ref main`).
- **To turn it off,** delete the step `earlier` from `ci.yml`, and `test_a_change_does_not_decide_whether_it_is_tested`, which expects it. The rest then does nothing.

So let both finish before you add `merge on pass`, where there is a choice: the label cancels a run that has not ended and starts it from the beginning.

**The Gradle cache.** Only runs on `main` write it, and now most of them build nothing. An older cache makes pull requests build again
what others have changed since. Renewing it more often would cost more than that. By a simulation on the runs of 22 to 26 December 2026,
a limit of 3 hours in place of 12 takes 13 more minutes a day on `main` and saves pull requests 4. To see that builds still find it:

```bash
gh cache list --ref refs/heads/main --key gradle-home --limit 3      # when main last wrote it: at most 12 hours before the last merge
gh run view <run> --log | grep -aE 'actionable tasks|restore-key'    # what a pull request's check took from it
```

In December 2026, `check` took 135 to 149 of its 320 tasks from the cache for a change to the app and 167 for one to docs or scripts, and
a median of 7 and of 2 minutes. If the docs and scripts ones often take 7 as well, lower `OLDEST_CACHE` in `scripts/ci-reuse.py`.

## Labels

Add a small set of existing descriptive labels while opening the draft. Do not create labels.

| Label | Use for |
| --- | --- |
| `enhancement` | New features or improvements |
| `bug` | Fixing defects |
| `documentation` | Documentation changes |
| `accessibility` | Accessibility improvements or fixes |
| `maintenance` | CI, build tooling, dependencies, refactoring, test infrastructure |

Label edits neither restart CI nor authorize merging. Only three labels start anything:

| Label | What it does | Who adds it |
| --- | --- | --- |
| `run e2e` | Runs the full end-to-end set on GitHub. Tests only; it never permits merging | Agents may, without merge approval |
| `merge on pass` | Records the owner's approval of functionality and design, and authorizes merging once `validation` passes | Only after that approval |
| `ai review` | Requests a repo-level AI review ([AI code review](ai-reviews.md)) | Only when the owner asks |

## The pull request

- New features and code fixes use a draft PR targeting `main` unless the user explicitly requests a different workflow. Read-only questions need none.
- Work in the assigned checkout; if it is on `main`, create a feature branch there. Rename a worktree placeholder branch
  (`t3/<id>`) to `<type>/<short-description>`, with the Conventional Commit type as prefix, before opening the PR, so that CI runs once
  against the final name.
- Commit and push reviewable changes, open the draft and include its link in progress updates. Reuse an existing PR for the
  branch rather than creating a duplicate. Assign it to its creator (`gh pr create --assignee @me`).
- The title is a Conventional Commit with the issue key as a suffix: `feat(bar): floating pill states (FET-12)`.

Write the body in [the template](../.github/pull_request_template.md)'s sections, for a reviewer who has not seen the conversation, also when creating
the PR through a CLI or API. Remove the template's comments and omit empty review notes.

- **Change** leads with what the change enables.
- **Try it** has at most five things to check, where to find each, and what the owner has to decide. With nothing to see, it
  says "Nothing to see; approve on the checks."
- **Validation** has what you actually ran and its results.
- **Review notes** has material risks.

## From draft to merge

1. **Iterate on the draft** without `merge on pass`. Run the unit tests for what changed, and
   [targeted end-to-end tests](rules/e2e.md) where the change calls for them.
2. **Ask for the full end-to-end set** only when targeted tests cannot give enough coverage (a GeckoView bump, or changes to the
   engine adapter, page surfaces or the test infrastructure that reach every page), or when the user asks for it:

   ```bash
   gh pr edit <number> --add-label 'run e2e'
   gh pr edit <number> --remove-label 'run e2e'
   ```

   It runs at once and on every later push while the label stays. When it has finished, inspect the results and remove the
   label, unless upcoming commits need another full run. It is not required for merging, `merge on pass` does not start it, and the
   PR stays a draft until it is approved.
3. **Once functionality and design are approved**, mark the PR ready, add the label and watch CI:

   ```bash
   gh pr ready <number>
   gh pr edit <number> --add-label 'merge on pass'
   ```

   Fix failures with the label left in place. If a fix changes the approved functionality or design, return the PR to draft,
   remove the label and obtain renewed approval.
4. **When `validation` passes**, look at what reached `main` since the branch last included it, then merge:

   ```bash
   git fetch origin main
   git diff --stat HEAD...origin/main
   gh pr merge <number> --squash --subject "<PR title with its key>"
   ```

   If none of it touches your files or behavior, merge as it is. Otherwise merge `main` into the branch and push straight
   away, without running tests here first: GitHub runs them.

   - `check` starts there by itself, and `validation` must pass on the new commit before you merge.
   - Where [the agent guide](../AGENTS.md#commands) asks for targeted end-to-end tests, start those of what both sides changed
     [on GitHub](#end-to-end-tests-on-github) after the push. They must pass too, and `validation` does not include them.
   - The exception: if resolving a conflict meant writing new code, run the tests for that code here before you push.
5. **Verify that the PR is merged**, fast-forward the primary checkout's `main` and remove the worktree
   (`./scripts/worktree.sh self-remove -y`). Opening a PR alone does not complete the task.

Do not watch `main`'s CI afterwards, and do not fix a failure that comes from `main` inside an unrelated PR; report it instead.

## End-to-end tests on GitHub

[`e2e.yml`](../.github/workflows/e2e.yml) runs them on a KVM emulator: on `main` twice a day and before a release ([below](#the-full-run-on-main)), on pull
requests with the `run e2e` label, and by hand for any branch. It is not a required check.

Targeted runs go here too, once the branch is pushed; the local emulator is for writing or debugging a test, and for recordings the
owner asks for:

```bash
gh workflow run e2e.yml --ref <branch> -f filter=LinkPreviewTest,SignInWindowTest
```

`filter` takes one or more names separated by commas and runs each test whose `Class#name` contains any of them; a name that matches
no test fails the run. `-f repeat=<n>` runs them n times. Name everything in one run, as a second one on the same branch cancels the first.

Four runners share the full set, each with its own emulator (`e2e.py`'s `--shard`), and the job `e2e` has their one result. A failed shard can be rerun alone.
Every run begins with the job `plan`, which decides how many runners share it, four at most:

- **Targeted, without repeats:** one for every 12 tests or part of that, so one for most classes.
- **With `repeat` above 1:** only as many as keep each from having more to run than in the full set, repeats included, so one for up
  to a quarter of the full set's number. Repeats are less urgent, and all of the owner's repositories share GitHub's runners.

**The runners share the tests by time,** so that they end together. `plan` reads how long each test took in the last full run on `main`, from its
`e2e-verdict`, and gives every runner the same times. Nobody has to look after them: each full run leaves new ones. What a failed run lacks comes from
those before it, and a test without a time counts as an average one. Times decide only which runner has a test: each still runs exactly once, also with times that are old, missing or wrong.

Each runner installs the emulator while it builds the app.

All of them are offline. The test of uBlock Origin's upgrade is not, and runs only by itself, with `-f ublock_upgrade=true`
([rules/e2e.md](rules/e2e.md#ublock-origins-upgrade)).

### The full run on `main`

It is the only run that is sure to test everything, as no pull request needs one. So nobody may pass over a red one.

- **When:** 09:17 and 21:17 UTC, on the newest commit. GitHub may start it later. A run takes about 15 minutes, up to 35 at full size, and longer if it has to repeat something.
  Runs on `main` and on release tags never cancel each other.
- **Skipped** only if the last full run that ended passed, and since then only files changed that neither the app nor these tests
  use. [`scripts/commit-runs.py`](../scripts/commit-runs.py) lists those (`OUTSIDE_THE_APP`). A file that nobody has listed, a run that was cancelled or red, or no
  answer from GitHub means that it runs.
- **Repeats:** each shard runs every test that failed 10 more times by itself, on a new emulator.
- **By hand**, for instance after a fix: `gh workflow run e2e.yml --ref main`. Without a `filter`, it counts as a full run.
- **At full size** once a week, Mondays at 03:17 UTC, and with `-f full_size=true`. All others have a display of half the size and a compiled Fetch
  ([rules/e2e.md](rules/e2e.md)), which halves their time. Each kind can find what the other does not, so they are kept apart: whether a run is needed, and what makes up
  for a failure, goes by runs of the same kind alone. So a later pass at half size does not hide a failure at full size.

This prints the last result, and `--json` prints it for a script:

```bash
python3 scripts/e2e-main.py latest
```

The same text is in the run's summary, and the same JSON in its artifact `e2e-verdict`, for 90 days.

| `result` | Run | What it means | What to do |
| --- | --- | --- | --- |
| `passed` | Green | Every test passed | Nothing |
| `flake` | Green, with a warning | A test failed, then passed all 10 repeats | Report the flaky test |
| `failed` | Red | A test failed again. Its error and the merges since the last run that passed are listed | File a task and fix it, starting from those merges |
| `unclear` | Red | The run broke off, or part of it is missing | Read why. If it lists no test, `gh run rerun <run> --failed`; a test that it lists counts as `failed` |

**Emulators that were lost** are in `lostEmulators`, whatever the result, each with its shard, during or before which test, and why (`when`, `cause`). Android restarted by itself, and
the tests went on with a new emulator ([rules/e2e.md](rules/e2e.md)). The headline has their number, and the run a warning. Report each with its `cause`: a test that is
named more than once over several runs is no accident. Four in one shard end it, or two that froze, and the result is `unclear`.

**The weekly run's result** is in the same place: `latest` prints it below the other, and its JSON has it in `fullSize`, with a `verdict`, `isOverdue` (after a week) and the rest of its own.
`stopsReleases` names a failure of either. If the same app had passed at half size, the verdict says so (`passedAtOtherSize`). Begin with the pixels then, or with what a slow phone does.
Look into it with `-f full_size=true -f filter=<Test>`. After the fix is merged, `gh workflow run e2e.yml --ref main -f full_size=true` settles it. The next weekly run would too.

Never rerun a `failed` run to turn it green: that hides what it found. A rerun lifts nothing until it has passed. `isOverdue` in the JSON means that no scheduled run has begun for 15 hours.
**While the last full run is red, nothing can be released** ([releases.md](releases.md#the-end-to-end-tests-before-a-release)).

## Other workflows

Releases are in [releases.md](releases.md). The weekly GeckoView, Dark Reader and uBlock Origin bumps, and the rules for changing any workflow, are in
[rules/ci-releases.md](rules/ci-releases.md).
