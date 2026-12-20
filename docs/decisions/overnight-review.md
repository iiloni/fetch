# Overnight review log

Agents working on pre-approved epics without the owner append the notable judgment calls
they made here, so the owner can review them in one place in the morning. This is a log,
not a decision record: a call that changes architecture still updates the spec or an ADR in
the same PR, and its entry here points to that change.

## How to add an entry

Append a section per PR, newest last, and mention it in the PR body:

```markdown
## FET-XX: <PR title> (#<PR number>)

- **<Topic>.** What was decided, the alternatives, and why. Link the file, spec section or
  ADR that carries it. Say what to change if the owner disagrees.
```

Record calls the owner would reasonably want to weigh in on: deviations from the brief,
version or tooling choices with trade-offs, product defaults the spec left open, and
anything deferred. Skip routine implementation detail. Once the owner has reviewed an
entry, they may mark it **Reviewed** or delete it.

## FET-6: Repo foundation, 4-module Gradle scaffold, MIT license, spec & CI (#1)

- **compileSdk is 37.2, not 36.** GeckoView 162 declares `minCompileSdk` 37.2, and Compose
  BOM 2026.12.00 (UI 1.13.1) and androidx.core 1.19.1 at least 37.1, so the build cannot
  compile against 36 with the pinned versions. `targetSdk` stays 36 as briefed, so runtime
  behavior is unchanged; `minSdk` is 31. CI installs `platforms;android-37.2`
  ([ADR 0001](0001-engine-geckoview.md)). To go back to 36, GeckoView and the Compose BOM
  would both have to move to older releases.
- **Toolchain.** Gradle 9.9.4 (wrapper, checksum pinned), AGP 9.5.3 with its built-in
  Kotlin, Kotlin 2.4.21 (what GeckoView 162 is compiled against; 2.5.0 exists but stays
  out until GeckoView moves), KSP 2.3.16, Room 2.8.5, DataStore 1.3.0, core-ktx 1.20.0,
  activity-compose 1.13.1, lifecycle 2.11.1, coroutines 1.11.0, WindowManager 1.5.1,
  Haze 2.3.0, Robolectric 4.18.1. All the latest stable releases compatible with each other.
- **Formatting is Spotless + ktlint 1.8.0 + the Compose ktlint rules 0.6.10.** Rules 0.7.0
  need ktlint 2.0, which moved to the `io.github.ktlint.core` group; Spotless 8.12 still
  resolves ktlint from `com.pinterest.ktlint` and fails on 2.0 (tried). Move both when
  Spotless supports the new group. ktlint's chain-wrapping rule is off for `*.gradle.kts`
  only, to keep catalog lookups readable.
- **Launcher icons are generated now.** `scripts/generate-launcher-icons.py` converts each
  channel's adaptive background and foreground and the shared monochrome SVG into
  VectorDrawables; `dev.sh check` fails if they drift from `branding/`. The tile's drop
  shadow is dropped (VectorDrawable has no filters), as the brand spec anticipates.
- **Debug APKs carry 64-bit ABIs only.** GeckoView's libraries are about 200 MB per ABI and
  stored uncompressed, so `devDebug` keeps `arm64-v8a` and `x86_64` (about 460 MB), and
  `./scripts/dev.sh android` passes `-Pfetch.debugAbi=<device ABI>` so an install carries
  one copy. ABI splits turn on automatically when a release task is requested
  (`-Pfetch.abiSplits` overrides). The universal release APK is about 550 MB uncompressed;
  compressing native libraries in release is left to the release epic
  ([ADR 0005](0005-release-pipeline-and-self-updater.md)).
- **Palette values.** Neutrals are Bounce's OKLCH tokens converted to sRGB. The dark-scheme
  accent is `#9EA4FF` (Royal Iris's hue lifted to OKLCH L 0.75), and light muted text is
  `#665F58` (Bounce's stricter muted value) because `#6E6860` fell to 4.47:1 on the
  secondary surface. `FetchColorsTest` enforces AA on every surface and on glass.
- **Fonts are not bundled yet.** Figtree and Bricolage Grotesque are specified
  ([ADR 0002](0002-design-system-and-glass.md)); the theme uses the platform font until the
  design-system epic adds the font files with their OFL licenses.
- **Spec defaults.** Where the brief left a v1 detail open, `docs/spec.md` marks the
  starting point **(default)**: the `Center` collapse strategy, the Right URL pill side,
  Standard Tracking Protection, a tier change applying desktop/mobile mode on the next
  navigation instead of reloading, backup excluding browsing data, the tier thresholds in
  ADR 0003, the v2 items beyond sync and the top bar, and the "never" items beyond PWAs,
  WebView and GPL code.
- **Address bar input.** `AddressResolver` turns `javascript:`, `data:`, `file:` and any
  other scheme outside a small web allowlist into a search, gives bare (including
  internationalized) domains `https://`, gives `localhost`, IPv4 addresses and dotless
  `host:port` `http://`, and percent-encodes spaces in a pasted `http(s)` URL. Any
  `label.label` counts as a host, so `node.js` loads instead of searching; the address bar
  epic should check the TLD against the public suffix list. No default search engine is
  chosen yet; callers pass a template.
- **Tracking Protection levels set Gecko's whole configuration.** Standard and Strict each
  set the anti-tracking categories, the ETP level, strict social tracking and Total Cookie
  Protection (`ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS`), matching Firefox's modes
  (`GeckoContentBlocking`, found in code review).
- **Code review findings declined.** The `validation` gate runs the PR's own
  `scripts/ci-validation.sh`, so a PR could weaken it; but a `pull_request` run also uses
  the PR's own `ci.yml`, so moving the script would not close that, and Bounce's gate works
  the same way. The real protection is the owner's review and repository rules: consider
  CODEOWNERS or a ruleset for `.github/` and `scripts/ci-validation.sh`.
- **Android backup is off for browsing data.** `allowBackup="false"` plus data extraction
  rules that exclude every domain from cloud backup and device transfer.
- **CI reruns the full check when `merge on pass` is added.** There is no run-reuse logic
  like Bounce's yet; the label event runs `./scripts/dev.sh check` again (several minutes
  with a warm cache) so `validation` always reflects a check on the tested commit.

## FET-7: Standalone :core:design tokens, Royal Iris palette, glass & motion layer (#2)

- **Haze 2.3's blur is `hazeBlur` from `haze-blur`, not `hazeEffect`.** Haze 2 moved blur into
  a separate artifact with a typed modifier; `hazeEffect` is now the generic API for custom
  effects. `:core:design` adds `dev.chrisbanes.haze:haze-blur` 2.3.0 (same version as `haze`)
  as an `implementation` dependency and reads `HazeInput.Sources(state)`, not the
  experimental native backdrop ([ADR 0002](0002-design-system-and-glass.md)).
- **The glass modifiers take an explicit `FetchGlass`.** The Compose lint rules forbid
  `@Composable` modifier factories, so callers write
  `Modifier.fetchGlass(FetchTheme.glass, FetchTheme.shapes.pill)`. `FetchTheme.glass` resolves
  the mode (Blur, Tint, Solid) from `LocalFetchGlassState`, `LocalFetchGlassBlurEnabled` and
  reduced transparency.
- **The page is recorded only while glass can blur it (`fetchGlassSource`).** In Robolectric,
  a `hazeSource` with no blur reading it drew a blank frame once an earlier test in the
  process had used `hazeBlur`. Attaching the source only in Blur mode avoids that and saves
  recording the page into a layer under a `SurfaceView` engine or reduced transparency.
  **FET-8 should check on a device** that hiding the pill (the `Hide` collapse strategy)
  while the source stays attached doesn't blank the page; if it does, drop the source while
  no glass is visible.
- **Glass legibility contract.** Thin glass (pill, tab strip; 72 % light / 78 % dark) keeps
  primary text at least 4.5:1 over a pure black or white page and every role AA (primary
  AAA) over Fetch's own background. Thick glass (88 % / 90 %) and the no-blur fallback
  (94 %) keep every text role AA and primary text AAA over any page. `FetchColorsTest`
  composites each tint over black, white and the app background. Raising thin glass to make
  muted text pass over any page would need about 85 % / 91 % opacity, which stops reading
  as glass.
- **New color values.** Destructive `#B42318` / `#FFA094` (warm red, OKLCH hue about 29);
  `accentSubtle` is the accent at 10 % / 14 %; private mode is an iris-cast surface
  (`#ECEAF5` / `#221E2E`) with Royal Iris End `#241F7D` as its light accent and `#C4C1FF` on
  dark. Glass border, highlight and shadow follow Catch's glass values, converted from OKLCH.
- **Reduced transparency is a theme parameter only.** Android has no public "reduce
  transparency" setting to follow, so `FetchTheme(reducedTransparency = …)` defaults to
  `false`; a Fetch setting can drive it later. Reduced motion follows the system's "Remove
  animations" (animator duration scale 0) and removes overshoot from every spring.
- **Fonts.** Static TTFs from the upstream repos (Figtree Regular to Bold; Bricolage
  Grotesque SemiBold to ExtraBold at the default optical size, not 96 pt, because mobile
  display sizes are 22 to 40 sp), with their OFL texts in `THIRD_PARTY_LICENSES/`. About
  580 KB in all. Bundling variable fonts instead would save a little space but add
  variation-axis setup.
- **Pill geometry.** The pill is 56 dp tall with a 22 dp radius (a rounded rectangle like
  Catch's dock, not a capsule), so 4 dp-inset controls are 48 dp touch targets with 18 dp
  concentric corners.
- **Haptic mapping.** `pillSnap` → `GestureThresholdActivate`, `tabSwitch` → `SegmentTick`,
  `sheetOpen` → `ContextClick`, `confirm` → `Confirm`, `reject` → `Reject`, through Compose's
  `HapticFeedback`, which falls back by platform release and honors the system setting.
- **Code review dispositions.** Fixed: blur now fails safe (`LocalFetchGlassBlurEnabled`
  defaults to `false`, and screens opt in; the shell does, since its page is Compose
  content); reduced motion observes the system setting live; `FetchGlass` is equal by
  value; outer typography and spacing overrides are inherited like shapes; Material's
  remaining roles (`surfaceTint` transparent, error, tertiary and inverse roles) come from
  Fetch's tokens; the ADR and spec contrast wording now matches the glass contract.
  Declined: clipping the drop shadow out from under the 94 % fallback glass. It shows
  through at about 6 %, which darkens light glass by about 1 % (well within the contrast
  margins), only raises contrast for light text in dark mode, and the Blur fill covers it.

## FET-8: GeckoView adapter, floating pill, scroll collapse and tier preview (#4)

- **DuckDuckGo is the default search.** The spec left the search engine open; typed text
  that is not an address goes to `https://duckduckgo.com/?q=%s` (`SearchEngine` in
  `BrowserController`, now also a line in the spec's bar section). Google is defined but not
  offered, and there is no search setting yet. To change the default, change
  `SearchEngine.Default`.
- **Scroll is its own flow.** `EngineSession.scroll` is separate from `state`, because it
  changes every frame and a conflated `StateFlow` may drop intermediate values; the
  collapse logic only needs the latest offset, and nothing that watches the page's title or
  progress recomposes per frame.
- **Collapse thresholds.** The bar collapses after 48 dp of continuous downward travel,
  expands after 24 dp upward, always expands within 16 dp of the top, and treats a jump of
  more than 2000 px (an anchor link, a restored scroll) as a reset rather than a scroll
  (`ScrollCollapsePolicy` in `ui/bar/BarModel.kt`). The `pillSnap` haptic plays only when a
  scroll-up expands the pill, not on every collapse, so reading a long page stays quiet.
- **Links that open a new window.** With one tab, a `target=_blank` link the user tapped
  opens in the current tab; a new window without a user gesture (a pop-up) is refused, and
  only `http`/`https` addresses are reopened, since the app's `loadUri` carries more
  authority than the page (`loadDecision` in `GeckoEngineSession.kt`). Revisit with tabs.
- **Per-session tracking protection is on.** `GeckoSessionSettings.useTrackingProtection`
  defaults to off, which would bypass the runtime's Standard content blocking for every
  session; Fetch's sessions turn it on.
- **Content process crashes.** The session reopens and restores its last saved state. A
  second crash within 15 s keeps the state and waits for the user's reload, so a page that
  kills the content process cannot loop.
- **Dynamic toolbar.** The page gets the full pill height (plus the navigation bar) as its
  dynamic toolbar maximum and, as the pill collapses or hides, a smaller bottom clipping,
  so fixed-position page footers sit above the pill. **Check on a device** that GeckoView's
  `setVerticalClipping` sign matches; if footers jump the wrong way, negate it in
  `GeckoEngineSession.setVisibleToolbarHeight`.
- **The keyboard.** GeckoView resizes the page for the keyboard itself, so the engine view
  gets no `imePadding`. The bar rides above its own keyboard while editing, and hides while
  the page's keyboard (a form field) is open and while a page is fullscreen.
- **Editing uses thick glass.** The editing pill shows muted placeholder text, which the
  glass legibility contract (FET-7) only allows over a page on thick glass.
- **Tab count and the tab strip.** The Compact pill shows "1" with a reject haptic on tap
  until the tab switcher exists. The Expanded row hides the count, because its strip
  preview already shows the tab, and the strip's `+` starts editing the address.
- **Desktop mode.** The tier sets desktop or mobile for the next navigation, never
  reloading (ADR 0003); `EngineSessionState.desktopMode` is the mode the page on screen was
  loaded in, so the menu's check and toggle always act on what the user sees. The menu's
  "Desktop site" overrides the tier for the rest of the session and reloads. The per-site override remembered in Room is deferred to a later
  epic, because FET-14 owns `:core:data` in parallel.
- **Deferred.** Process-death restore (ADR 0003 says browser state survives it; for now
  only configuration changes and recreation while the process lives keep the page),
  predictive back, the tab switcher, find in page, and suggestions while editing. The new
  tab page is a placeholder and does not open the keyboard on launch, which the spec's
  "bar in Editing state ready for input" will need once shortcuts exist.
- **Engine start.** The engine (and `GeckoRuntime`) starts with the first session: 300 ms
  after editing starts, so typing is not blocked by the runtime's start, or at the first
  load. Launching the app does not start it.
- **Configuration changes.** `MainActivity` also handles `keyboard`, `keyboardHidden`,
  `navigation`, `uiMode` and `density`, so a hardware keyboard, a theme switch or a display
  size change never recreates the activity and its engine view.
- **Icons are hand-drawn `ImageVector`s** (`ui/icons/FetchIcons.kt`), to avoid a Material
  icons dependency or another third-party license.
- **Debug panel.** Shown from the menu in debug builds and the Dev channel. Render backend
  and tier override are kept in memory only; collapse strategy and URL pill side write the
  real settings through the existing `SettingsRepository` setters (no `:core:data` change).
  "Wide or landscape" is Expanded at 700 dp wide or in any landscape window, for comparing
  against ADR 0003's thresholds.
- **Test fakes live in `:core:engine`'s `testFixtures`.** `FakeBrowserEngine` and
  `FakeEngineSession` are shared by the engine's and the app's tests without shipping in
  the APK.
- **Device-only checks.** Robolectric cannot render GeckoView, so these need a device:
  Haze blur over the `TextureView` backend, switching the backend at runtime, the `Hide`
  strategy with the glass source attached (FET-7's note), pull-to-refresh at the top of
  scrollable and non-scrollable pages, and the vertical clipping sign above.
- **AI review recommended, not applied.** The PR touches engine navigation
  (`onLoadRequest`), which AGENTS.md lists for a cubic review; it needs the owner's
  approval.
- **Code review dispositions.** Fixed: the menu's desktop check and toggle after a fold
  (they followed the mode requested for the next page, not the page shown); the crash-loop
  guard now covers a page that crashed before any state was saved, a crashed page no longer
  offers Back, and "Desktop site" after a crash runs the pending recovery; no pull-to-refresh
  over the new tab page; the pill reads the host by hand instead of `java.net.URI`, so an
  address it cannot parse never shows its `user@` part, and long hosts elide from the start
  so the owning domain stays visible; the bar's keyboard flag resets when no soft keyboard
  came up. Declined: giving the engine view `imePadding`. GeckoView 162 forwards the IME
  inset to Gecko itself (`GeckoDisplay.windowInsetsChanged` → `onKeyboardHeight`), which
  shrinks the visual viewport and scrolls the focused field into view; resizing the view
  as well would subtract the keyboard twice. A device check of a form near the bottom of a
  page should confirm it.
