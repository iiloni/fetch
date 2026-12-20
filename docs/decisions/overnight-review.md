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
