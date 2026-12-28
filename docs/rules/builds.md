---
paths:
  - "**/*.gradle.kts"
  - "gradle/**"
  - "gradle.properties"
  - "app/proguard-rules.pro"
  - "core/engine/consumer-rules.pro"
---

# Gradle, versions and packaging

## Memory

- What builds hold with the JVM options in `gradle.properties` is set aside for them by `scripts/build-memory.py` (`LIGHT` and
  `HEAVY`, `WORKTREES.md`). Measure both kinds again when changing those options, with daemons that have already built: they
  hold more with every heavy build.
- The app's unit tests run in two processes on GitHub and in one everywhere else (`docs/ci.md`), as `build-memory.py` counts one.
- `scripts/memory-limit.py` ends a build that comes to 12 GB (`WORKTREES.md`, "Memory limits"). Its limit goes with the daemon, so
  it has to be well above what the heaviest build needs. Start Gradle only through `gradle` in `dev.sh` or `Build` in `e2e.py`, which set it.

## Versions

- Versions live only in `gradle/libs.versions.toml`.
- `compileSdk` is 37.2 because GeckoView declares it; the build fails with a clear message when an AAR needs more. Install the
  platform with `sdkmanager "platforms;android-37.2"`.
- Kotlin must stay at or above the version GeckoView is compiled against (its POM's `kotlin-stdlib`). Check it when moving
  GeckoView.
- The Android SDK packages are installed in `ci.yml`, `e2e.yml`, `release.yml`, `geckoview-bump.yml`, `darkreader-bump.yml` and `ublock-bump.yml`; move all six with `compileSdk` or the build
  tools.

## Packaging

- `-Pfetch.notDebuggable` takes `android:debuggable` off the manifest of `devDebug`, for the end-to-end tests (`docs/rules/e2e.md`). Nothing else passes it.
- Debug APKs contain only 64-bit native libraries. `-Pfetch.abi=<abi>` packages a single ABI in any variant and turns release ABI
  splits off. `dev.sh android` passes the device's, so a 32-bit device works there, while a hand-run build for one needs
  `-Pfetch.abi=armeabi-v7a`.
- Debug APKs store native libraries and dex compressed, for faster installs; release APKs keep them uncompressed, so the
  installed app holds one copy (ADR 0005). Keep `omni.ja` stored in both: GeckoView reads it in place.

## Signing

- `app/build.gradle.kts` signs preview and stable release builds only when `ANDROID_KEYSTORE_PATH` and its passwords and alias are set and such a task is
  requested. Outside the release workflow, `previewRelease` and `stableRelease` stay unsigned (ADR 0005).
- `devRelease` is signed with the debug key for `dev.sh android --static`.
- Never put a signing config on the release build type: it would override the flavors'.
- Never install a debug build under the stable or preview application ID: the installer would remove that app and its
  data. `dev.sh android` always installs Fetch Dev.
