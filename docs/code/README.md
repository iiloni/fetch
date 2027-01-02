# Code maps

Where each feature's code is and how its parts fit together, for whoever changes it next. What the
product should do is in [the spec](../spec.md) and the reasons are in [the decisions](../decisions).

| Map | Covers |
| --- | --- |
| [app.md](app.md) | Starting up, the activity and its splash, themes, the app icon, tiers, system Back, the keyboard and the app switcher in private browsing |
| [pages.md](pages.md) | Showing a page: covers, tab switches, sliding between tabs, the status bar, blurred edges, Site tint, pulling down |
| [bar.md](bar.md) | The bar in all its forms, the tab strip, buttons, gestures, what goes on beside the page, suggestions, find, collapse, the menu, Back and Forward, Reopen tab |
| [tabs.md](tabs.md) | `BrowserController`: tabs, groups, saving, reopening, pictures, suspending; the tab switcher and the new tab page |
| [split-view.md](split-view.md) | Two tabs side by side or one above the other, and dragging a tab out of the strip |
| [floating-tabs.md](floating-tabs.md) | A tab in a window over the others, parked at the edge |
| [links.md](links.md) | Held links and images, the link preview, where a page's link loads, links to apps |
| [library.md](library.md) | The Bookmarks, History and Downloads sheets |
| [downloads.md](downloads.md) | Saving files, their notifications, media controls and picture-in-picture |
| [sites.md](sites.md) | Choices per site, desktop sites, dark pages, permissions, site data, page prompts, site icons |
| [translate.md](translate.md) | Translating a page: the sheet, Settings' list of languages, and what the engine tells of a translation |
| [ai.md](ai.md) | The user's AI providers: their setup and keys, asking them, and summarizing a page |
| [settings.md](settings.md) | Settings, the toolbar editor and the ad blocker's status |
| [devconsole.md](devconsole.md) | The dev console: its window, its Console, Network and Storage tabs, the frame that windows beside the page share, and what the engine tells of a page |
| [updates.md](updates.md) | The self-updater |
| [engine.md](engine.md) | `:core:engine`: sessions, surfaces, requests, built-in extensions, uBlock Origin |
| [design.md](design.md) | `:core:design`: tokens, glass, motion, haptics |
| [data.md](data.md) | `:core:data`: Room, repositories, settings, bookmark files |

Paths are shortened. `ui/bar`, `browser/`, `downloads/` and other folders without a module are in
`app/src/main/kotlin/org/iloni/fetch`; the maps of `:core` modules leave out their own source folder.
A file is named only where it is not called after the type it holds.

A change to a feature updates its map in the same pull request. Describe what exists, not what is
planned, and say what the code cannot: which file to start in, and what depends on what. Leave out
what the spec or a decision already says, and put a rule for whoever edits the code in the matching
[rules file](../rules).
