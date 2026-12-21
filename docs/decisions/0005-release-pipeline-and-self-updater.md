# 0005: Release pipeline and self-updater

Status: accepted (2026-12-20). The flavors, version code base, ABI splits, release workflows
and weekly GeckoView bump exist ([docs/releases.md](../releases.md)); the updater is not built
yet.

## Context

Fetch is distributed outside Google Play, like Catch, Throw and Bounce, so it needs its own
signed releases and a way for installed apps to update. A browser's engine carries security
fixes, so updates must be easy to take.

## Decisions

**Three channels, side by side.** `stable` (`org.iloni.fetch`), `preview`
(`org.iloni.fetch.preview`) and `dev` (`org.iloni.fetch.dev`) are product flavors with
their own application IDs, names and icons. Dev builds are never published.

**Version codes.** `versionCode` is 1,200,000,000 plus the Release workflow's run number,
passed as `FETCH_VERSION_CODE`, with `FETCH_VERSION_NAME` alongside; local builds use
1,200,000,001 and `0.1.0`. The base keeps Fetch's codes apart from the companion apps'
(Bounce uses 1,100,000,000) and below Android's 2,100,000,000 limit.

**Releases follow the companion apps' pipeline.** Tag, promote and release workflows tag a
commit, build signed APKs on the exact tagged commit after full CI, and publish them to
GitHub Releases: preview tags as pre-releases, stable promotions of a tested preview as
releases. The workflows do nothing until the owner configures signing secrets and sets
`RELEASES_ENABLED`.

**Two APKs per release.** An `arm64-v8a` APK (every supported device) and a universal one.
Both channels are signed with the one release key, only inside the Release workflow; keys
never enter the repository. `app/build.gradle.kts` signs preview and stable release builds only when the
workflow provides `ANDROID_KEYSTORE_PATH`, its passwords and alias. Native libraries stay
uncompressed in release APKs (larger download, no extraction at install), as in every build.

**A fixed asset contract.** Each release publishes `fetch-<version>-arm64-v8a.apk`,
`fetch-<version>-universal.apk`, a `sha256sum`-format `.sha256` file for each, and
`fetch-release.json` (schema 1: tag, version, channel, application ID, version code, source
commit, signing certificate digest, and each APK's ABI, name, SHA-256 and size), so the updater
compares version codes without parsing notes or downloading APKs, and Obtainium filters by
name. Before publishing, the workflow checks every APK's package, version, ABIs and single
release signer. [docs/releases.md](../releases.md) is the reference.

**A self-updater for stable and preview.** The app checks its channel's GitHub Releases
(at launch, at most daily **(default)**), compares version codes, and offers the update in
Settings and with a quiet prompt. It downloads the APK for the device's ABI, verifies its
SHA-256 against the checksum published with the release, and installs it through a
`PackageInstaller` session; Android itself refuses an APK signed with another key. Dev
builds do not check for updates.

**GeckoView security updates come as weekly PRs.** A scheduled workflow looks for a newer
stable GeckoView on maven.mozilla.org, tests the bump with the full check, and opens or updates
one `chore(engine)` PR naming the Kotlin and compileSdk it needs. Merging stays the owner's.

## Consequences

- Publishing, tagging, creating secrets and changing repository settings each need the
  owner's explicit approval. The bump workflow opens PRs only once the owner allows GitHub
  Actions to create them.
- Because dev builds are never published, `devRelease` is signed with the local debug key,
  so `./scripts/dev.sh android --static` can install an optimized build over `devDebug`
  without losing its data. Preview and stable release builds stay unsigned outside the
  workflow.
- The updater needs `REQUEST_INSTALL_PACKAGES` and the user's one-time "install unknown
  apps" permission for Fetch.
- **Revisit trigger:** if Fetch is published on F-Droid or Play, that store's updater
  replaces the self-updater for its builds.
