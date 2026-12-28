# Releases

Fetch publishes signed Android APKs, with SHA-256 checksums and a small release description, on
[GitHub Releases](https://github.com/iiloni/fetch/releases). The pipeline is the companion apps'
(Catch, Throw, Bounce) without their server image ([ADR 0005](decisions/0005-release-pipeline-and-self-updater.md)).

**Publishing is on.** The [one-time setup](#one-time-setup) is done and `RELEASES_ENABLED` is
`true`, so running Tag release or Promote release, or pushing a `v*` tag, publishes to everyone who
has that channel installed. Each needs the owner's specific approval. Setting the variable to
anything else turns publishing off again.

## Channels and versions

| Channel | Git tag | GitHub release | Android package |
| --- | --- | --- | --- |
| Stable | `v0.1.0` | release, GitHub's latest | `org.iloni.fetch` |
| Preview | `v0.1.0-preview` | pre-release | `org.iloni.fetch.preview` |
| Dev | none | none | `org.iloni.fetch.dev` |

These are the companion apps' rules: explicit SemVer core versions, a single unnumbered
`-preview` suffix, no leading zeroes or build metadata. Preview advances independently of
stable. A preview is promoted by tagging its exact commit without the suffix and building it
again as stable. Never move or reuse a published tag.

Android's version name is the tag without `v`. Its version code is **1,200,000,000 plus this
repository's Release workflow run number** (1 to 99,999,999), so Fetch's codes are
1,200,000,001 to 1,299,999,999, apart from Bounce's 1,100,000,000 range and under Android's
2,100,000,000 limit. `scripts/release.py` computes it (`VERSION_CODE_BASE`) and
`app/build.gradle.kts` refuses a signed build outside the range. Preserve `release.yml` and its
workflow identity: a reset run counter would need a higher base. Reruns keep the original
code. As in the companion apps, a later backport run can give an older version a higher code
than a newer published APK; never overwrite published APKs to work around it.

## Release assets

Each release carries exactly these assets. The names are a contract: Obtainium and the in-app
updater find them by name.

| Asset | What it is |
| --- | --- |
| `fetch-<version>-arm64-v8a.apk` | The APK for 64-bit ARM, every supported phone and tablet |
| `fetch-<version>-universal.apk` | Every ABI GeckoView ships: `arm64-v8a`, `armeabi-v7a` and `x86_64` (there is no x86 GeckoView) |
| `<apk>.sha256` | `sha256sum` format: 64 lowercase hex digits, two spaces, the APK name, a newline |
| `fetch-release.json` | The release description below |

`<version>` is the tag without `v`, `-preview` included: `fetch-0.2.0-preview-arm64-v8a.apk`.

```json
{
  "schemaVersion": 1,
  "tag": "v0.2.0-preview",
  "version": "0.2.0-preview",
  "channel": "preview",
  "applicationId": "org.iloni.fetch.preview",
  "versionCode": 1200000012,
  "commit": "<40-hex source commit>",
  "signingCertSha256": "<64-hex certificate digest>",
  "apks": [
    { "abi": "arm64-v8a", "name": "fetch-0.2.0-preview-arm64-v8a.apk", "sha256": "<64-hex>", "size": 204463977 },
    { "abi": "universal", "name": "fetch-0.2.0-preview-universal.apk", "sha256": "<64-hex>", "size": 548952698 }
  ]
}
```

The **self-updater** (ADR 0005) lists its channel's releases through GitHub's API
(`prerelease` true and a `-preview` tag for preview, neither for stable; drafts skipped), reads
`fetch-release.json` from the newest by version, compares `versionCode` with the installed one,
downloads the APK for the device's ABI (`arm64-v8a`, otherwise `universal`), checks it against
both its `.sha256` file and the description and against the installed app's package, version and
signing certificate, and hands it to Android's installer, which refuses an APK signed with
another key. It builds every download address from the tag and asset name under
`https://github.com/iiloni/fetch/releases/download/`, never from a URL in an API answer. While the
API rate-limits anonymous requests, stable falls back to
`releases/latest/download/fetch-release.json`, without release notes; preview waits for the next
check. Every field of the description is checked, so `schemaVersion` changes only incompatibly.

**Obtainium**: add `https://github.com/iiloni/fetch` as a GitHub source, set *Filter APKs by
regular expression* to `arm64-v8a\.apk$` (or `universal\.apk$`), and turn on *Include
prereleases* only for Fetch Preview. Stable and preview are separate apps and install side by
side.

Native libraries and dex stay uncompressed in release APKs (ADR 0005): the `arm64-v8a` APK is
about 205 MB, and Android runs the libraries from it, so the installed app is about that size
too. Debug builds compress them for faster installs.

## One-time setup

This is done for `iiloni/fetch`; the steps remain as the reference for a new key or repository.
Do not repeat step 1 for this one: installed apps only take updates signed with the key they have.
Each step is the owner's; an agent needs the owner's specific approval for each and collects
nothing through chat.

1. Create and back up a persistent signing key outside every checkout, with JDK 21:

   ```bash
   umask 077
   mkdir -p ~/.local/share/fetch-signing
   keytool -genkeypair -storetype PKCS12 \
     -keystore ~/.local/share/fetch-signing/release.keystore \
     -alias fetch -keyalg RSA -keysize 3072 -validity 10000
   ```

   With PKCS12, the key password is the store password. Losing this key prevents updating
   existing installs. Use a key of Fetch's own, not a companion app's. The alias is a secret,
   and GitHub masks a secret's value in the logs of the jobs that use it, so those logs show
   `***` where "fetch" appears, as Bounce's and Throw's do for theirs. That is cosmetic: GitHub
   also drops any job output containing a secret, so the workflow keeps "fetch" out of them.
2. Configure four **repository Actions secrets**:

   | Secret | Value |
   | --- | --- |
   | `ANDROID_KEYSTORE_BASE64` | Base64 of the keystore file |
   | `ANDROID_KEYSTORE_PASSWORD` | Store password |
   | `ANDROID_KEY_ALIAS` | `fetch` for the example above |
   | `ANDROID_KEY_PASSWORD` | Key password (the store password for PKCS12) |

   Enter them through GitHub's settings, or from a terminal (the last three prompt without
   echoing):

   ```bash
   base64 -w 0 ~/.local/share/fetch-signing/release.keystore | gh secret set ANDROID_KEYSTORE_BASE64 -R iiloni/fetch
   gh secret set ANDROID_KEYSTORE_PASSWORD -R iiloni/fetch
   gh secret set ANDROID_KEY_ALIAS -R iiloni/fetch
   gh secret set ANDROID_KEY_PASSWORD -R iiloni/fetch
   ```

   The Release workflow decodes the key into an owner-only temporary file, builds without
   Gradle's configuration and build caches, and removes the file even after a failure.
3. To turn publishing on, set the **repository Actions variable** `RELEASES_ENABLED=true`.
   Unset, or any other value (`TRUE` included), stops Release before it builds and makes Tag
   release and Promote release fail before they tag. No personal access token is needed:
   scoped `GITHUB_TOKEN` permissions create tags and releases and request CI.
4. Releases must stay public: the updater and Obtainium download them anonymously.
5. Recommended: a tag ruleset that keeps `v*` tags from being moved or deleted while letting the
   release workflows create them. Release checks that its tag still names the commit it built
   before each publishing step, but only a ruleset covers the moments in between.
6. For the weekly bumps ([GeckoView](#geckoview-security-updates), Dark Reader and uBlock Origin): allow GitHub Actions to create pull
   requests (*Settings › Actions › General › Workflow permissions*). Without it a workflow
   pushes its branch and fails at opening the PR.

## Workflows and recovery

`tag-release.yml` runs only on the default branch and takes `channel` and `version_type`
(patch, minor, major). A read-only job runs
the default branch's `scripts/release.py` at an immutable commit against a separate checkout of
the selected target and computes the next tag from the highest reachable one. A separate job
creates the annotated tag through GitHub's API without running checked-out code, then
dispatches Release, since tags created with `GITHUB_TOKEN` start no workflow.
`promote-release.yml` resolves an explicit preview tag (annotated ones too), creates the stable
tag at its commit and dispatches Release. Both share the `fetch-tag-release` queue; neither
overwrites a tag.

`release.yml` takes a pushed `v*` tag, or a dispatch on an existing release tag; it rejects
branches, and tags on commits that are not on the default branch. It validates the version and the four signing secrets, then waits for CI's **check**
and **validation** jobs to have passed on that exact commit, as a push to the default branch or a dispatch.
A dispatch reports **validation** only on `main` or a tag.
A PR run does not count by itself. A run on `main` that [went by its PR's checks](ci.md#the-same-content-is-checked-once) does, as
long as the PR's run still shows that **check** passed there. With no complete run, or only cancelled ones, it requests CI on the tag and waits up to 75
minutes; failed CI needs an explicit rerun. At the same time it waits for the
[end-to-end tests](#the-end-to-end-tests-before-a-release). Then it builds `assemble<Channel>Release` through
`./scripts/dev.sh build`, signed, and `scripts/release.py package` checks each APK before
naming it: `apksigner` verifies a single v2+ signer whose certificate is the keystore's (never
a debug key), `aapt2` shows the channel's package, version name and code, and the APK holds
exactly its ABIs. It writes the checksums and `fetch-release.json`.

### The end-to-end tests before a release

The job `emulator-tests` (`release.py wait-for-e2e`) lets a commit be released once a
[full end-to-end run](ci.md#the-full-run-on-main) has passed for it, or for a commit that differs from it only in files the
app doesn't contain. `scripts/commit-runs.py` decides (`may_release`):

| The full runs | The release |
| --- | --- |
| One passed for this app, and none on `main` has failed since | Goes on at once |
| One is in progress for this app | Waits for it |
| None has tested this app | Requests one on the tag, once, and waits: about 15 minutes, at most two hours with the queue and repeats |
| The last one on `main` failed and is being run again | Waits for it |
| The last one on `main` failed, and this commit contains no later change to the app | Stops, also for an older commit that had passed |
| The last one on `main` failed, and this commit has a later change | Requests one on the tag. If it passes, that also settles the failure |

A flaky test, which passed all of its repeats, stops nothing. A run that was cancelled counts neither way.

**The weekly run at full size** ([ci.md](ci.md#the-full-run-on-main)) is judged by itself. No release waits for it or asks for one, but the last three rows go for its failure too: only a pass
at full size makes up for it, and the run that the release requests on the tag is then one at full size, beside the usual one.

**Before tagging**, run `python3 scripts/e2e-main.py latest`: a release that stops here leaves its tag behind, and its version is used up unless the
same commit passes later.

**An urgent release** takes about 15 minutes longer if no full run has tested its commit yet. To save them, start
`gh workflow run e2e.yml --ref main` as soon as the fix is merged. If `main` is red, there is no switch to release anyway:

- `failed`: merge a fix, or revert the change that broke it, and tag that commit. If the test itself is wrong, a PR that corrects or
  removes it does the same, in the open. After a failure at full size, start a second run with `-f full_size=true` beside the usual one.
- `unclear`: `gh run rerun <run> --failed`, and rerun Release once it is green.

A tag on a commit from before December 2026's change to this (FET-170) follows its own older workflow, without these tests.

### Building and publishing

A release build takes its dependencies from the Gradle cache that CI's **check** writes on `main`
(after every change to the build's own files, and otherwise when it is over 12 hours old), which it only reads. `check` builds no release, so it also runs `downloadPublishedDependencies`
(`app/build.gradle.kts`), which downloads the files that only a release build needs. Whatever is
missing from the cache is downloaded during the build. When a repository refuses a download for
now (429, 408 or 5xx), Gradle tries it again for about two minutes (`gradle.properties`) before
the build fails. If it still fails that way, rerun the failed jobs: nothing was published, and the
version code stays the same. A rerun builds the tag's own commit, but reads the newest cache.

Publication runs only after the build, and only while the tag still names the built commit. It
checks the downloaded checksums, uploads the assets to a draft, and publishes the release:
preview as a pre-release, stable as GitHub's latest unless a higher stable exists. Release
notes list the Conventional Commit changes since the previous tag (a stable release since the
previous stable, folding in the previews between), then the channel, package, version code,
signing certificate and source commit. An interrupted release resumes from its draft; a
published one cannot be overwritten, so choose a new version. Rerun the existing Release run
to keep its version code; rerunning Tag release makes another version. To recover a
promotion, dispatch Release on the stable tag it already created.

Examples, **only after authorization and setup**:

```bash
gh workflow run tag-release.yml -R iiloni/fetch --ref main -f channel=preview -f version_type=minor
gh workflow run promote-release.yml -R iiloni/fetch --ref main -f preview_tag=v0.1.0-preview
# Recovery after a tag exists:
gh workflow run release.yml -R iiloni/fetch --ref v0.1.0-preview
```

Local helpers use only Python 3, never fetch or push, and bump from the highest reachable tag
(0.0.0 with none):

```bash
git fetch origin --tags
./scripts/release.sh preview minor --dry-run
./scripts/release.sh stable promote v0.1.0-preview --dry-run
./scripts/release.sh changelog                 # unreleased changes
./scripts/release.sh changelog v0.1.0-preview  # one release
```

Without `--dry-run` the helper creates a local annotated tag; pushing it is a separate,
publishing step. There is no committed changelog. Actions artifacts expire after seven days;
release assets persist.

### Local builds

`./scripts/dev.sh build stable release` and `build preview release` produce unsigned
`app-<channel>-arm64-v8a-release-unsigned.apk` and `app-<channel>-universal-release-unsigned.apk`;
`devRelease` is signed with the debug key for `./scripts/dev.sh android --static`. A signed
preview or stable build needs `ANDROID_KEYSTORE_PATH` (the keystore file),
`ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`,
`FETCH_VERSION_CODE` (in Fetch's range) and `FETCH_VERSION_NAME`, and
`--no-configuration-cache`. A partial set fails a preview or stable release build; builds that
request none ignore these variables. Debug builds of every channel keep
the debug key, and a debug stable or preview APK cannot replace a release-signed one.

## GeckoView security updates

`geckoview-bump.yml` runs every Monday and on request. `scripts/geckoview-bump.py` reads
`maven.mozilla.org`'s metadata for `org.mozilla.geckoview:geckoview` (the release channel's
artifact; beta and nightly are separate) and picks the newest `MAJOR.MINOR.BUILDID` above the
pinned version. It reads that release's POM for the `kotlin-stdlib` it is compiled against and,
with a few HTTP range requests, the AAR's `minCompileSdk`, and lists in the PR body whatever
else the bump needs: a higher Kotlin, a higher compileSdk and its SDK platform in CI, or the
comments and ADR 0001 that name the major.

A job without write access applies the bump and runs `./scripts/dev.sh check`. A separate job
commits only the version line to the `chore/geckoview-bump` branch and opens, or updates, the
PR `chore(engine): bump GeckoView to <version>` with the `maintenance` label and the check's
result. It opens the PR when the check fails too, so a security update that needs work is
seen. It never overwrites commits someone else added to that branch. A PR opened with
`GITHUB_TOKEN` starts no CI of its own; PR CI runs once someone updates it or adds
`merge on pass`, which merging needs. Who reviews and merges the weekly PRs is in
[rules/ci-releases.md](rules/ci-releases.md).
