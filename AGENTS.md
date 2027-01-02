# Fetch — agent guide

Fetch is a standalone, open-source native Android browser for phones, foldables and
tablets: Kotlin, Jetpack Compose and raw GeckoView. It shares a design language with
[Catch](https://github.com/iiloni/catch), [Throw](https://github.com/iiloni/throw) and
[Bounce](https://github.com/iiloni/bounce), but no code, accounts or data.

Read `docs/spec.md` before building a feature: it says what v1 is and what is out of scope.
Read `docs/decisions/` before changing architecture. If a decision or the spec no longer
holds, update it in the same change rather than working around it.

**If you orchestrate this project** instead of working on one task: at the start and after every
compaction, when the conversation begins with a summary, read `PLAYBOOK.md`, `throw-mcp.md` and your
project's file in the `orchestrator` repository beside this checkout before you do anything else.

## Layout

| Path | What lives there |
| --- | --- |
| `app` | The application module: `org.iloni.fetch`, a flavor per channel, `src/<channel>/res` for each channel's default launcher entry, `src/androidTest` for the end-to-end tests. |
| `core/design` | Tokens, theme, type, shapes, motion, haptics, Haze glass. No engine or data dependencies. |
| `core/engine` | The engine adapter. The only module that may depend on GeckoView. |
| `core/data` | Room and DataStore behind repository interfaces, with the exported Room schemas in `schemas`. |
| `branding` | The brand source package. Never edited by hand. |
| `scripts` | `dev.sh` (every build command), `worktree.sh`, `e2e.py`, `e2e-main.py` and `commit-runs.py` (the full runs on `main`), `build-memory.py`, `memory-limit.py`, the icon generator, the CI gate, release and bump helpers, and their tests (`scripts/tests`). |
| `docs` | `spec.md` (the product), `decisions/` (ADRs, and the log of the overnight reviews), `code/` (where each feature's code is), `releases.md`, `bookmark-files.md` and user setup notes. |
| `THIRD_PARTY_LICENSES` | Licenses of bundled third-party assets (the OFL fonts, Dark Reader). |

## Rules for one area

**Before you change anything under a path below, read its rules file in `docs/rules/`**, whichever
agent you are. A path can have several. The maps in `docs/code/` say where a feature's code is.

| Area | Paths | Rules in `docs/rules/` | Maps in `docs/code/` |
| --- | --- | --- | --- |
| The app, its screens and their tests | `app/src/main`, `app/src/test` | `app.md` | `app.md`, `pages.md`, `bar.md`, `tabs.md`, `split-view.md`, `floating-tabs.md`, `links.md`, `library.md`, `downloads.md`, `sites.md`, `translate.md`, `ai.md`, `settings.md`, `updates.md` |
| Engine adapter, built-in extensions, saving responses | `core/engine`; `downloads` in the app's sources | `engine.md` | `engine.md`, `devconsole.md`, `downloads.md` |
| Colors, type, glass, motion, haptics | `core/design` | `design.md` | `design.md` |
| Room, DataStore, repositories, bookmark files | `core/data` | `data.md` | `data.md` |
| End-to-end tests | `app/src/androidTest`, `scripts/e2e.py`, `scripts/e2e-main.py`, `e2e.yml` | `e2e.md` | |
| Gradle, dependency versions, packaging, signing | any `*.gradle.kts`, `gradle`, `gradle.properties`, the ProGuard rules | `builds.md` | |
| CI, scripts, releases, the self-updater | `.github/workflows`, `scripts`, `docs/releases.md`; `updates` in the app's sources | `ci-releases.md` | `updates.md` |
| Brand package, launcher icons and aliases, manifests | `branding`, the icons in `app/src/main/res`, `app_icons.xml`, the app's manifests; `appicon` in its sources | `branding.md` | `app.md` |

Claude Code also loads these files by itself when it reads a matching file, through the
`.claude/rules` symlink and each file's `paths:`, but not when a shell command does.

## Names

| What | Value |
| --- | --- |
| Application ID | `org.iloni.fetch`, plus `.preview` and `.dev` on those channels |
| Namespaces | `org.iloni.fetch`, `org.iloni.fetch.core.{design,engine,data}` |
| Release channels | `stable`, `preview`, `dev` (product flavors; `dev` is the default) |
| Environment variables | `FETCH_*` (`FETCH_VERSION_CODE`, `FETCH_VERSION_NAME`, `FETCH_TEST_SLOTS`) |
| Gradle properties | `fetch.*` (`fetch.abi`, `fetch.abiSplits`) |
| Version codes | 1,200,000,000 plus the release run number |

## Commands

Always build through `./scripts/dev.sh` from the checkout you are working in. It sets
`ANDROID_HOME` (default `~/Android/Sdk`), checks for JDK 21 and queues heavy runs in a host-wide
pool shared with the companion repos (`WORKTREES.md`). A run also waits, for up to an hour, until
there is memory for it. Do not wait for memory yourself first, and give queued commands a long
timeout or run them in the background.

- `./scripts/dev.sh check`: everything CI checks. **It must pass on GitHub for your PR's latest
  commit before you finish**, which runs it on every push. Do not run it here as a routine: use it
  only for a failure there that targeted tests do not reproduce. (On trial since December 2026.)
- **Before you push:** run the unit tests for what you changed (next), then
  `./scripts/dev.sh format`. Only taking in `main` needs neither ("Pull requests and CI").
- `./scripts/dev.sh test <class or module>...`: some unit tests, as in `test TabGroups
  AddressResolverTest` or `test core/data`. A class goes by any part of its name, without the package
  and in whatever module it is, and `.method` picks one test. Without names it runs every module's.
  Further options go to Gradle.
- `./scripts/dev.sh lint`: the linters alone.
- `./scripts/dev.sh build [dev|preview|stable] [debug|release]`: assemble APKs.
- `./scripts/dev.sh android`: install Fetch Dev on the connected device and open it. `--static`
  installs an R8-minified `devRelease` in its place, keeping its tabs and settings, and `--watch`
  reloads on every saved change until Ctrl+C. `--target <serial>` (or `ANDROID_SERIAL`) picks a
  device: always name an emulator, as a physical device is preferred.
- `gh workflow run e2e.yml --ref <branch> -f filter=<Test>,<Test>`: targeted end-to-end tests, on
  GitHub, of the branch as pushed. Run those for what changed before a PR that touches the engine
  adapter, a page's surface or cover, tabs and sessions, downloads, folding or `MainActivity`, or that
  moves GeckoView (`docs/rules/e2e.md`). `./scripts/dev.sh e2e <filter>` runs them on an emulator
  here, only for writing or debugging a test, and for recordings the owner asks for.
- `./scripts/dev.sh icons`: regenerate launcher icons after `branding/` changes.

What must never happen, as others build and test on the same machine and devices:

- Never run tests or builds with `./scripts/dev.sh gradle` or `./gradlew`: they neither queue nor
  wait for memory, which is how the host runs out of it.
- Never stop Gradle daemons: `./gradlew --stop` ends other checkouts' builds.
- Never run Gradle's `connected*` or `install*` tasks: they act on every attached device, and
  uninstall Fetch Dev with its tabs and settings.
- Never install a debug build under the stable or preview application ID: that removes the
  installed app and its data.
- Never run more than one worker emulator at a time: check `adb devices` first. Several of them
  beside Gradle daemons exhaust the host's memory.
- Keep large files (AVDs, unpacked APKs and AARs, recordings) out of `/tmp`, which can be RAM: use
  a directory under `~/.cache` and delete them when finished.

## Conventions

- **This repository is public.** Keep secrets, private hostnames, personal details, private links
  and production URLs out of it, including commits and PR text.
- Use Conventional Commits: `<type>(<optional scope>): <description>`, for example
  `feat(engine): open private sessions` or `fix(bar): keep the pill above the keyboard`.
- End every commit message with a `Co-Authored-By:` line naming the agent that made it, whichever
  one you are.
- Kotlin follows ktlint's official style (`.editorconfig`), with the Compose rules.
- Only `:core:engine` imports `org.mozilla.geckoview`, and there is one `GeckoRuntime` per process.
- Every module has unit tests next to its code (`src/test/kotlin`); use Robolectric for
  Android-dependent code.
- Keep comments for the *why*; do not narrate the code.
- Versions live only in `gradle/libs.versions.toml`.

## What the owner's words mean

| The owner says | You do |
| --- | --- |
| "approved" or "merge" | Mark the PR ready, add `merge on pass` and merge once CI passes. No review first. |
| "review" | Request one repo-level AI review (the `ai review` label, cubic), deal with its findings and report back. Do not merge. |
| "review and merge" | The same review, then merge without asking again, unless a fix changes the look or behavior the owner approved. |
| "/code-review" | Run Claude's `/code-review`, never the repo-level review in its place, or the other way round. In Codex, this is its own `codex review --base origin/main --effort high`. Antigravity has no built-in review, so there a Claude reviewer runs it, through T3's `delegate_task`. With "and merge", as above. |

- Changes the owner names in the same message come first. If it isn't clear whether "approved"
  means the PR or only one detail of it, ask.
- "Let me review it" is not a request for an AI review.

## Pull requests and CI

`docs/ci.md` has the whole process, the labels and the merge commands.

- New features and fixes go through a draft PR targeting `main` unless the user explicitly asks
  for something else. Questions need no PR. Reuse the branch's PR if it has one, and link it in
  progress updates.
- Work in the assigned checkout. If it is on `main`, create a feature branch there. Rename a
  placeholder branch (`t3/<id>`) to `<type>/<short-description>` before opening the PR.
- Assign the PR to its creator (`--assignee @me`) and add the few existing labels that fit:
  `enhancement`, `bug`, `documentation`, `accessibility`, `maintenance`. Do not create labels.
- Give it a Conventional Commit title ending in the issue key, such as
  `feat(bar): floating pill states (FET-12)`, and fill `.github/pull_request_template.md` for a
  reviewer who has not seen the conversation. Update both when the scope changes.
- Before approval, `checks before approval` has CI's result, and red means that something failed.
  `validation`, which merging needs, is reported once `merge on pass` is on.
- `merge on pass` means functionality and design are approved and authorizes merging once
  `validation` passes. Never add it without that approval.
- Run the full end-to-end set, with the `run e2e` label on GitHub, only when targeted tests cannot
  give enough coverage or the user asks. It never permits merging.
- Once approved: mark the PR ready, add the label, and watch the latest commit's checks. Fix
  failures with the label left on. If a fix changes the approved functionality or design, return
  the PR to draft, remove the label and ask again.
- When `validation` passes, squash-merge if nothing new on `main` touches your files or behavior.
  Otherwise merge `main` in and push without testing here, except code you wrote for a conflict.
  Start any end-to-end tests it needs on GitHub (`docs/ci.md`); `validation` must pass again.
- The task ends when the PR is merged, the primary checkout's `main` is updated and the worktree is
  removed. Do not watch `main` afterwards. Report a failure that comes from `main`; do not fix it in
  an unrelated PR.

## Reviews

- **`/code-review high`, or your agent's form of it above, has a standing approval.** Run it once,
  without asking, before handing over a draft that changes sign-in, sessions, permissions or
  secrets; the Room schema or migrations; or CI and release workflows or the scripts they run.
  Documentation and test-only changes don't count. It never approves the merge, and a second pass
  needs the owner to ask.
- **The repo-level AI review (cubic) runs only when the owner asks**, every pass of it, an
  incremental one included. Its quota is very small: never apply `ai review` or post a
  `@cubic-dev-ai` request otherwise. `docs/ai-reviews.md` says when to recommend one and how to
  handle its findings. A review the owner asked for must finish before the merge.

## Working in parallel

- Work in the checkout or worktree you are started in. Do not create or switch to other
  worktrees unless the user asks.
- Only one agent should change the Room schema at a time: versions are sequential and each
  needs a migration (see `WORKTREES.md`).
- When your work is committed and merged, finish with `./scripts/worktree.sh self-remove -y`
  from inside the worktree. It refuses to delete uncommitted work.

## Shipping and operating

Releases are on: the tag, promote and release workflows really publish, and installed preview and
stable apps offer what they publish as an update. `docs/releases.md` describes the pipeline, and
`gh release list` shows what is out. Publishing anything, pushing tags, running the tag or promote
workflows, creating repository secrets or variables and changing repository settings each require
specific owner approval. Collect credentials only through private secret entry, never chat; never
commit signing keys.

## Keeping this file small

Every session loads this file, so it changes only when a rule for every task does. `check` fails
above 200 lines or 16 KB. A rule for one area goes in `docs/rules/`, a feature's description
in `docs/code/` with the change that needs it, and a procedure in its page in `docs/`. Nothing an
agent needs may live only in one agent's folder, and `AGENTS.md` files are not nested: Codex and
Antigravity don't load one below the folder they start in.
