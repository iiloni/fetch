---
paths:
  - "app/src/main/**"
  - "app/src/test/**"
---

# The app and its screens

## Screens

- Strings live in resources. Design for touch first: targets at least 48 dp, primary controls at the bottom, edge-to-edge with
  window insets handled.
- Colors, motion and haptics come from `:core:design` tokens (`FetchTheme.colors`, `FetchTheme.motion`), never a raw color in a screen. A new color starts in
  `docs/rules/design.md`.
- Public composables take a `modifier: Modifier = Modifier` parameter, and state is hoisted.
- Text fields that can show in private browsing go in `KeyboardPrivacy` (`ui/KeyboardPrivacy.kt`).
- `MainActivity` handles size, fold, density, color mode and keyboard changes itself. A fold must keep the page, its surface and what
  the chrome shows (ADR 0003).

## Engine, links and private browsing

- GeckoView allows one `GeckoRuntime` per process. Only `AppContainer` creates the engine, and the runtime starts lazily with the first
  session; never start it from a test.
- Never pass a page's address to `loadUrl`: that is the user's own. A page's link carries its `LinkSource` (`docs/code/links.md`).
- Nothing of a private tab is written to disk.

## AI providers

- A key leaves `AiRepository.access` for one request by `AiClient`, and goes nowhere else: no log, error, saved state or address. Log a class name or an `AiProblem`, never an exception's message.
- Nothing is sent to a provider but on the user's tap, and nothing of a private tab at all.
- What a page says and what a model answers are both untrusted: show an answer as plain text, and never act on it (ADR 0011).
- Android no longer keeps Fetch's own requests from plain HTTP. Any other client than `AiHttp` must insist on HTTPS itself.

## The launcher entry

- Never rename or remove the manifest's `*Icon` aliases: Android remembers which is enabled by name, so an installed app could
  lose its launcher entry.
- Nor the `.PageShortcut` alias, which the icons of pages on users' home screens hold by name. It stays unexported.
- Never disable `MainActivity` itself: links, the browser role and `am start` must not depend on the icon.

## Tests

- App tests run under `TestFetchApplication`, whose container uses `FakeBrowserEngine` from `:core:engine`'s test fixtures, so Robolectric never loads GeckoView.
  `EngineSurface` shows an empty tagged box for a fake session.
- What only the real engine or Android can show goes in an end-to-end test
  (`docs/rules/e2e.md`).

Maps of the code: every file in `docs/code/` but `engine.md`, `design.md` and `data.md`.
