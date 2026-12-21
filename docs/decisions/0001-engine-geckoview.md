# 0001: GeckoView engine, four modules, native stack

Status: accepted (2026-12-20)

## Context

Fetch replaces Samsung Internet as a daily driver ([spec](../spec.md)). It needs full
uBlock Origin, built-in tracking protection, private tabs that are really isolated, and an
engine that does not change under it when Android's WebView updates. Its interface is
custom throughout: a floating bar, gestures and two responsive tiers that no stock browser
toolkit provides.

## Decisions

**GeckoView, used directly.** Gecko runs uBlock Origin with its full filtering API and ships
Enhanced Tracking Protection. Fetch embeds `org.mozilla.geckoview:geckoview` from Mozilla's
Maven repository and does not use Mozilla's Android Components: their View-based browser
toolkit would fight the Compose UI, and Fetch needs only part of it. The cost is that Fetch
implements its own session management, prompts, downloads and media handling on
GeckoView's delegates.

**One module owns the engine.** `:core:engine` is the only module that depends on GeckoView.
It exposes `BrowserEngine` and `EngineSession`; the app and other modules use those. This
keeps GeckoView's types, threading rules and one-runtime-per-process limit in one place and
lets everything else be tested without it. `GeckoBrowserEngine` starts the runtime with the
first session, not at launch.

**GeckoView follows Firefox release.** The version is pinned in `gradle/libs.versions.toml`
and moved to each new release-channel build (roughly monthly), since it carries security
fixes. Beta and Nightly GeckoView are not used.

**Four modules.** `:app` (application, DI, UI), `:core:design` (tokens and theme),
`:core:engine` (the adapter) and `:core:data` (Room and DataStore behind repositories). New
modules are added when one of these grows a clearly separate concern, not ahead of time.

**Manual dependency injection.** `AppContainer`, created lazily by `FetchApplication`, wires
the object graph. Four modules do not need Hilt or Koin, and constructors stay explicit.

**SDK levels.** `minSdk` 31 (Android 12) and `targetSdk` 36. `compileSdk` is **37.2**:
GeckoView 162 declares that minimum, and Compose BOM 2026.12.00 needs at least 37.1.
`compileSdk` only changes which APIs the code can see; runtime behavior follows
`targetSdk`, which stays 36 until it is moved deliberately.

**Toolchain.** JDK 21, Gradle 9.9 (wrapper), Android Gradle Plugin 9.5 with its built-in
Kotlin support, Kotlin 2.4.21 (the version GeckoView 162 is compiled against; move Kotlin
up with GeckoView, never below it), KSP 2.3 for Room, and Spotless with ktlint and the
Compose ktlint rules for formatting. Versions live only in the catalog.

**Build variants.** Channels are product flavors of one `channel` dimension: `dev`
(default, `.dev`), `preview` (`.preview`) and `stable` (`org.iloni.fetch`). Debug builds
package only the 64-bit ABIs (or the connected device's, through `./scripts/dev.sh
android`), since GeckoView's native libraries are about 180 MB per ABI (debug builds
compress them to about 75 MB, ADR 0005).
Release builds split into an `arm64-v8a` APK and a universal one.

## Consequences

- A GeckoView update is a one-line change, but must be checked against Kotlin, compileSdk
  and the AAR's declared minimums; the build fails loudly when they disagree.
- Features that Android Components would have provided (download handling, prompts,
  media) are Fetch's own code, inside `:core:engine` or behind its interfaces.
- **Revisit trigger:** reconsider Android Components if more than a third of the adapter
  ends up reimplementing one of its modules unchanged.
