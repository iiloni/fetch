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
  ([ADR 0005](0005-release-pipeline-and-self-updater.md)). *Since revisited:* debug builds
  now compress their native libraries and dex (ADR 0005), so `devDebug` is about 210 MB;
  release APKs stay uncompressed.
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
  `host:port` `http://`, and percent-encodes spaces in a pasted `http(s)` URL. Dotted names
  are checked against the public suffix list (FET-30, below). No default search engine is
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
  *Superseded in December 2026 (FET-171): it goes by an earlier pass of the same files (`docs/ci.md`).*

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

## FET-14: Local data layer, v1 Room schema and Bookmarks/History sheets (#3)

- **Bookmarks are in v1.** The spec listed bookmarks with folders under "Later"; the brief
  asked for them now, so the spec gains a *Bookmarks and History* section and only nested
  folders and import/export stay later. Folders are one level of names (`folder_name` on
  each bookmark), not a folder table: enough for the sheet's filters and sections, and a
  later folder table can be filled from the distinct names in one migration.
- **Schema v2 holds every v1 table.** `bookmarks`, `history_entries`, `site_overrides`,
  `download_records` and `saved_tabs` arrive in one `Migration(1, 2)` whose SQL is frozen
  in `FetchMigrations` (copied from `2.json`, not derived from the entities), tested with
  Room's `MigrationTestHelper` against the exported schemas. Columns are snake_case like
  v1's `created_at`; Kotlin fields keep the brief's `…EpochMs` names.
- **History keeps one row per URL** (a unique index on `url`): a revisit moves
  `visited_at` to the latest visit and counts `visit_count` up, and a blank title keeps the
  known one. The sheet therefore lists each page once at its latest visit, which is what
  Firefox and Chrome show by default. A per-visit log would need another table.
- **Saved tabs use the tab manager's own string id** as their key, and `replaceAll` writes
  the whole strip in one transaction (list order becomes position, at most one active).
  Private tabs have no representation at all, so they cannot be written by mistake.
- **Site overrides are keyed by origin** (`siteOrigin(url)`: lowercase scheme and host,
  default port dropped). Setting desktop mode to `null` deletes the row, so an origin with
  no override has no row.
- **Download status is stored as its enum name**; an unknown name (from a newer build)
  reads as `Failed` so the list can still show and clear it.
- **Default search engine is Google.** The spec left it open; Google is the least
  surprising default for someone leaving Samsung Internet. Change `SearchEngines.Default`
  to switch it (DuckDuckGo would suit the privacy posture). An unknown stored id falls back
  to the default, and `setSearchEngine` only accepts catalog engines.
- **"Pin to New Tab Page" helper.** `ShortcutRepository` gained `pinnedUrls()` and
  `setPinned(title, url, pinned)`, which never duplicates a URL. Editing a pinned
  bookmark's address moves its pin; deleting a bookmark keeps its shortcut, since the page
  was pinned, not the bookmark. Adding a bookmark with the switch off never unpins a page
  pinned separately.
- **"Clear browsing data" offers two scopes.** *Browsing history*, or *All browsing data*:
  history, site settings, finished downloads and the engine's cookies, site data and cache.
  The engine part is a required `clearEngineData` callback on `BrowsingDataCleaner`, since
  only `:core:engine` may touch GeckoView: **FET-10 must wire it** to the engine when it
  opens the sheet. Open tabs and pinned shortcuts are never cleared.
- **The sheets are content, not presentation.** `BookmarksSheet` and `HistorySheet` take
  repositories (stateless `…Content` variants take lists and callbacks) and draw thick glass
  with the sheet radius; the host decides whether they sit in a modal bottom sheet, a side
  pane on the Expanded tier, or elsewhere. Their writes run in `NonCancellable` so closing
  the sheet right after a tap cannot drop a delete.
- **Library icons are local vector drawables** (`ic_library_*`, Material symbol paths),
  because the Material icons artifact is not a dependency; strings live in
  `strings_library.xml` to keep `strings.xml` free for parallel work. Material's
  `IconButton` lays out at 40 dp, so library icon buttons are sized to the full 48 dp.
- **Code review dispositions (all fixed).** The bookmark dialog now waits for both the
  bookmarks and the pinned URLs to load, so it can no longer start with the pin switch
  off and unpin a page when saved. If the bookmark being edited is deleted elsewhere, the
  dialog closes instead of turning into Add. `normalizeUrlInput` now only accepts a
  scheme at the start of the address. `siteOrigin` reads only the scheme and authority, so
  `_` hosts and unescaped query characters still have an origin. Sheet writes start
  undispatched and are not cancelled, and failures are logged instead of crashing the app.
  `BrowsingDataCleaner` attempts every store even when one fails. The History grouping's
  idea of "today" is refreshed whenever the entries change and when the app resumes. The
  entry subtitle comes from a string resource. A failed write gets no visible feedback
  yet; FET-10 can add a snackbar if it wants one.
- **Test note.** Robolectric's `@Config(qualifiers = "w411dp-h914dp")` made Compose never
  go idle once an `AlertDialog` with text fields opened, so the UI tests keep the default
  screen and scroll lazy lists to their nodes instead.

## FET-8: GeckoView adapter, floating pill, scroll collapse and tier preview (#4)

- **Search follows the setting.** Typed text that is not an address goes to the search
  engine chosen in settings (`BrowserSettings.searchEngine`, Google by default since FET-14),
  and the pill shows that engine's results pages as their query. An earlier draft of this
  PR defaulted to DuckDuckGo before the setting existed; it now has no default of its own.
- **Live blur is honored.** FET-14's `preferLiveBlur` setting turns the bar's blur off
  everywhere; otherwise blur follows the render backend (and Fetch's own new tab page).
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
  so fixed-position page footers sit above the pill. **Checked since** (FET-60): GeckoView lays
  the page out above the whole toolbar and takes the part *out of view* as a negative clipping
  (`verticalClipping`). The visible height passed before counted the bar twice, putting footers
  far above it, and made the engine refuse pull-to-refresh on every page.
- **The keyboard.** GeckoView resizes the page for the keyboard itself, so the engine view
  gets no `imePadding` (*wrong, as FET-161 found:* it only tells the page, and at most one page; ADR 0001). The bar rides above its own keyboard while editing, and hides while
  the page's keyboard (a form field) is open and while a page is fullscreen.
- **Editing uses thick glass.** The editing pill shows muted placeholder text, which the
  glass legibility contract (FET-7) only allows over a page on thick glass.
- **Tab count and the tab strip.** The Compact pill shows "1" with a reject haptic on tap
  until the tab switcher exists. The Expanded row hides the count, because its strip
  preview already shows the tab, and the strip's `+` starts editing the address.
- **Desktop mode.** The tier sets desktop or mobile for the next navigation, never
  reloading (ADR 0003); `EngineSessionState.desktopMode` is the mode the page on screen was
  loaded in, so the menu's check and toggle always act on what the user sees. The menu's
  "Desktop site" overrides the tier for the rest of the session and reloads. Remembering
  it per site (`SiteOverrideRepository`, which FET-14 landed while this PR was open) is
  left for the next epic.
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
  so the owning domain stays visible (*refined by FET-27:* a long host now reads from its
  start and loses its middle, keeping its site, roughly the registrable domain, whole:
  `en.…wikipedia.org`, `paypal.co…evil.test`); the bar's keyboard flag resets when no soft keyboard
  came up. Declined: giving the engine view `imePadding`. GeckoView 162 forwards the IME
  inset to Gecko itself (`GeckoDisplay.windowInsetsChanged` → `onKeyboardHeight`), which
  shrinks the visual viewport and scrolls the focused field into view; resizing the view
  as well would subtract the keyboard twice. A device check of a form near the bottom of a
  page should confirm it. (*It did not, in FET-161:* GeckoView expects the app to make the view shorter, and
  adds the keyboard's height back for the page's layout. Without that, the field stayed behind the
  keyboard. See ADR 0001.)

## FET-15: Tracking Protection and first-launch uBlock Origin AMO installer (#5)

- **The pin governs the install, not AMO's current release.** The brief asked to install
  AMO's `current_version` verified against the hash AMO reports; the spec (locked) and
  ADR 0004 say the download is verified against a SHA-256 *pinned in the source*, and that
  updates follow the pin. Fetch installs `UBlockOrigin.Pinned` (1.77.4, AMO file 5316374,
  hash copied from AMO's v5 API on 2026-12-20) and checks the download against that hash.
  AMO's v5 API is still read, parsed (`version`, `file.url`, `file.hash`) and host-checked:
  once a day, to report a newer release as `Installed.newerOnAmo` (a prompt to move the
  pin). Following AMO instead is implemented and tested (`UpdatePolicy.FollowAmo`); to switch,
  pass it in `GeckoBrowserEngine` and update ADR 0004 and the spec.
- **The install starts with the runtime, not at launch.** ADR 0001 keeps launch from
  starting GeckoView, so `UBlockOriginInstaller` runs when the first session starts the
  runtime. The first page of a first launch may load before uBlock Origin is ready; Tracking
  Protection covers it, as ADR 0004 accepts.
- **Silent install, strict prompts.** `GeckoExtensionHost` is the controller's prompt
  delegate. It grants permissions and private browsing only to `uBlock0@raymondhill.net`
  and only while an install Fetch started is running; every other install or update prompt
  is denied. Optional-permission prompts are allowed for uBlock Origin only. The data
  collection grant is always refused. GeckoView also verifies Mozilla's signature.
- **Failure handling.** No connection, timeouts and AMO 5xx/429 are `OfflineRetry`; other
  statuses, malformed metadata, a URL outside `https://addons.mozilla.org`, a hash mismatch
  and a refused install are `Failed`. A failed *upgrade* keeps the older copy as
  `Installed`. There is no connectivity listener (it would need `ACCESS_NETWORK_STATE` in
  the manifest, which FET-9 owns): the banner's Retry and the next launch retry.
  `checkForUpdates()` is ready for FET-10 to call on resume.
- **Downloads.** `HttpURLConnection` with 15 s/30 s timeouts, no redirects followed (AMO
  serves files directly, and a redirect could leave the allowlisted host), a 64 MB cap,
  into `cacheDir/extensions/`, deleted after the install or on any failure, with leftovers
  of an interrupted run cleared first. The User-Agent is a generic `Fetch (Android)`.
- **Tracking Protection is live.** `GeckoBrowserEngine.setTrackingProtection` writes the
  level's whole configuration (`GeckoContentBlocking.applyTo`) to the running runtime's
  `ContentBlocking.Settings`; before the runtime starts it is remembered and the runtime
  starts with it, and a change that races the start is applied right after.
  `AppContainer` follows `BrowserSettings.trackingProtectionLevel` from the engine's
  creation, so a stored Strict reaches the engine moments after DataStore is read.
- **The banner.** Thick glass on the card shape, shown only for `OfflineRetry` and
  `Failed`. Retry stays on screen as "Retrying…" while the retry runs, so a quick second
  failure does not flash it away and back; dismissing hides that problem for the life of
  the screen, and a different problem shows again. The status card for Settings sits on
  the secondary surface. Neither is mounted yet: `BrowserScreen` belongs to FET-9, so FET-10
  or FET-18 places them. Strings are in `strings_extensions.xml`.
- **New test dependency.** `org.json:json` 20250517 for `:core:engine`'s JVM tests, because
  android.jar only stubs `org.json`. It is not packaged.
- **Code review dispositions.** Fixed: a retry that failed again within one frame (offline)
  could leave the banner on a disabled "Retrying…", so `OfflineRetry` and `Failed` now carry
  the run's `attempt` and every failure is a new value; under the pin, AMO's update check
  now runs after the install instead of delaying it by up to a timeout; a non-forced
  `checkForUpdates()` that is not due does nothing in any state, and also waits a day after
  this process's last run, so a failed install is never downloaded again on every resume;
  a background update check keeps a working install `Installed` (no `Checking`, and a
  transient `list()` failure does not report a failure); the banner's text follows the
  current problem, a busy AMO is not called "waiting for a connection", and the body is one
  format string. Declined: blocking the first session until DataStore has read a stored
  Strict level. The window is the first DataStore read (milliseconds), the live update
  closes it, and holding the runtime's start on DataStore would couple the engine to it.

## FET-9: Multi-tab engine lifecycle, private browsing and external App Links (#6)

- **Sessions open lazily.** A tab is a `TabModel` whether or not it has an engine session.
  A new tab opens its session on the address bar's first use (as in FET-8); a restored tab
  only when it is shown, so restoring a long strip starts one session, not one per tab.
  Background sessions stay open once created; GeckoView deactivates a session whose view
  releases it. **Deferred:** closing background sessions under memory pressure
  (`onTrimMemory`, keeping their saved state for a lazy reopen), as Firefox does.
- **Saving regular tabs.** Changes to the strip's shape (open, close, reorder, the active
  tab) rewrite every saved tab with `replaceAll`; a change inside one tab (navigation,
  title, a new engine state from `EngineSession.savedStateVersion`, a picture) saves only
  that tab. Saves gather for 1 s, and `MainActivity.onStop` saves at once, since Android
  may end the process from there. A tab that never opened its session keeps the state it
  was saved with. Private tabs have no saved form at all (`toSaved` refuses one), and the
  engine returns no state for a private session either.
- **Restore at launch.** The active saved tab opens its session and restores its engine
  state; if the state cannot be read, its address loads instead. A link another app sends
  while the saved tabs are being read becomes a tab after them and keeps the screen. The
  new tab page waits until the saved tabs are back, so a restored page never flashes it.
- **History comes from Gecko's `HistoryDelegate.onVisited`**: top-level web pages only,
  never redirect sources or error pages, titles written as they arrive. Private sessions
  get no history delegate at all, and the controller ignores visits from private tabs too.
- **Thumbnails.** Taken 600 ms after a page stops loading (so it has painted) while it is
  on screen, before switching away, and when the app goes to the background; scaled to
  480 px wide and kept as WebP in `cacheDir/tab_thumbnails` for regular tabs (deleted with
  the tab, orphans pruned at launch), in memory only for private tabs. Nothing displays
  them yet: FET-11's switcher reads `TabThumbnailStore`.
- **Closing tabs.** The tab in the closed one's place becomes active, else the one before.
  Closing the last regular tab leaves a new tab page; closing the last private tab, or
  "Close private tabs", ends private browsing and returns to the regular set's active tab.
  Gecko discards the private context's cookies, storage and cache when its last private
  session closes, so Fetch does not clear anything itself.
- **`target="_blank"` links now open a new tab** beside their opener (after tabs it
  already opened), in the same mode, replacing FET-8's open-in-the-same-tab. Fetch loads
  the new tab itself, so the page gets no `window.opener` (as `noopener`); pop-ups without
  a gesture stay refused.
- **Back across tabs (spec updated, marked default).** Back from a tab's first page closes
  it and returns to the tab whose link opened it, or, for a tab another app sent, closes it
  and leaves Fetch for that app in the same press (`moveTaskToBack`), as Chrome does. The
  spec listed "closes a tab opened by another app, then leaves the app" as steps; one press
  that returns to the sending app seemed the intent. Change `TabBack` handling in
  `BrowserScreen` to split them.
- **App Links.** Only links the user follows (a gesture, not a navigation Fetch started)
  may leave Fetch, so typed addresses, restored tabs and links from other apps never bounce
  back out. A web link leaves only for an app whose domain claim Android honors
  (`DomainVerificationManager`: verified, or chosen by the user, with link handling on),
  excluding browsers and Fetch, and never while following links within the site already
  open (same host, ignoring `www.`), as other browsers do. Every handoff intent carries
  `FLAG_ACTIVITY_REQUIRE_NON_BROWSER`, so it can never reopen Fetch or another browser;
  `intent:` links lose their component, flags (URI grants) and clip data, gain the
  browsable category (selector too), and are refused when aimed at Fetch or at `file:` or
  `content:` data. Other schemes are started without looking them up first (no
  `QUERY_ALL_PACKAGES`; `:core:engine`'s manifest only queries web-link handlers). When no
  app takes a link, a web link or an `intent:` link's `browser_fallback_url` loads in the
  tab; otherwise a toast says no app can open it. Only the active tab may send the user to
  an app. Subframes never hand off.
- **Private tabs ask first** ("Open in another app?" with Open / Stay here) before any
  handoff, since the app sees the link outside private browsing; staying loads a web link
  in the tab. Firefox asks the same way. Remove the dialog in `BrowserScreen` to hand off
  directly.
- **Interim Compact tab list.** The brief kept the switcher for FET-11, but without one a
  phone could not switch tabs, so the tab count opens `TabListMenu`: the set's tabs (tap to
  show, close each), a new tab, and the way to the other set. FET-11 replaces it. The
  Expanded strip now lists the set's tabs (scrolled to the active one) and its `+` opens a
  new tab; there is no close control on chips yet.
- **Private mode is marked** by a filled Royal Iris count badge in the pill, a private
  badge at the start of the Expanded strip, and a private new tab page on the private
  surface. The pill itself keeps its usual glass.
- **`MainActivity` is `singleTask`** and takes `http`/`https` `ACTION_VIEW` links (also what
  makes Fetch eligible as the default browser). The activity is exported, so the address is
  checked again in code: only web addresses open, and a replayed launch from recents or a
  recreated activity does not reopen its link.
- **`GeckoBrowserEngine` changed in one place** (passing `AndroidExternalApps` to
  `createSession`), to stay clear of FET-15's runtime and extension work.
- **Tests.** `:core:engine` gained Robolectric for intent parsing and package manager
  lookups (`AndroidExternalAppsTest`, `LoadDecisionTest`). Controller tests use an unconfined
  test dispatcher to match `Dispatchers.Main.immediate`, and advance virtual time
  explicitly, because `advanceUntilIdle` ignores the background scope's delayed saves.
- **AI review recommended, not applied.** The PR touches engine navigation and App Link
  handoff, which AGENTS.md lists for a cubic review; it needs the owner's approval.
- **Device-only checks.** Robolectric cannot run GeckoView, so these need a device: session
  state round trip across a real process death, `capturePixels` thumbnails (and that
  switching tabs right after a load still captures), an App Link to an installed app
  (YouTube, Maps) and a Chrome-installed PWA, `intent:` links with a fallback, a `mailto:`
  link with and without a mail app, and that closing the last private tab clears its
  cookies.
- **`/code-review` findings and dispositions.** Fixed: a failed read of the saved tabs at
  launch no longer lets the next save replace them with a blank tab or delete their
  pictures (that run only upserts); a tab a background page opens with `target=_blank`
  loads when first shown instead of running unseen; a reload (`lastVisitedURL` equal to the
  URL) is not a new visit; and cleaning pictures at launch leaves a kept tab's picture that
  is still being written. Kept as is: showing a restored tab again records one visit at that
  time, since the user is looking at the page again, and history is one row per URL, so
  nothing is duplicated.
- **Merged with FET-15.** The session now uses the package's shared `GeckoResult.await`, and
  the controller runs in `AppContainer`'s app scope.

## FET-13: Auto desktop/mobile sites with per-site overrides (#7)

- **Overrides are per origin, not per tab.** The menu's Desktop site writes the active page's
  `siteOrigin` to `SiteOverrideRepository`, so every tab on that site, now and after a
  restart, gets the choice. The earlier per-tab map is gone.
- **Choosing the tier's own mode removes the override** rather than pinning it, so a site
  returns to following the tier with the same toggle and there is no separate reset action.
  The cost: an override made in the other tier (say, mobile while unfolded) is lost if the
  user toggles the site to its current tier's mode and back. A pinned state with a reset
  action can replace this once Site settings exist.
- **Private tabs read regular overrides but write only to memory.** Their own choices sit in a
  map that empties when the last private tab closes; a private choice that equals what the
  tab would get anyway (stored override, else tier) removes the private entry.
- **A link to a site with another mode never reloads.** Typed addresses, new tabs, restored
  tabs and App Link fallbacks are put in their site's mode before loading. A link, redirect
  or history step into another site starts in the previous site's mode, because the
  controller only learns the address from the page state: that page keeps its layout, and
  the site's mode applies from its next navigation. A first version reloaded such pages once
  after loading; `/code-review` showed that repeats form posts and one-time addresses (an
  OAuth callback) and loops on sites whose mobile and desktop hosts redirect to each other,
  so it was removed. Getting the first page right needs a hook in
  `GeckoEngineSession.onLoadRequest` that sets the mode before a top-level load;
  `:core:engine` was off limits for this change (FET-16 runs in parallel), so it is a
  follow-up.
- **The menu's choice follows its own reload's redirect.** When the reload the toggle starts
  lands on another origin (`m.` redirecting to `www.`), the same choice is remembered for
  that origin, which is what the user asked for. Only the first change of origin during
  that reload counts, and any load the app starts ends it.
- **Folding never reloads.** A tier change re-points every tab's next navigation; sites with
  overrides keep theirs.
- **Overrides are kept in memory** from `overrides()`, so resolving a navigation never waits
  on Room, and a change shows at once while Room catches up; a failed write is dropped and
  logged, and the tabs go back to the tier from their next page. Restoring tabs waits up to
  two seconds for the first read, so restored pages open in their site's mode; a page opened
  before the first read (a link from another app at a cold start) whose site has an override
  reloads in it once the read arrives, early in its first load. Clearing overrides elsewhere
  (History's clear data) applies to each tab's next navigation.
- **The menu row is unchanged.** `BrowserController.desktopSite` (`DesktopSiteState`:
  origin, effective mode, whether it is overridden) is ready for a subtitle, but
  `BrowserScreen` builds the menu and FET-11 is rewriting it, so the row keeps showing the
  page's current mode with a check until after that lands.
- **`/code-review` findings and dispositions.** All five fixed: the cross-site reload loop on
  `m.`/`www.` hosts and the repeated POST or one-time address (the reload is gone, above); a
  page opened before the overrides were read now reloads in its site's mode; a failed write
  now points tabs back at the tier; and this entry's PR number was filled in.

## FET-16: Autofill, passkeys, and page prompt and permission dialogs (#8)

- **Autofill needs no delegate of Fetch's.** GeckoView 162's `GeckoView.setSession` installs
  its own `AndroidAutofillDelegate` (virtual structure with the site's domain, and
  `notifyViewEntered`/`Exited`/`ValueChanged`, `commit` and `cancel`) whenever the view's
  autofill is enabled, and removes it in `releaseSession`. Writing a parallel delegate would
  only duplicate it, so `GeckoEngineSession` never sets `autofillDelegate`, and
  `FetchGeckoView` sets `importantForAutofill = YES` and `autofillEnabled = true` explicitly
  so a later change cannot drop it silently. Autofill stays on in private tabs: filling is
  what the user expects there, and saving is the password manager's own offer.
- **Passkeys.** On Android 14+ GeckoView answers WebAuthn through `CredentialManager` with
  `setOrigin`, which throws without `CREDENTIAL_MANAGER_SET_ORIGIN`; the app manifest now
  declares it. Its fallback (older Android, security keys) is Google Play services' FIDO2
  client, whose `PendingIntent` GeckoView hands to `GeckoRuntime.ActivityDelegate`; without
  a delegate it failed with "No delegate attached". `GeckoBrowserEngine` now sets one
  (`ActivityForwarder`) that starts it through the visible activity
  (`ActivityResultEngineLauncher`, `StartIntentSenderForResult`) and fails at once when no
  activity is set, so the page's call rejects instead of hanging. The result data is passed
  whatever the result code, since FIDO reports its errors inside it. GeckoView's Credential
  Manager calls use the application context, which Fetch cannot change.
- **Bitwarden setup** is a user note ([passwords-and-passkeys.md](passwords-and-passkeys.md),
  linked from the README and spec): Android's service choice, Bitwarden's Privileged apps
  entry per channel, and how to read the signing certificate's SHA-256 with `apksigner` or
  `keytool`. The exact Bitwarden menu path is from its current releases; check it on device.
- **One request model for prompts and permissions.** `EngineRequest` answers once (first
  answer wins, later ones are ignored) and every request can be dismissed;
  `EngineRequestQueue` shows the oldest and `dismissAll` answers the rest. Requests carry their
  answers as callbacks, so `FakeEngineSession` builds them the same way the Gecko delegates
  do. Gecko's own `onPromptDismiss` (the page navigated away) dismisses the request, and
  closing a session or losing its content process dismisses both queues. Prompts show
  before permissions, one at a time, and only for the session on screen; a background tab's
  requests wait for it.
- **Beyond the brief's list.** `Resubmit` (resending a form on reload) was added since
  GeckoView's default refuses it silently. Folder uploads, colors, dates, login save/select,
  sharing and identity credential prompts keep GeckoView's default (dismissed); pages fall
  back to their own controls.
- **Permission policy (spec updated, marked default).** Allow answers `VALUE_ALLOW`, which
  Gecko stores for good in a regular tab; in a private tab GeckoView keeps it only for the
  private session, in memory (Fetch never calls `setPrivateBrowsingPermanentPermission`).
  Deny and dismissal answer `VALUE_PROMPT`, so nothing is remembered against a site until
  Fetch has site settings to undo it. Silent autoplay is allowed and audible autoplay waits
  for the user, both without a dialog (Firefox's default). Web notifications and WebXR are
  refused without asking or remembering, since v1 has no notification delegate. Camera and
  microphone grants are per call (GeckoView does not store them); screen sharing, or a
  request where no camera or microphone matches what was asked, is refused rather than half
  granted. Change `contentPermissionPolicy` to adjust any of these.
- **Android runtime permissions.** Camera, microphone and location are declared (with
  optional `uses-feature`s, so no device is excluded) and asked when GeckoView needs them;
  already-held ones are granted without UI. GeckoView asks for location after the site is
  allowed, but for camera and microphone before the site dialog, from its most recently
  active window (`GeckoViewPermissionProcessParent`), which need not be the tab on screen.
  So Android permission requests go to one queue the engine shares across sessions, and
  every session's `permissionRequest` shows them first. Precise location is asked together
  with approximate, as Android 12+ requires, and approximate counts as granted: GeckoView
  picks an enabled provider it may use (`getBestProvider`), and a refusal would make it store
  the site's geolocation denial for good (`EXPIRE_NEVER`). An outright refusal in Android's
  dialog still does that; only future site settings can clear it.
- **Dialogs.** Compose `Dialog` windows on `fetchGlassThick` (in its own window the glass
  has no page to blur, so it draws its tint), 48 dp actions at the bottom, Royal Iris
  primary actions and a destructive Leave. Headings name the host from the session's URL
  ("example.com says"), and HTTP sign-in names the host from the engine and never shows the
  server's realm text, which could imitate another site's sign-in. Sign-in fields carry
  Autofill content types, so the password manager can fill them. The brief's
  `EnginePromptHost` is mounted from `MainActivity` in a `Box` over `BrowserScreen`, which is
  untouched, as are `BrowserController` and `:core:data`.
- **File chooser.** `OpenDocument` or `OpenMultipleDocuments` with the input's types;
  `accept` extensions (`.pdf`) are mapped through `MimeTypeMap`, unknown ones dropped, and an
  empty list becomes any type. `capture` is recorded (`prefersCapture`) but the picker is
  always the document picker for now. GeckoView reads the chosen `content://` documents
  itself.
- **Tests.** Gecko prompts are built in a test file in GeckoView's package (package-private
  constructors and a protected observer type) and record how they were answered, so the
  mapping is tested without a runtime. App tests cover each dialog, ordering, session
  switching, the document picker intent, the runtime permission request and the activity
  launcher's handover across recreation.
- **Device-only checks.** Bitwarden filling a login form and the HTTP sign-in dialog; a
  passkey registration and sign-in through Credential Manager (with Fetch as a privileged
  app) and through a security key (the Play services path); a file upload from the picker;
  camera and microphone on a video call site; location with precise and approximate choices.
- **`/code-review` findings and dispositions.** All seven fixed:
  - The cross-site cookie dialog named the embedded site twice, because Gecko fills both
    `uri` and `thirdPartyOrigin` with it. It now names the page on screen.
  - Approximate location now counts as granted (above).
  - Camera and microphone Android requests no longer wait in a background tab's queue
    (above). The spec and manifest comments now state the real order.
  - `MainActivity.onDestroy` used to clear any launcher. It now releases only its own
    (`BrowserEngine.releaseActivityLauncher`).
  - `dismissAll` now also answers requests Gecko adds while it runs. A closed session's queues
    refuse late requests at once (`EngineRequestQueue.close`).
  - A document picker or Android dialog result answers only the request that opened it.
  - Gecko's `onPromptUpdate` (a `<select>` whose options changed) now replaces the dialog in
    place, answering through the updated prompt.

## FET-11: Bottom-anchored two-column tab switcher and clean new tab page

- **The switcher is a full-screen layer, not a sheet.** It covers the page on the set's own
  background (regular or private surface), with the cards in a two-column grid laid
  against the bottom (`Arrangement.Bottom`): a short set sits right above the dock, under
  the thumb, and a long one opens scrolled to the active tab. The dock is thick glass over
  the cards, which blur through it (the switcher has its own Haze source, so it blurs on
  every engine backend unless Live blur is off). On wide windows the grid stops at 720 dp
  and the dock at 560 dp; the Expanded tier has no tab count, so it only shows there if the
  window widens while it is open.
- **The toggle only changes what is listed.** Tabs / Private switches the grid without
  changing the tab on screen; picking a tab or pressing `+` does, in the set showing. Done
  and Back return to the page as it was. "Close all private tabs" is a row in the dock,
  shown only while the private set is listed and not empty.
- **Undo keeps the closed tab open, hidden.** A regular tab closed in the switcher leaves
  the grid at once, but the controller closes it only when the undo bar goes (4 s),
  another tab closes, a tab is picked or opened (after the pick, so the closed tab's
  neighbor is never opened unseen and closing the last tab leaves no extra blank one), the
  switcher leaves, or the app stops (so a tab closed just before the process ends never
  comes back at the next launch). Bringing it back is
  then exact (history, scroll, form contents) without any controller change; the cost is
  that its session lives up to 4 s longer. A private tab closes at once and never comes
  back. Undo ends with the switcher; a toast-style undo after leaving was judged not worth
  keeping a hidden tab alive behind the page.
- **Hero motion.** The switcher grows from the bottom center (where the pill is) on
  `motion.hero()` and settles back on `motion.sheet()`; cards move on `animateItem`
  springs, and a swiped card settles on `pane()`. Haptics: `sheetOpen` once the switcher
  has settled open, `pillSnap` as a swipe crosses the close threshold, `tabSwitch` on
  picking a tab or flipping the toggle, `confirm` on undo and "Close all private tabs".
- **Cards.** Title row (with a 48 dp close button) over the picture, cropped from the top;
  without a picture, a warm stand-in with the host's initial and the host. The active card
  has a 2.5 dp Royal Iris ring, or the private accent in the private set. The picture is
  read again whenever `TabThumbnailStore.changes` moves.
- **The private new tab page shows no shortcuts.** Shortcuts belong to regular browsing;
  showing them in a private tab would invite edits (written to disk) from private mode,
  and Firefox and Chrome show none there either. The page never reads the repository in
  private mode.
- **Editing a shortcut re-pins it at the end.** *No longer so: `ShortcutRepository` has `update` and
  `reorder`, an edit keeps its place and shortcuts are dragged into order.* It had no update or
  reorder, and `:core:data` was out of bounds for this change, so an edit pins the new
  shortcut, then unpins the old one (a failed write never loses it). Reordering by
  long-press (spec) is deferred until the repository can move a shortcut. Adding an address
  that is already pinned does nothing (`setPinned`). The spec now also names the `+` tile
  and the private page without shortcuts.
- **Shortcut addresses are resolved like the address bar** (`AddressResolver` with the
  search engine setting): `example.com` pins `https://example.com`, words pin a search,
  and anything that is not a web address is refused with an inline error.
- **Shortcuts stay tappable while the address bar edits.** A new tab opens with the bar
  editing, and the editing scrim used to swallow the first tap. On the new tab page the
  scrim is gone and the page's own background tap ends editing; over a web page the scrim
  is unchanged.
- **Wiring without `MainActivity`.** `MainActivity` was out of bounds, so
  `BrowserScreen`'s new `shortcuts` parameter defaults to the app container's repository,
  and the switcher reads pictures through `BrowserController.tabThumbnails` (the store the
  controller already owns). Pass `shortcuts` from `MainActivity` when it is next touched.
- **Pre-release builds keep their name on the new tab page** (channel and engine version,
  in a caption under the wordmark); stable shows only the wordmark.
- **Robolectric quirk.** With window qualifiers (`w411dp-h914dp`), a dialog holding text
  fields never lets Compose go idle under Robolectric, so `NewTabPageTest` runs without
  them, as the Bookmarks tests do.

## FET-17: Downloads, fullscreen video and picture-in-picture (#10)

- **Downloads are confirmed first.** A page can start a download without a tap, so a glass
  "Download file?" dialog (file name, host, size; Download or Cancel) comes before anything
  reaches the Downloads folder, then a short toast says it started. Only the tab on screen may
  ask; at most three requests wait at once and the same address is not queued twice. A
  response Gecko marks `skipConfirmation` (the PDF viewer's own save button) starts at once.
  The brief allowed either a dialog or enqueue-and-toast; to download without asking, call
  `FetchDownloadManager.confirm` from `request` ([spec](../spec.md#engine-and-privacy)).
- **`DownloadManager` fetches the file again, without cookies.** GeckoView has no API to read
  its cookie jar, so the handoff sends only the tab's `User-Agent` and, from a regular tab,
  the page's origin as `Referer` (never an `https` page's to an `http` address). A download
  behind a sign-in may therefore fail. Gecko's own copy of the body (`WebResponse.body`) is
  closed at once. Streaming that body into MediaStore ourselves would fix signed-in and
  `blob:`/`data:` downloads, but means leaving `DownloadManager` (the spec's choice) and
  writing our own progress notification; `blob:` and `data:` downloads show "Fetch can't
  save this kind of download yet" for now.
- **Private downloads.** Fetch writes nothing about them: no Room record, no `Referer`
  (`DownloadManager` keeps request headers in its own database), and the list entry lives in
  memory until the last private tab closes. The file itself lands in the public Downloads
  folder like any download, and the system's download list knows its address; the dialog
  says so for a private tab. Nothing Fetch can do with `DownloadManager` avoids that.
- **Status by asking, not by broadcast.** `DownloadManager` answers queries at any time, so
  the list refreshes on launch, when the sheet opens and every second while it stays open,
  instead of registering an exported receiver for `ACTION_DOWNLOAD_COMPLETE` (which would
  also miss completions while the process is dead). A download the system no longer knows
  (cancelled from its notification or the Files app) shows as Cancelled.
- **Removing keeps the file.** Removing a finished download only forgets the entry; the file
  is the user's, and `DownloadManager.remove` would delete it. Cancelling an unfinished one
  removes it from the system, which deletes the partial file. Completed files open through
  `DownloadManager.getUriForDownloadedFile` (a grantable `content://` address), so no
  `FileProvider` was needed.
- **File names.** The engine takes `filename*` (RFC 5987), then `filename`, then the URL's
  last segment; the app drops folders, control and reserved characters and leading or
  trailing dots, adds an extension for the type when there is none, and caps names at 200
  bytes so the system's " (1)" still fits.
- **Picture-in-picture only for fullscreen playback.** GeckoView reports whether media is
  video only when it goes fullscreen, and a whole page shrunk to a thumbnail is not useful,
  so auto-enter is on only while the page is fullscreen and playing. `BrowserScreen` took a
  `pictureInPicture` parameter that hides the bar, in case the page leaves fullscreen inside
  the small window. Closing the window (the activity is stopped when it leaves
  picture-in-picture) pauses the media; expanding it keeps playing.
- **Media controls follow the tab that plays.** `MediaPlaybackTracker` keeps the controls on
  a tab the user switched away from while its media is active, and hands them to another
  tab only when that one starts playing or the first one's media ends. A private tab's media
  shows "Playing in a private tab" with no metadata on the lock screen. Fetch requests audio
  focus while playing and pauses on a real loss (a call, another player), without resuming
  by itself; ducking is left to the system.
- **No foreground service yet.** The media notification is posted without one, which works
  for the lock screen and the system's media controls (media-session notifications are
  exempt from `POST_NOTIFICATIONS`), but Android may still end the process during long
  background audio. A `mediaPlayback` foreground service is the follow-up if that shows up
  on device (since FET-74 there is one: Android froze Fetch within seconds of another app coming up). A notification left by an ended process clears itself on its next tap.
- **Fullscreen** was already immersive with Back leaving it (FET-8); this PR leaves it as is.
- **`/code-review` findings and dispositions.** Nine fixed, one kept:
  - The dialog showed the site's raw name while a sanitized one was saved (an `.apk` could
    be added by type). Requests are now sanitized when they arrive, so the dialog shows the
    exact name.
  - Invisible format characters (bidirectional overrides, zero-width marks) could disguise an
    extension; the sanitizer now drops every `Character.FORMAT` character.
  - Only the tab on screen may ask for a download, as with links for other apps, so a
    background page cannot put a dialog over another site.
  - Cancelling a download that finished since the last refresh would have deleted its file;
    cancel now asks the system first and keeps a finished file (shown as done). Cancel and
    remove take the refresh's lock, so a running refresh cannot write the old state back.
  - `blob:` and `data:` downloads are refused at once rather than after a confirmation.
  - Audio focus: a refused request pauses the page, a lost request is abandoned, and
    unplugging headphones (`ACTION_AUDIO_BECOMING_NOISY`) pauses it.
  - `DownloadPromptHost` takes a `modifier`.
  - Kept: the three waiting requests are shared across tabs rather than per tab. Now that only
    the visible tab can ask, one page filling the queue blocks only itself.
- **Device-only checks.** A download with and without a confirmation; a signed-in download
  (expected to fail, above); opening finished files; YouTube fullscreen into
  picture-in-picture by Home and by gesture, then closing and expanding the window; headset
  and Bluetooth play/pause; lock screen controls; a phone call pausing playback.

## FET-10: Pill gestures, the v1 overflow menu and Find in page

- **Sideways swipes are Compact only; swipe up works in both tiers.** Both work on the
  browsing pill and the collapsed mini-pill. The Expanded tier switches tabs in its strip,
  so its URL pill leaves sideways drags alone (the spec now says so), but it still opens the
  switcher on a swipe up, since it has no tab count. The detector sits before the pill's
  drag translation in the modifier chain, so the finger is measured on a still element, and
  an interrupted drag (the bar hiding mid-swipe) still springs the pill back. A swipe toward the start
  (left in a left-to-right layout) brings the next tab, as turning a page does; right-to-left
  layouts mirror it. Swiping does not wrap past the first or last tab.
- **Thresholds.** A drag is taken once past the touch slop and locks to the way it mostly
  went (a perfect diagonal counts as up, so an upward flick is never a tab swipe; a
  downward drag is left alone). Releasing commits at 72 dp sideways or 48 dp up, or on a
  flick of 900 dp/s that travelled at least 16 dp the same way. Toward a tab the pill follows
  the finger; past the last tab and upward it stretches on a rubber band capped at 28 dp.
  One haptic tick as a swipe crosses the commit point (`tabSwitch` sideways, `pillSnap`
  up), or at release for a flick that never crossed it; the switcher plays its own
  `sheetOpen` once it settles (FET-11), so swiping up does not play it twice. After a tab
  switch the new tab's pill springs in from the side the swipe came from. TalkBack gets
  "Next tab" and "Previous tab" as custom actions on the address (or the mini-pill), the
  elements it focuses; the tab count already opens the switcher.
- **Taps are never stolen.** The detector consumes moves only after the slop, so the address,
  tab count and menu buttons keep their taps, and a swipe that starts on one of them cancels
  its tap instead of firing it.
- **Find in page is not saved across process death.** Its highlights live in the engine
  session, which does not outlive the screen, so the bar's find state is plain `remember`
  and leaving the screen clears the search. A new page (a load starting, or the address
  changing other than by its fragment), switching tabs,
  Back, starting to edit the address and the close button all end it, and each clears the
  session that was searched, so highlights never linger in a background tab. Back goes:
  debug panel, menu, library sheet, tab switcher, editing, find, fullscreen, then page
  history.
- **Find runs as you type and keeps only the latest answer.** `PageFinder` numbers each
  request to GeckoView's `SessionFinder` and drops answers to older ones, so typing quickly
  or closing mid-search never shows stale counts. While a new query's answer is out,
  `EngineFindState.isSearching` is set: the previous counts stay on screen, muted, rather
  than flicker to 0/0, but previous / next wait and the count is not announced until the
  page answers. Matches are highlighted with a link
  outline, without dimming the page. The pill uses thick glass, like Editing, because its
  placeholder and the muted `0/0` need it (ADR 0002).
- **The menu.** A row of icon actions (forward, reload or stop, share, bookmark star) over
  the list: new tab, new private tab, Bookmarks, History, Find in page, Desktop site, close
  tab, close private tabs and the debug entry. Back left the menu: system back does it, and
  the spec's v1 list does not name it. The star toggles in place and the menu stays open,
  so the filled star confirms it; every other action closes the menu. The list scrolls
  when the window is too short. Desktop site is a switch whose second line says "Follows
  the screen size" or "Chosen for this site" (from `BrowserController.desktopSite`).
- **Downloads and Settings are hooks, not dead rows.** `BrowserScreen` takes
  `onOpenDownloads` and `onOpenSettings`; their rows appear only when passed. FET-17 merged
  while this was in review without mounting its `DownloadsSheet`, and this change kept to its
  brief (no `MainActivity` edits), so the Downloads row waits for a follow-up that mounts the
  sheet and passes `onOpenDownloads`; FET-18 does the same for Settings.
- **Bookmarking from a private tab is allowed.** It is an explicit save the user asks for,
  as in Firefox and Chrome; nothing is written without that tap. Sharing likewise.
- **Library wiring without `MainActivity`.** `BrowserScreen`'s new `library`
  (`LibraryRepositories`: bookmarks, history and the `BrowsingDataCleaner`) defaults to the
  app container's, like `shortcuts`. The banner reads `BrowserController.extensions`, so
  screen tests never touch the real engine. Opening a bookmark or history entry loads it in
  the current tab.
- **"Clear browsing data" clears the engine for real.** The cleaner needed the engine's
  cookies, storage and cache cleared, so `BrowserEngine.clearBrowsingData` calls GeckoView's
  `StorageController.clearData(ALL)`, which also clears site permissions (the spec's "site
  settings"). It starts the engine only when the user confirms the dialog.
- **The ad blocker banner** sits above the pill, at most 560 dp wide, and only while the
  chrome is at rest (Browsing or Collapsed, nothing open over the page, not in FET-17's
  picture-in-picture). A new `visible`
  parameter hides it otherwise, keeping it composed, so a dismissal or a running retry
  survives the menu opening.
- **Sheets** float at the bottom like the pill, 85% of the window tall and at most 640 dp
  wide, on the sheet spring, with `sheetOpen` on opening; a tap above the sheet or Back
  closes them.

## FET-12: Expanded single-row toolbar, inline tab strip and fold continuity (#12)

- **The tier rule got two edge cases tightened** ([ADR 0003](0003-responsive-tiers-and-ergonomics.md),
  `LayoutTierPolicy`). A window whose short side is at least 600 dp (`sw600dp`) is no longer
  held to the 1.7 aspect ratio, so a 16:9 desktop or freeform window (1920 × 1080, 1280 ×
  640) is Expanded; a large phone sideways (1100 × 514) is still Compact. A vertical fold now
  expands only a window at least 520 dp wide and 480 dp tall: before, it expanded any window it
  crossed, including the 496 dp larger side of an uneven split on the unfolded Fold and a
  750 × 410 window from a top/bottom split. One existing boundary test moved with it (1030 ×
  600 was Compact, now Expanded; 1030 × 599 stays Compact). No hysteresis was added: the
  ADR's revisit trigger still stands, and the cover-to-inner move reports the size before the
  fold, which only matters for the 520–599 dp inner screen at a large display size (a brief
  Compact frame). Change the constants in `LayoutTierPolicy` if a device shows the wrong tier.
- **Chips share the strip, then scroll.** Every chip has the same width: the strip's width
  shared out, between 120 and 240 dp, so three tabs on the Tab S8+ get roomy chips and from
  about six the strip scrolls. A fixed width also makes keeping the active tab in view exact
  arithmetic (`stripScrollTarget`): it scrolls only when the active chip is not wholly in view,
  leaving 32 dp of its neighbor showing, jumps there when the strip appears (after editing, a
  fold) and slides on the pane spring otherwise. Content-sized chips were the alternative;
  they make the strip ragged and the scroll target a guess.
- **Close controls follow Chrome's tablet strip.** Each chip has a close control while chips
  are at least 168 dp wide, and the active chip always does, so a crowded strip is not a row of
  small × targets beside titles cut to a letter. Every chip, with or without one, offers a
  "Close …" accessibility action. Closing from the strip has no undo, unlike the switcher; an
  undo bar over the bottom row was judged not worth it while the switcher has one. Make
  `CLOSE_ON_EVERY_CHIP_FROM` 0 to show the control on every chip, as Samsung Internet does.
- **Monograms, not favicons.** A chip shows its host's initial in a small disc: neutral glass
  for background tabs, the accent (private accent in the private set) for the active one, which
  with the raised chip is the active-tab highlight. The engine adapter has no favicon API yet;
  the disc is where one would go.
- **The private switch starts the strip.** A switch (the private glyph, filled private badge
  when on) moves between the sets, as the switcher's Tabs / Private toggle does; switching to an
  empty private set opens a private tab and starts editing, like the menu's "New private tab".
  The `+` at the strip's end opens a tab in the set showing.
  *Superseded by FET-27:* the strip has no switch; the sets switch in the tab switcher, which a
  swipe up on the strip also opens, and the URL pill narrowed to 25% of the row (240–320 dp).
- **Bar states in the Expanded tier** keep FET-8's shape: the strip steps aside while editing,
  finding in the page or collapsed, the editing and find pill grow from the URL pill's side up
  to 640 dp, and the collapse strategies place the mini-pill as in Compact (`Side` follows the
  URL pill's side). A tier change morphs the pill's width and place on the bar spring; the strip
  keeps its last width while it fades out rather than being squeezed. While editing or finding,
  a tier change asks for the keyboard again, since a fold can take it away.
- **The Expanded tier gets a "Show all tabs" accessibility action** on the URL pill (and
  mini-pill): it has no tab count, and swiping up is its only other way to the switcher.
- **The menu opens over the menu button.** `OverflowMenu` reads the pill's bounds
  (`BarAnchor`, state read only in the menu's layout, so the bar never recomposes for it) and
  lines its end up with the pill's end, just above it. On the Left side it used to sit against
  the window's left edge, away from the button at the pill's right end; in a Compact window
  wider than the 560 dp pill (a short landscape window) it sat against the right edge, past
  the centered pill. It follows the pill across a resize while open.
- **Downloads are wired as a library sheet.** `BrowserScreen`'s `onOpenDownloads` hook became
  a `downloads: FetchDownloadManager?` parameter, and `LibrarySheet` gained `Downloads`, so the
  Downloads sheet shares Bookmarks and History's presentation, Back and tap-outside dismissal,
  the ad blocker banner stepping aside, and survival across folds (`rememberSaveable`). The
  brief asked to wire the hook; owning the sheet in `MainActivity` instead would have left
  Back and the other layers unaware of it. `MainActivity` now also passes the container's
  shortcuts and library, as FET-11 asked of the next change to touch it. `onOpenSettings`
  stays a hook for Epic 5.
- **Configuration changes.** The manifest adds `colorMode` to `configChanges`: the Fold's two
  screens can differ in wide-gamut or HDR support, which would otherwise recreate the activity
  on a fold. Font scale, locale and layout direction still recreate it, which keeps the tabs
  and pages (FET-9) and lets resources reload the ordinary way. `MainActivityConfigurationTest`
  checks the manifest against fold, rotation, resize, keyboard and theme changes through
  Robolectric's `configurationChange`.
- **A crash on a fast first tap was fixed.** `BrowserController.openSession` looked up the tab it
  had just opened in the state read *before* opening it, so typing an address before saved
  tabs were back (no active tab yet) threw. It now looks the tab up afterwards, with a
  regression test.
- **Device-only checks.** Robolectric cannot fold a device or render GeckoView, so these need
  the Fold 7 and Tab S8+: the morph on a real fold and unfold (the activity moves between
  displays), the keyboard coming back while editing across a fold, the strip's scroll and
  close controls by touch, split-screen and pop-up windows crossing the tier thresholds, and the
  menu over the button on both sides.
- **Code review dispositions.** A `/code-review` of the PR found four issues, all fixed with
  tests that fail without the fix:
  - *The narrowest Expanded windows had no room for one chip* (important). A 520 dp book
    window left the strip 52 dp for chips, so the active chip's close control sat out of view.
    The URL pill now gives way so the strip always holds its two controls and one 120 dp chip
    (`tabStripMinWidth`, 224 dp): the pill is 252 dp there instead of 320 dp. A chip is also
    never wider than the strip, for the debug override's narrower rows.
  - *An open menu slid away with a leaving bar.* While the bar is off screen (the page's
    keyboard, fullscreen), it no longer anchors the menu, which keeps to the window's edge as
    before this change. On the Left side, the menu moves across to that edge at that moment.
    This is rare: the menu's scrim takes taps while it is open.
  - *A resize within a tier trailed the window.* The pill's width eased on the bar spring for
    every change, so narrowing an Expanded split-screen window let it cover the strip's end
    for the spring's length. Now only a tier change morphs it (`morphAcrossTiers`); within a
    tier it follows the window, in Compact too, as before this change.
  - *The stand-in chip shown before saved tabs are back had a close control that did nothing.*
    It now has none (`TabStripItem.closable`).

## FET-26: Shared-element switcher transition and detached dock controls

This updates FET-11's *Hero motion* and dock bullets.

- **The hero is a picture in flight, not the page.** Opening the switcher shrinks the tab's
  picture from the page's bounds (below the status bar) into its card's picture. Done or Back
  grows it back, and picking a tab grows that tab's card (`TabSwitcherTransition`). The
  movement uses `FetchMotion.zoom` both ways (see *Follow-through* below). It is a
  bounds-driven morph rather than `SharedTransitionLayout`: shared elements render through an
  overlay, and the page is a GeckoView `TextureView` or `SurfaceView`. So `EngineSurface` stays
  mounted under the switcher and never moves, and nothing reloads (`MultiTabScreenTest` checks
  that the surface stays the same node). On the way in, the hero covers the page exactly on
  the first frame, with the background behind it: a crossfade over the first twentieth showed a
  grey veil (the background through both) and then the page doubled as the hero began to move,
  which the owner saw as a flicker on a device. On the way out it stays opaque until it lies exactly on
  the page, and then the switcher goes. The switcher's background is behind the hero for the
  whole flight except its last moments, so the page never shows around it. The other cards and
  the dock fade in around it, and the dock rises.
- **A zoom, without overshoot.** The owner asked for the hero to land at its size rather than
  dip under it, and for the app to look as if it zooms out of the tab. Both directions first
  used their springs' settled form (`FetchSpring.settled()`: same speed, no overshoot), and
  then the zoom curve. The grid is
  scaled about the hero's card: at the start that card is as wide as the page, with its top at
  the page's top, so its neighbors lie mostly off screen. The scale eases geometrically back to
  1 as the card reaches its place, so the camera seems to pull back steadily. Cards are
  measured only at rest (not in flight), and the zoom is worked out from those positions, so it
  never feeds back on itself.
- **The hero moves with its card.** On a device, the first zoom showed the hero trailing its
  card: it was interpolated between the page and the zoomed card, so its top moved with the
  square of the progress while the card moved linearly. Now the hero is always the card's picture
  where the zoom has it, in width and position. Only its height changes, from the page's shape to
  the card's, and the picture is cropped from the top so it reads as the card revealing less of
  the page. The hero's own card (title, close button and frame) shows only over the last half of
  the way in and leaves in the first half of the way out. Zoomed in, it hung over the page as a
  large title and a pale panel while the page came back. `TabSwitcherHostTest` checks frame by
  frame that the hero keeps its place on the card. It also fixes an earlier test that passed
  without checking a single frame.
- **Follow-through.** On a device, both directions looked lazy at the end and then seemed to
  snap into place. There were two causes:
  - The critically damped springs did 84% of the distance in the first half of their time and
    crawled through the rest. Then they jumped the last 1% when they reached their visibility
    threshold.
  - On the way out, the hero faded into the page over the last tenth of the flight. Because
    the zoom is geometric, it was still about 8% smaller than the page then, so it showed
    doubled.

  Fixes:
  - Both directions use `FetchMotion.zoom`: a tween on `CubicBezier(0.4, 0, 0.4, 1)`, first
    400 ms, then 320 ms when the owner asked for it a little faster. It eases out of the start,
    is 64% of the way at half time and still moving in its last tenth. A reversal midway takes
    only its share of the time.
  - ADR 0002 now names it alongside `emphasized`. `emphasized` lands even more slowly than the
    springs, so it does not suit this zoom.
  - The hero stays opaque all the way out, and the background fades over the last 3%, where
    the hero is within a few pixels of the page.
- **The bar becomes the dock.** The owner asked for the URL pill to turn into the Tabs /
  Private toggle, as Catch's dock turns into a note's toolbar. As in Catch, it is one surface
  that changes size and what it shows, and the actions beside it grow in. How it works:
  - *One shell.* `BrowserScreen` passes its `BarAnchor` to the switcher. The switcher draws
    one glass shell (`DockShell`) from the pill's live bounds into the toggle's, on the zoom's
    progress.
  - *The pill's own face.* The bar records what its pill shows into a `GraphicsLayer`
    (`BarAnchor.face`), and the shell draws it, fading out over the first 35% of the way while
    the toggle's segments fade in. It is the bar's real drawing, load bar and private badge
    included, not a copy. While lent, the bar keeps drawing into a layer nothing shows, so a
    tab picked in the switcher already shows its address as the shell comes back.
  - *One pill on screen.* While the switcher is present the bar is lent (`BarAnchor.lent`)
    and draws nothing. Both sides read that while drawing, and the host sets it before the
    frame draws, so they trade places on the same frame with no gap and no doubled glass.
  - *Glass.* The shell crossfades from the pill's thin glass to the toggle's thick glass over
    the first half. The toggle stays thick because its counts are muted text over the cards.
  - *The rest of the dock.* New tab, Done and "Close all private tabs" fade and grow in from
    half size beside the narrowing shell.
  - *Fallbacks.* With the bar off screen (fullscreen, keyboard), the toggle rises from below
    the screen. Without a bar at all, the dock behaves as before.
  - *Layering.* The growth from the pill now scales the background and the cards rather than
    the whole switcher, so the dock never moves under the shell. Cards are measured inside
    that scale, so a card measured while the switcher grows is where it will rest.
- **The pill when there is no card to land on.** The hero flies only to a card the grid has
  laid out in full view, above the dock. That rules out the other set showing, a card
  scrolled away and a new tab opened from the switcher, whose card may not exist yet. Those
  cases use FET-11's growth from the pill. The choice is made once at the start of each
  transition, so a transition never switches between the two mid-flight. While leaving, the
  switcher ignores taps, so a late pick cannot change the tab under a hero already on its way.
- **A fresh picture on opening.** Opening the switcher takes a picture of the tab on screen
  (`BrowserController.refreshActiveThumbnail`), since the one taken when the page settled may
  predate a scroll. The opening does not wait for it: the hero shows the last picture, and the
  new one replaces it when it arrives. Waiting for a GPU readback before every opening was judged
  worse than starting from a slightly older picture, which shows only if the page moved since.
- **Detached dock.** The row is the Tabs / Private toggle, then New tab, then Done, as the
  owner asked after trying the first layout (New tab, toggle, Done).
  - The toggle and Done are thick glass.
  - New tab is a floating action button: a 56 dp square in the set's accent, with no glass or
    outline.
  - Both buttons are at the pill's height, with corners concentric to it.
  - Done is a caret down labelled "Done", which reads as putting the switcher away. A cross
    next to every card's close button would read as closing a tab.
  - "Close all private tabs" is its own glass pill above the row.
  - The dock stops at 480 dp (was 560) so the three stay together on tablets, and segment
    labels ellipsize on 320 dp phones.
- **Cards start clear of the dock.** Until the dock is measured, the grid pads by its computed
  height. Before, it padded by 0, and `animateItem` slid every card up on the first frames of
  each opening, so the hero could not know where to land.
- **Code review dispositions.** A `/code-review` of the PR found three important issues and
  three nits. All six were fixed:
  - *A stale picture in the hero* (important): fixed by the capture on opening, described
    above.
  - *New tab could aim the hero at the previous tab* (important): the tabs passed in can lag
    behind the close. A new tab now always goes through the pill.
  - *Taps while the switcher was leaving changed the tab but not the hero* (important): the
    switcher now ignores them.
  - *The hero's stand-in repeated the card's text for TalkBack* (nit): its semantics are
    cleared.
  - *The edge of "Close all private tabs" ignored taps* (nit): the whole pill now takes them.
  - *This log no longer described the switcher* (nit): fixed by this entry.

## FET-28: Make MainActivityTest saved-tab restore deterministic

- **The flake was the test's wait, not the restore.** `BrowserController` reads saved tabs
  through Room, which queries on its own threads and resumes on the main looper. Robolectric
  keeps that looper paused, and Compose's `waitUntil` polls without running it. When Room's
  first open in a fresh JVM took longer than the activity launch's own idling, the resumed
  restore sat in the queue until the 5-second wait gave up. Slowing the read by 3.5 seconds
  made it fail every time (480 polls, restore run only after the timeout). Each poll now runs
  `shadowOf(Looper.getMainLooper()).idle()`, the call `IncomingLinksTest` and
  `MainActivityConfigurationTest` use once after setup. The same 3.5-second delay then passes, and 15
  runs under full CPU load passed. The timeout stays at 5 seconds, and no product code
  changed. A longer timeout would only have hidden the problem, and making the restore
  synchronous for tests would have changed launch behavior.

## FET-37: Site icons and background tab suspension

- **Two earlier entries no longer hold.** Tabs now show site icons, with the monogram as the
  fallback, and background sessions close on `onTrimMemory`. ADR 0001 records how and why.
- **Icons are per origin, not per page.** One file serves a site's tabs, bookmarks and history.
  Deleting a single history entry leaves its site's icon until the cache is cleared or trims it.
- **Paused media keeps a tab open**, not only playing media: reopening would lose the position.

## FET-30: Public suffixes in the address bar

- **Only the last label of each ICANN rule is bundled** (about 1,450 names, 10 KB, as a generated
  Kotlin constant split on first use). The address bar asks whether a host has a real suffix, not
  which part of it is registrable, and a suffix itself (`gov.uk`) has to load, so longer rules,
  wildcards (`*.ck`) and exceptions (`!www.ck`) change nothing. The one difference from the whole
  list is `.za`, which has no rule of its own: any name below it loads.
- **The private section is left out.** Its names (`github.io`) are all below ICANN top-level
  domains, so they load anyway.
- **Reserved and local names load** though the list has none of them: `example`, `test`, `invalid`,
  `localhost`, `local`, `internal`, and `corp`, `hole`, `home`, `intranet`, `lan`, `localdomain`
  and `private`, which private networks use.
- **`README.md`, `main.py`, `lib.rs` and `install.sh` still load**: Moldova, Paraguay, Serbia and
  Saint Helena own those suffixes. Guessing that a real domain is a file would break real sites.
- **A port or a trailing slash loads any dotted name**, for private networks with suffixes of their
  own. A path alone does not, so `node.js/docs` is a search.
- **Code review before merge.** Fixed: `pi.hole` and `.localdomain` names were searched, the
  refresh script printed a traceback for a broken download, and the spec did not say what a path
  does. Accepted: a shortcut's address follows the same rule, so an unlisted suffix without a port
  or trailing slash pins a search. Left as they were before this change: dotted local names get
  `https://`, `16:9` counts as `host:port`, and a bare `[::1]:8080` is a search.

## FET-46: Site settings and layouts chosen before a page loads

- **"Don't allow" is still not remembered.** Blocking for good is a choice made in Site settings.
- **Gecko does not enforce what it stores for location**: it asks each time and stores the reply over
  the old answer. Fetch looks the answer up first. It also asks for Android's location permission
  before allowing the site, as Gecko would record a refusal there as a block.
- **GeckoView can only change permissions a site has asked for**, so the others are not listed. It
  never stores the camera and microphone, which Fetch keeps in Room (`site_overrides`, version 4).
- **An embedded site is held to the page's camera and microphone choice as well as its own**: blocked
  if either is, and allowed unasked only if both are.
- **No permission carries over between regular and private tabs**, a block included, as the engine's
  own do not. The layout and dark page choices still start private tabs off.
- **The FET-13 rule that a link to another site keeps the wrong layout for one page no longer holds**
  (ADR 0003).
- **Back and Forward pass over pages the user never touched, as Gecko decides**, so the layout is chosen
  for the page that leaves Fetch on, read from the serialized history.
- **Revoking cookies Gecko allowed by itself clears the host's permissions.** Blocks and everything
  else come back, but other embedded sites that were allowed are asked about again: Gecko's passing
  grants cannot be told from the user's.

## FET-47: Downloads saved from the engine's own response

- **Three FET-17 entries no longer hold.** Fetch writes the files itself instead of handing the
  address to `DownloadManager`, so signed-in, form, `blob:` and `data:` downloads save, and nothing of a
  private download reaches the system's download list. `DownloadManager` remains only for the entries
  earlier versions left to it.
- **A `dataSync` foreground service keeps downloads running**, as the bytes come from the engine in
  Fetch's own process. A user-initiated data transfer job has no time limit, but needs Android 14 and is
  made to stop and start over, which a response already half read cannot. The cost is Android 15's six
  hours a day in the background; after that a download goes on for as long as the process is left alone.
- **Fetch asks for the notification permission at the first download**, not at launch. `DownloadManager`
  posted its notifications as the system, so it needed none.
- **Notifications are quiet, and the progress has a group of its own**: Android 16 otherwise folds it
  in with the finished ones, bar and Cancel out of sight. A private download reads "Private download",
  as Android keeps a history of notifications, and its notifications go when private browsing ends.
- **Ending private browsing cancels private downloads still arriving**: nothing would show or stop
  them any more. Finished files stay.
- **Cancelling does not wait for the engine.** Closing GeckoView's stream does not wake a read that is
  waiting for bytes, so that read is left to time out by itself while the file and entry are settled.
- **A read waits five minutes, not GeckoView's 30 seconds**: a short loss of signal would otherwise
  throw the file away. A cancelled read then lingers as long, holding only a thread.
- **The list shows the name the file ended up with.** `MediaStore` numbers a taken name up to " (31)" and
  then refuses, so Fetch adds the date and time instead of losing the download.
- **A `data:` address is recorded as its type alone.** It is the whole file, and a row that large could
  not be read back.
- **The user confirms the name, so the name wins over the type**: `MediaStore` is told the type of the
  name's extension, or it would add a second one when the site's type disagrees.

## FET-67: Cookies and site data per site

- **The list is on Settings' Browsing data page, not a page of its own**, next to the clearing of
  everything. Sites is about choices, which clearing data does not touch.
- **An embedded site's partitioned cookie is counted for the page's site**, as clearing that site takes
  it and the user never visited the embedded one.
- **Clearing the site's caches is part of "Site data only"**: they can hold what identifies the user, and
  cost nothing but a slower next visit.
- **Clearing from Settings reloads nothing**, as with every other choice there. An open page can write
  data again until it is loaded anew.
- **HTTP sign-ins of a cleared site stay until Fetch's process ends**, as Gecko can only end all of them.
- **"Reset this site" is now "Reset this site's settings"**, to tell it from clearing data.
- **The list's search floats at the bottom of the screen**, above the dock in Compact, and starts empty
  each time the page is opened. A changed search scrolls the page to its top, where its results start.

## FET-44: Nested bookmark folders, import and export

- **Folders are a table of their own** (`bookmark_folders`, version 6), each with its parent, and a bookmark
  has its folder's id. The FET-14 entry's folder names are gone. The migration makes a top-level folder
  of every distinct name exactly as stored, so "Work", "work" and "Work " stay apart, as they were before.
  A blank name, which no version of Fetch could save, would survive as "Unnamed folder".
- **Deleting a folder deletes its contents**, as desktop browsers do, after saying how much that is. The
  other way, moving the contents up, would scatter an imported tree over the folder around it, and emptying a
  folder one bookmark at a time is worse than moving out the few to keep.
- **The database refuses to delete a folder that still holds something**, rather than cascading: only the one
  operation that says so deletes contents.
- **Folders beside each other may share a name.** Refusing it would get in the way of moves and imports,
  and no other browser does.
- **There is no manual order.** Folders come first, then bookmarks, both by name, as the sheet sorted
  them before. An imported file's own order is therefore not kept.
- **An import merges.** Folders of the same name in the same place are joined (but for spaces, which HTML does not keep), and a bookmark is
  skipped only when its folder has the address already. Importing the same file twice adds nothing, and an
  address the file has in two folders stays in both. The alternative, an "Imported" folder each time, is
  safer to undo but leaves duplicates to clean up by hand.
- **Other browsers' own folders** (Bookmarks bar, Other bookmarks) come in as ordinary folders under
  the names the file gives them, rather than being emptied into the top level.
- **Only web addresses come in**, stricter than the edit dialog's own check, and what is skipped is counted.
  That holds for Fetch's own JSON too, which may have been edited: an `about:` or `mailto:` bookmark is exported
  but not restored.
- **The HTML reader is written by hand.** The format has no grammar to hold on to (`<DT>` and `<p>` never
  close), Android's `Html` and XML parsers do not fit it, and a reader that knows six tags and never recurses is
  easier to bound than an HTML library is to add. Its limits, and the JSON format, are in
  [bookmark files](../bookmark-files.md).
- **Chrome's and Firefox's JSON are not read**: Firefox's backup and Chrome's profile file are formats of
  their own, and both browsers export HTML.

## FET-104: Memory in the build queue, and the `run e2e` label

- **A run waits for memory before it joins the shared queue**, and looks once more when it has its slot. If
  the memory is gone by then it gives the slot back and queues again later, which can cost it its place.
  Waiting in the slot instead would hold up Catch, Throw and Bounce.
- **10 GB is set aside for every Fetch run that is building**, also for one that ends up taking less. On a
  30 GB machine with much else open, a second build therefore often waits for the first and then takes over
  its daemon, where two loops that saw the same free memory used to start together.
- **An idle daemon that no longer fits is stopped**, as Gradle would keep it for three hours. One that fits
  never is, nor one that another project has ever used.
- **After an hour the run fails** rather than building anyway: starting without the memory is what the check
  is there to prevent.
- **An `e2e` run needs what a build needs**, up from 8 GB, and waits for it instead of failing.
- **`run e2e` has no say over `merge on pass`**, and the other way around: end-to-end tests stay optional.
