# Fetch

Fetch is an open-source Android browser for phones, foldables and tablets, built with
Kotlin, Jetpack Compose and Mozilla's [GeckoView](https://mozilla.github.io/geckoview/).
It aims to be a daily driver: a compact floating bottom bar, a layout that adapts as a
foldable opens and closes, Tracking Protection and uBlock Origin built in, and nothing
leaving the device unless you ask.

It is early: the repository holds the foundation (build, modules, design tokens, engine
adapter, CI) and the [v1 specification](docs/spec.md). Features land epic by epic.

## Architecture

| Module | What lives there |
| --- | --- |
| `:app` | The application: `FetchApplication`, the hand-wired `AppContainer`, `MainActivity` and the Compose UI. Release channels are product flavors. |
| `:core:design` | Design tokens and the Compose theme: warm graphite neutrals, the Royal Iris accent, motion springs, Haze glass. |
| `:core:engine` | The browser engine behind an adapter (`BrowserEngine`, `EngineSession`). The only module that depends on GeckoView. |
| `:core:data` | Local data: Room and DataStore behind repository interfaces ready for sync later. |

`branding/` is the brand source package (icons and channel tokens); launcher icons are
generated from it. Decisions and their reasons are in [docs/decisions](docs/decisions/).

## Build and test

You need JDK 21 and the Android SDK (platform `android-37.2`, build-tools 36.0.0).
`ANDROID_HOME` defaults to `~/Android/Sdk`.

```bash
./scripts/dev.sh check     # brand and icon checks, ktlint, Android lint, unit tests, devDebug APK
./scripts/dev.sh test      # unit tests of every module; `test TabGroups` for some classes, `test app` for a module
./scripts/dev.sh build     # assemble Fetch Dev (debug); `build stable release` for release APKs
./scripts/dev.sh android   # build Fetch Dev, install it on the device and open it
./scripts/dev.sh android --static  # the same with an optimized (R8) build, installed over the debug one
./scripts/dev.sh android --watch   # live reload: rebuild, reinstall and reopen on each save
./scripts/dev.sh format    # apply ktlint formatting
```

Plain Gradle works too: `./gradlew assembleDevDebug`, `./gradlew testDevDebugUnitTest
testDebugUnitTest`. The script adds a host-wide queue so parallel checkouts take turns
(see [WORKTREES.md](WORKTREES.md)).

### Channels

| Channel | Application ID | Name |
| --- | --- | --- |
| `stable` | `org.iloni.fetch` | Fetch |
| `preview` | `org.iloni.fetch.preview` | Fetch Preview |
| `dev` (default) | `org.iloni.fetch.dev` | Fetch Dev |

The three install side by side. Release builds produce an `arm64-v8a` APK and a universal
one; they are signed only by the release workflow
([ADR 0005](docs/decisions/0005-release-pipeline-and-self-updater.md),
[releases](docs/releases.md)).

### Passwords and passkeys

Fetch fills logins and passkeys from your own password manager through Android Autofill
and Credential Manager. Bitwarden needs a one-time step to trust Fetch with passkeys:
[docs/passwords-and-passkeys.md](docs/passwords-and-passkeys.md).

## Contributing

Read [AGENTS.md](AGENTS.md) for conventions, [the code maps](docs/code/README.md) for where each feature
lives, and [Pull requests and CI](docs/ci.md) for how changes get merged. Commits follow
[Conventional Commits](https://www.conventionalcommits.org/).

## License

Fetch is [MIT licensed](LICENSE). GeckoView is distributed under the
[Mozilla Public License 2.0](https://www.mozilla.org/MPL/2.0/). uBlock Origin is not part of
this repository or its APKs: the app downloads it from addons.mozilla.org on first launch
([ADR 0004](docs/decisions/0004-ublock-origin-amo-licensing.md)).
