# 0005: Release pipeline and self-updater

Status: accepted (2026-12-20). The flavors, version code base, ABI splits, release workflows
and weekly GeckoView bump exist ([docs/releases.md](../releases.md)); the self-updater exists
since 2026-12-21 (`app/.../updates`), handing its APK to Android's installer rather than a
`PackageInstaller` session (below).

## Context

Fetch is distributed outside Google Play, like Catch, Throw and Bounce, so it needs its own
signed releases and a way for installed apps to update. A browser's engine carries security
fixes, so updates must be easy to take.

## Decisions

**Three channels, side by side.** `stable` (`org.iloni.fetch`), `preview`
(`org.iloni.fetch.preview`) and `dev` (`org.iloni.fetch.dev`) are product flavors with
their own application IDs, names and default launcher icons (ADR 0002). Dev builds are never published.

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

**Compressed code in debug builds, uncompressed in release.** GeckoView's libraries are about
180 MB per ABI (`libxul.so` alone 156 MB on `arm64-v8a`). Stored uncompressed, AGP's default,
Android runs them from the APK and the installed app holds one copy; compressed, the APK shrinks
by half but Android keeps it and extracts the libraries beside it. Release builds stay
uncompressed, so a user's phone holds the least: the download is the larger cost, and a later
compressed transport for the self-updater can shrink it without changing the APK. Debug builds
(`jniLibs.useLegacyPackaging` and `dex.useLegacyPackaging`) compress the libraries and their
unminified dex, so `dev.sh android` pushes and installs about half as much; the extra space on a
development phone does not matter. `omni.ja` stays stored in both, as in Firefox for Android,
because GeckoView reads it from the APK. Measured on GeckoView 162 (2026-12-21; an arm64
foldable on Android 17, adb over Wi-Fi):

| Build | Before | After |
| --- | --- | --- |
| `stableRelease` `arm64-v8a` (also `devRelease -Pfetch.abi=arm64-v8a`) | 204.6 MB | 205.2 MB |
| `stableRelease` universal | 549.0 MB | 549.7 MB |
| `devDebug` (`arm64-v8a` and `x86_64`) | 451.8 MB | 210.7 MB |
| `devDebug -Pfetch.abi=arm64-v8a` (`dev.sh android`) | 249.2 MB | 120.2 MB |
| `adb install -r` of that `devDebug`, two runs | 11.8 s, 8.9 s | 5.5 s, 6.7 s |
| Installed `devRelease` (`du` of its code path) | 196 MiB | 196 MiB (270 MiB if compressed) |

Release APKs grow by 0.6 MB because `omni.ja` is no longer deflated. The libraries are already
stripped and their ELF segments 16 KB aligned, so both packagings load on 16 KB page devices.
Locale filters, fonts and `META-INF` together come to under 1 MB and are left alone.

**A fixed asset contract.** Each release publishes `fetch-<version>-arm64-v8a.apk`,
`fetch-<version>-universal.apk`, a `sha256sum`-format `.sha256` file for each, and
`fetch-release.json` (schema 1: tag, version, channel, application ID, version code, source
commit, signing certificate digest, and each APK's ABI, name, SHA-256 and size), so the updater
compares version codes without parsing notes or downloading APKs, and Obtainium filters by
name. Before publishing, the workflow checks every APK's package, version, ABIs and single
release signer. [docs/releases.md](../releases.md) is the reference.

**A self-updater for stable and preview.** The app checks its channel's GitHub Releases
(at launch, at most daily **(default)**, and from Settings), compares version codes, and
offers the update on Settings' own Updates page and, once per release, in a dialog over the
browser (Later, or View update to open that page), as Catch's and Throw's update prompts do. It
downloads the APK for the device's ABI (`arm64-v8a` when `Build.SUPPORTED_ABIS` has it,
otherwise universal) only from `https://github.com/iiloni/fetch/releases/download/`, following
redirects only to GitHub's asset storage over HTTPS. Before anything reaches the installer, the
APK must match the SHA-256 and size in both `fetch-release.json` and its `.sha256` file, and
Android's reading of it (`getPackageArchiveInfo`) must show the installed package, the release's
version name and code (strictly above the installed one) and the installed app's signing
certificates. It then hands the APK to Android's installer (`ACTION_VIEW` on a `FileProvider`
URI scoped to the updater's cache directory), as Catch, Throw and Bounce do: the system's own
confirmation screen, no session bookkeeping, and Android still refuses an APK signed with
another key. A failed or cancelled download is deleted at once; a downloaded one at the next
launch. A build whose key is not the release key (a local or debug build) is told it cannot
update itself before it downloads anything. Dev builds never check for updates.

**GeckoView security updates come as weekly PRs.** A scheduled workflow looks for a newer
stable GeckoView on maven.mozilla.org, tests the bump with the full check, and opens or updates
one `chore(engine)` PR naming the Kotlin and compileSdk it needs. An agent reviews
it and merges it once it finds it safe, as the owner decided for every weekly update PR on
2026-12-25. A fix that changes how Fetch looks or behaves, new extension permissions and an
unexplained failure still go to the owner.

## Consequences

- Publishing, tagging, creating secrets and changing repository settings each need the
  owner's explicit approval. The bump workflows open PRs only once the owner allows GitHub
  Actions to create them.
- Because dev builds are never published, `devRelease` is signed with the local debug key,
  so `./scripts/dev.sh android --static` can install an optimized build over `devDebug`
  without losing its data. Preview and stable release builds stay unsigned outside the
  workflow.
- Release APKs stay about 205 MB to download. **Revisit trigger:** when the self-updater
  lands, publish a compressed copy of each APK (about 70 MB) for it to download and expand
  before installing, keeping one copy on the device. An App Bundle store would compress the
  download itself.
- Debug installs extract the libraries, so a development phone holds about 290 MiB for Fetch
  Dev, and debug packaging deflates them on every full repackage.
- The updater needs `REQUEST_INSTALL_PACKAGES` and the user's one-time "install unknown
  apps" permission for Fetch.
- **Revisit trigger:** if Fetch is published on F-Droid or Play, that store's updater
  replaces the self-updater for its builds.
