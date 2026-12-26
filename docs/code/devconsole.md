# The dev console: where the code is

[The index](README.md) says how paths are shortened.

Decision: ADR 0001, "The dev console reads pages through a built-in extension". So far this is only what the console will read from:
nothing in the app shows it or turns it on.

## From the app's side

- `BrowserEngine.devConsole` is a `DevConsoleBridge` (`core/engine/DevConsole.kt`), whose KDoc is the reference. `attach(session)` is a flow, and
  the page is looked at only while it is collected. `evaluate` runs what the user typed. `readResponseBody` fetches a response's text when it is opened.
- It is on only while both of its settings are (`AppSettings.isDevConsoleOn`), which `bindDevConsole` (`EngineSettingsBinding.kt`) passes on.
- Whatever shows it keeps its own lists, and keeps them short: the bridge remembers nothing it has told, and drops the oldest events for a collector that is slow.
  A `Requested` entry replaces the one with its `id`, and `ConsoleAction.Clear` empties the console.
- **All text is as the page or server sent it**, control and direction characters included. Show it as text, mark or strip those,
  and never open, run, log or store it.
- `FakeDevConsoleBridge` (`testFixtures`) plays the page with `tell`.

## In the engine adapter

- `DevConsoleHelper` installs the extension while the console is on and removes it after. It waits for pages to be let go before removing it, removes a copy
  that a run left behind, and installs it anew when its process has ended. A copy left behind while the console is off goes when the engine next starts.
- `DevConsoleMessages` reads what the extension says: strictly, with the limits below applied again, as a page's process could say anything.

## In the extension

`assets/extensions/devconsole`, whose background page has the one port to the app:

| Script | Where | What it does |
| --- | --- | --- |
| `background.js` | Background page | Follows what the app asks, finds the tab, gathers what it tells every 50 ms and runs typed code |
| `network.js` | Background page | The tab's requests, and the text of its responses, which stays here until asked for |
| `page.js` | Each document of a page | Wraps the console, listens for errors and blocked content, and lets go of it all |
| `describe.js` | Both | Turns a value into a small picture of it, without running the page's code |

- **Which tab a session is**, neither side is told. The extension asks to update every tab, and only the attached session allows it.
- **Other tabs' documents** that open meanwhile start `page.js` as well, as a content script cannot be registered for one tab. They are told to stop
  and do, before anything they logged has left them.
- **Typed code** is tried as an expression first, handed to a function that `page.js` puts on the window under a random name and takes off again before the code
  runs. So its value is pictured where it is. What is no expression runs as a script, and its value comes back as a copy.
- **A response's text** passes through a filter, which hands each piece on before it looks at it and leaves once it has 64 KB. Only text of documents, scripts, stylesheets
  and requests by scripts is read; never an event stream or a download.

## Limits

| What | Limit |
| --- | --- |
| An entry | 4 KB of text, 3 levels, 50 properties each |
| A document's entries | 100 per 50 ms; more are only counted |
| Requests under way | 300 |
| What a request sends | 16 KB |
| A response's text | 64 KB each and 4 MB in all, the oldest going first |

## Tests

- `scripts/tests/dev_console.test.mjs` runs the extension's scripts against stand-ins, through `scripts/tests/test_dev_console.py`.
- `DevConsoleHelperTest` and `DevConsoleMessagesTest` have the Kotlin side.
- `DevConsoleTest` (end-to-end) has what only the engine can answer: strict policies, frames, split view and private tabs, and that pages, downloads and sound go
  on as they were.
