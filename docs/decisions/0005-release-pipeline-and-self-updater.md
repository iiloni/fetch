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
workflow provides `ANDROID_KEYSTORE_PATH`, its passwords and alias.

**Compressed native libraries in every APK.** GeckoView's libraries are about 180 MB per ABI
(`libxul.so` alone 156 MB on `arm64-v8a`). AGP stores them uncompressed by default so Android
can map them from the APK, which made the `arm64-v8a` release APK 205 MB and a two-ABI
`devDebug` 452 MB. Every variant now sets `jniLibs.useLegacyPackaging`, so they are deflated
and Android extracts them once at install, as Firefox for Android ships them. Debug builds also
deflate their unminified dex (about 50 MB); release dex, a few MB after R8, stays uncompressed
so ART maps it in place. `omni.ja` stays stored, as in Firefox, because GeckoView reads it from
the APK. Measured on GeckoView 162 (2026-12-21; an arm64 foldable on Android 17, adb over Wi-Fi):

| Build | Before | After |
| --- | --- | --- |
| `stableRelease` `arm64-v8a` (also `devRelease -Pfetch.abi=arm64-v8a`) | 204.6 MB | 99.6 MB |
| `stableRelease` universal | 549.0 MB | 256.8 MB |
| `devDebug` (`arm64-v8a` and `x86_64`) | 451.8 MB | 210.7 MB |
| `devDebug -Pfetch.abi=arm64-v8a` (`dev.sh android`) | 249.2 MB | 120.2 MB |
| `adb install -r` of that `devDebug`, two runs | 11.8 s, 8.9 s | 5.5 s, 6.7 s |

The libraries are already stripped and their ELF segments 16 KB aligned, so extracted copies
load on 16 KB page devices; zip alignment only matters for libraries mapped from the APK.
Locale filters, fonts and `META-INF` together come to under 1 MB and are left alone.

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
- Compressed libraries cost space on the device: the installed `arm64-v8a` app holds the
  100 MB APK plus about 175 MB of extracted libraries, against 205 MB before, and installs
  spend a few seconds extracting them. The download and the `adb` push halve. Packaging
  deflates the libraries on every build that repackages them: about 20 seconds more for the
  two stable release APKs here. **Revisit
  trigger:** if Fetch ships as an App Bundle, the store compresses the download itself, so
  bundle builds should go back to uncompressed libraries, as Firefox's do.
- The updater needs `REQUEST_INSTALL_PACKAGES` and the user's one-time "install unknown
  apps" permission for Fetch.
- **Revisit trigger:** if Fetch is published on F-Droid or Play, that store's updater
  replaces the self-updater for its builds.
