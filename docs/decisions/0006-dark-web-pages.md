# 0006: Dark web pages with Dark Reader's engine

Status: accepted (2026-12-21)

## Context

Fetch can darken light pages, for every site or for one (FET-39). A site with a dark theme of
its own should show that theme, not have its colors changed a second time. The owner asked for
Dark Reader if its size and running cost are reasonable. Dark Reader is MIT-licensed, so unlike
uBlock Origin ([0004](0004-ublock-origin-amo-licensing.md)) it may ship with Fetch.

## Options

| | Size | Control from Fetch |
| --- | --- | --- |
| **Dark Reader's engine in a built-in extension** | about 0.35 MB in the APK | Full: Fetch's own setting and menu |
| Dark Reader's add-on from addons.mozilla.org | 0.9 MB download on first use | None: it has no messages for an app, only its own popup and storage |
| An engine of our own | a few KB for a color filter | Full, but a filter also inverts pictures and slows scrolling, and anything better is Dark Reader again |

Measured on an x86_64 emulator with software rendering on a busy machine, so the differences
matter and the absolute times do not. Times also varied about as much between batches as between
off and on, so read these as "tens to a few hundred milliseconds", not as exact costs. Medians of 3
to 7 loads, off → on:

| Page | First contentful paint | Frame while scrolling |
| --- | --- | --- |
| A short article | 85 → 131 ms | 17 → 17 ms |
| MDN's CSS reference (has its own dark theme) | 272 → 545 ms | 50 → 50 ms |
| Wikipedia's "World War II" (2 MB of HTML) | 411 → 611 ms | 33 → 50 ms |
| 4,000 colored CSS rules, a stress test | 177 → 466 ms | 33 → 33 ms |

A CSS filter over the page (Dark Reader's filter mode) made a scrolled frame take 75 to 217 ms
on the last three, as the whole page is filtered again each time. The Wikipedia page's process
used about 190 MB either way; the stress test's used about 150 MB more.

## Decisions

**Dark Reader's dynamic engine, bundled.** `assets/extensions/darkpages` holds the published
`darkreader.js` (npm, 4.9.135) and Dark Reader's site lists (4.9.138), unmodified, with its
license; `scripts/tests/test_dark_pages.py` pins their hashes. The published engine leaves out
Dark Reader's detector of dark sites and its site matching, so `detector.js` and `sites.js` are
ports of them. The detector follows 4.9.138. Since that version, dark text on an element without a
solid background of its own no longer makes a page count as light if the page's background is dark.

**Selectors that cannot be read are left out**, the one place where `sites.js` differs on purpose.
The lists have a few with a typing error, and the engine stops halfway through a page at one of those
under `IGNORE INLINE STYLE`. 4.9.138 has such a one for onet.pl.

**Newer color formats are converted, not painted** (FET-141), the one place where the detector
differs from Dark Reader's on purpose: keep it when taking in a newer one. Gecko computes `oklch()`,
`oklab()`, `lch()`, `lab()`, `color()` and most of `color-mix()` to themselves rather than to `rgb()`.
Dark Reader paints such a color on a canvas and reads the pixel back. Protection from fingerprinting
may alter that pixel, and Node, where the port is tested, has no canvas. So `parse()` in `detector.js`
does the arithmetic. `rgb()` is read as before. A color it cannot read, such as one in `rec2020`,
`a98-rgb` or `prophoto-rgb`, leaves the page darkened.

**Only while Fetch is dark** (FET-69). A darkened page inside a light app is the glare the feature
is there to avoid, turned around, so it follows the resolved theme: Dark, or System on a device in
dark mode. In light, the setting and every site's choice are paused. The engine adapter holds the
pause (`BrowserEngine.setDarkPagesPaused`) beside the choices and applies them as one value, so
turning light or dark never passes through a state where a site chosen to stay light is darkened.
Nothing stored changes, and the extension is told that nothing is to be darkened. Until the Theme
setting is read at launch, darkening counts as paused.

**Nothing when off.** The extension is installed the first time a page is to be darkened. Its
content scripts are registered only while some page is, so other pages never load the engine.

**Settings are there as a page starts.** The app sends the choices over a native port, and the
extension registers its content scripts with them as code in front, so a page is dark before its
first paint. Only a page that loads while Fetch is still starting can come before them: it is
darkened as soon as they arrive, and no recording of a cold start showed a light frame. A page is let go again if it turns out to be dark by itself: by its markup, a known
class or attribute, Dark Reader's list, or how it looks.

**Sites are told the user prefers dark** (`prefers-color-scheme`) while the setting is on and
Fetch is dark, so those with a dark theme show it. GeckoView has this for all sites or none: a site turned off
in the menu still shows its own dark theme if it has one, and a site turned on alone, with the
setting off, is not told.

**Private tabs keep to themselves.** Regular and private tabs have separate registrations. A
private tab's choices are held in memory by the app and the extension, reach private pages
only, and end with private browsing.

**Style sheets on other sites are read without cookies**, only as CSS or pictures, and never from
the device or its network for a page from elsewhere, because what the engine reads ends up in the page.

## Consequences

- Moving to a new Dark Reader means replacing its files, their hashes and the versions in
  `THIRD_PARTY_LICENSES/README.md`, and raising the extension's manifest version.
  `darkreader-bump.yml` proposes that weekly. It does not touch the ports. When its PR says their
  originals changed, the ports are reviewed, and updated where needed, before it merges, and the version
  they follow is raised where its checklist says. An agent may do this (the owner's decision,
  2026-12-25), but any change to how pages look or behave goes to the owner before merging.
- The site lists age with the app: fixes for a redesigned site arrive with a Fetch release.
- `site_overrides` has a `dark_pages` column from database version 3.
