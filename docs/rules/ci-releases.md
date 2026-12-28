---
paths:
  - ".github/workflows/**"
  - "scripts/**"
  - "docs/releases.md"
  - "app/src/main/kotlin/org/iloni/fetch/updates/**"
---

# CI, scripts and releases

- **Scripts**: `check` runs shellcheck and the tests in `scripts/tests`. `./scripts/dev.sh script-tests` runs those tests alone, and with parts of file names
  only some, as in `script-tests commit_runs dev_e2e`.
- **The slow script tests** (`SLOW` in `scripts/script-tests.py`) run in CI only if something they may read has changed. They cannot open what its list `UNREAD`
  has, so keep tests that read the rest of the repository in quick files. A new script or folder counts as read until it is listed there.
- **An install's progress** (`android_adb_install` in `dev.sh`): other tools read its line `Sending the app: 45% of 131 MB`, and set `INSTALL_STEP`,
  which the companion repos share and so has no `FETCH_`. Keep both. It goes by what the
  device has confirmed on its TCP connection (`ss`), as adb takes in most of an APK long before it has left. It only informs: an install must never depend on it.
- **CI**: `ci.yml` runs `./scripts/dev.sh check`, the scripts' tests in a job of their own and the `validation` gate (`scripts/ci-validation.sh`). What each check means is in `docs/ci.md`.
- **Which run counts for a commit** is decided in one place, `scripts/commit-runs.py`: for releases, for the full end-to-end runs on `main`, for
  whether a scheduled one is needed and for CI's reuse of an earlier pass. It goes by the names of jobs (`check`, `script-tests`, `validation`, `full set`) and of two steps in
  `ci.yml` (`TESTED`, `REUSED`), so rename one there too. A new script or
  workflow counts as part of the app until it is in its list `OUTSIDE_THE_APP`. Whatever is unclear must run the tests or stop the release.
- **The same content is checked once** (`scripts/ci-reuse.py`, `docs/ci.md`). A new job in `ci.yml` that tests the content needs the step `Test commit …` and
  `check`'s condition, and goes in `CONTENT_JOBS` and in the gate's `needs` and `CHECK_RESULTS`. In `gate-name`, nothing may run before the step `earlier`.
- **SDK packages** are installed in `ci.yml`, `e2e.yml`, `release.yml`, `geckoview-bump.yml`, `darkreader-bump.yml` and `ublock-bump.yml`; move all six with `compileSdk` or the build tools.
  The emulator and its system image are `e2e.py`'s, which installs them on GitHub's runners.
- **Releases are on.** `tag-release.yml`, `promote-release.yml` and `release.yml`, over `scripts/release.py`, tag, build, verify and publish signed stable and preview APKs. A release waits for CI and
  for a full end-to-end run, and stops while the last one on `main` is red. All are gated on
  `RELEASES_ENABLED` and the four `ANDROID_KEY*` secrets. Running the tag or promote workflow, or pushing a tag, publishes and needs the owner's
  specific approval.
- **Asset names and `fetch-release.json`** are a contract that installed apps read: `fetch-<version>-arm64-v8a.apk` and `fetch-<version>-universal.apk`, each with a `.sha256`. `docs/releases.md` fixes them.
  The updater's own checks are in ADR 0005 and `docs/code/updates.md`.
- **The updater** downloads only from Fetch's release assets and hands nothing to the installer that it has not verified.
- **Signing keys** are never committed. `./scripts/release.sh` only tags locally and prints changelogs; pushing a tag publishes.

The weekly bumps open a tested PR each. An agent reviews it, and the owner has approved merging it (December 2026) once that agent finds it safe,
which is the approval `merge on pass` needs. These still go to the owner: a fix that changes how Fetch looks or behaves, new extension
permissions, and a failure nobody can explain.

- `geckoview-bump.yml` (`scripts/geckoview-bump.py`) checks maven.mozilla.org and opens `chore(engine): bump GeckoView to <version>`, which changes only the version and names any Kotlin or
  compileSdk raise it needs.
- `darkreader-bump.yml` (`scripts/darkreader-bump.py`) does the same for Dark Reader's engine (npm) and site lists (GitHub), each at its own version. It flags upstream
  changes to the files `detector.js` and `sites.js` are ported from.
- `ublock-bump.yml` (`scripts/ublock-bump.py`) checks addons.mozilla.org and opens `chore(engine): bump uBlock Origin to <version>`, which changes only the pin. It names what changed in the
  manifest: permissions, the Gecko versions it accepts, and the rest. The add-on never enters the repository or an artifact (ADR 0004). `check` does not install it, so
  run its upgrade test on the bump's branch (`docs/rules/e2e.md`).
