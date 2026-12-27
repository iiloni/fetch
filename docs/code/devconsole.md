# The dev console: where the code is

[The index](README.md) says how paths are shortened.

Behavior: `docs/spec.md`, "Dev console". Decisions: ADR 0001, "The dev console reads pages through a built-in extension", and ADR 0003, "A window to use beside
the page".

## The window

In `ui/devconsole`, over the frame in `ui/window`:

- `DevConsoleState` (`rememberDevConsole`) is whether it is open or parked, and what it has of the page. `follow` collects `attach` for the active
  session while the console is on and open or parked, tries again while the engine has not heard of the switch, and wipes everything for another session at once.
  `forget` wipes the rest once the closed window is out of sight.
- `ConsoleLog` is the Console's list: a ring of 500 rows that takes what comes at once and shows it when `publish` is called, every 100 ms at most
  (`publishChanges`), so a flood costs a few recompositions a second. The filters, the search, the draft and the history of typed code are here too.
- `ConsoleText` turns values into text. **`visibleText` is what every text of a page goes through** on its way to the screen or the clipboard.
- `DevConsoleHost` has the edge and sizes (`devConsoleEdge`, `DevConsoleSizing`), the handle, the header and the making way for the page's keyboard. `BrowserScreen` says
  when it is `aside`, gives it Back (`backStep`), and `devConsoleMenuItem` is among the menu's icons.
- `DevConsoleLook` is what every tab is made of: the chips, a list's rows (`DevConsoleListRow`) and the button to the newest row. A list lies on one `glassGroup` (`ui/GlassGroup.kt`, which knows nothing of the console; ADR 0002). With
  them go the library's `dissolvingEdges`, `LibraryPlaces`, `unfoldBelow` and `foldUp`. A press shows in the shape that is drawn, not in all that can be tapped,
  and as in the menu: `DevConsoleHost` provides `glassPress` as `LocalIndication` for all of the window but its handle. Material's own buttons and chips have a ripple whatever is
  provided, so none are used here (`LibraryIconButton`, `DevConsoleTextButton`, `DevConsoleFilledButton`). `LibraryMenuButton`'s menu puts the ripple back for itself.
  Fills start `DEV_CONSOLE_FILL_INSET` from the window's side, in line with a group's rows and clear of its round corners.
- `ConsoleTab` is the filters, `ConsoleList` and the input line. Below the tabs the panel has an `EdgeWindowGrip` at the top, which alone resizes the window.
- `EdgeWindow` and `EdgeWindowState` (`ui/window`) know nothing of the console, and are the frame of a [floating tab](floating-tabs.md) too: where a window stands, its resizing and parking, being aside, and its presence.
- `parksWhenPushed` on the panel lets a swipe from anywhere in it push the window out, whichever tab is showing. A list needs nothing for that: what it cannot scroll reaches the
  window by nested scroll (`PushedOnNode`), if it could not from the finger's first move on. Text that is being selected and rows with `keepsSidewaysDrags` keep their drags.
- `ParkHandle` rides on the window's inner edge, at the top as at the sides, and goes on under whatever the system has there.
- At the top the pill over the bar (`WindowPill`, [bar.md](bar.md)) parks it and brings it down too, while the console is the window used last.
- `ParkShelf` is the window's glass over the whole status bar, for one parked at the top. It is the window's foot (`EdgeWindow`'s `foot`), which on the last of the way (`EdgeWindowState.morph`)
  widens to the sides of the screen and stays over the bar. It draws the handle too, as one shape, so neither that nor the foot has glass of its own then: the console is glass all over
  and `leavesFootToShelf`. `EdgeWindowState.shelf` is how much of the bar it covers. While `isUnderStatusBar`, `BrowserScreen` has the bar's icons suit the theme rather than the page, and
  while `isParkedAtTop` the sign of pulling to refresh comes out below the handle.

### Its tabs

`DevConsoleTab` lists them, and `DevConsoleState.tab` is the one showing. Each has:

- a class with what it keeps, a property of the state (`console`, `network`, `storage`), fed from `hear` whichever tab shows, shown by `publishChanges`, and emptied by `wipe`. What the user typed in it goes in `forgetTyping`;
- a composable in `DevConsolePanel` and, for the window's menu, a function like `networkMenuItems`. *Preserve log* and *Reload page* are the window's own;
- what Back closes in it before the window parks: `hasInnerStep` and `closeInner`.

`DevConsoleParts` is what they are made of: the filters with their search (`ListSearch`), the list that stays with the newest (`ListPlaces` keeps where it is, for each filter), its group, and what an empty one says.

`DevConsolePlaces` goes from a list to what is opened from it, and between other places that are given what they show. What is on its way out goes on showing it, so all of
it goes at once when the console turns to another page (`DevConsoleState.turns`). **`LibraryPlaces` by itself would show one tab's data over another**; the header's tabs may
use it, as they are given nothing.

- `NetworkLog` is the Network tab's list: 300 requests by their id. One that was let go of does not come back when more is told of it. `navigated` keeps what brought the new page
  and what that asked for since. `opened` is the request whose details show.
- `NetworkTab` has the list, `RequestDetail` one request. Its response is read as it opens (`readBody`).
- `NetworkText` lays out JSON without parsing it, as it may be cut short, and writes the cURL command. **Everything in that command is the page's**, so all of it goes through `shellQuoted`.
- `StorageState` is one area of the page's storage as it was when last read. Nobody tells when it changes, so `StorageTab` has it read (`readStorage`) as it comes into sight, once the page has
  loaded and after each change. `turn` goes up with every page and area, and what was read for an earlier one is dropped.
  `ShownStorage` is what its list or empty state is given, so that one on its way out never shows the next area's.
- `StorageEditor` is the open entry, on screen `StorageEntry`, whose fields are rows of a `glassGroup` (`StorageField`). **It holds the page's own text, never `visibleText`'s**, which would be saved with its marks. It names the `document` it was read from and
  outlives it: what was typed can then be copied but not saved. A value that did not come whole cannot be saved either, and one that
  did not come at all can be asked for again (`StoredValue`). Nothing can be typed while a save is under way (`edit`).

## From the app's side

- `BrowserEngine.devConsole` is a `DevConsoleBridge` (`core/engine/DevConsole.kt`), whose KDoc is the reference. `attach(session)` is a flow, and
  the page is looked at only while it is collected. `evaluate` runs what the user typed. `readResponseBody` fetches a response's text when it is opened. `readStorage`, `readStoredValue`
  and `changeStorage` are for the page's storage (`DevConsoleStorage.kt`). A change names the document it is for, and is made in no other.
- It is on only while both of its settings are (`AppSettings.isDevConsoleOn`), which `bindDevConsole` (`EngineSettingsBinding.kt`) passes on.
- Whatever shows it keeps its own lists, and keeps them short: the bridge remembers nothing it has told, and drops the oldest events for a collector that is slow.
  A `Requested` entry replaces the one with its `id`, and `ConsoleAction.Clear` empties the console.
- **All text is as the page or server sent it**, control and direction characters included. Show it as text, mark or strip those,
  and never open, run, log or store it.
- `FakeDevConsoleBridge` (`testFixtures`) plays the page with `tell`, and has what is `stored`.

## In the engine adapter

- `DevConsoleHelper` installs the extension while the console is on and removes it after. It waits for pages to be let go before removing it, removes a copy
  that a run left behind, and installs it anew when its process has ended. A copy left behind while the console is off goes when the engine next starts.
- `DevConsoleMessages` reads what the extension says: strictly, with the limits below applied again, as a page's process could say anything. `StorageMessages` does so for
  storage, both ways. A name is never cut, and a cookie that is not wholly understood is left out: either would be written back wrong.

## In the extension

`assets/extensions/devconsole`, whose background page has the one port to the app:

| Script | Where | What it does |
| --- | --- | --- |
| `background.js` | Background page | Follows what the app asks, finds the tab, gathers what it tells every 50 ms and runs typed code |
| `network.js` | Background page | The tab's requests, and the text of its responses, which stays here until asked for |
| `storage.js` | Background page | Reads and changes the page's cookies, and its items with a function it runs in the document |
| `page.js` | Each document of a page | Wraps the console, listens for errors and blocked content, and lets go of it all |
| `describe.js` | Both | Turns a value into a small picture of it, without running the page's code |

- **Which tab a session is**, neither side is told. The extension asks to update every tab, and only the attached session allows it. While none has, it asks again, at
  first after a quarter of a second and in the end every four: a busy app can take longer to answer than the extension waits.
- **Other tabs' documents** that open meanwhile start `page.js` as well, as a content script cannot be registered for one tab. They are told to stop
  and do, before anything they logged has left them.
- **Typed code** is tried as an expression first, handed to a function that `page.js` puts on the window under a random name and takes off again before the code
  runs. So its value is pictured where it is. What is no expression runs as a script, and its value comes back as a copy.
- **A response's text** passes through a filter, which hands each piece on before it looks at it and leaves once it has 64 KB. Only text of documents, scripts, stylesheets
  and requests by scripts is read; never an event stream or a download.

- **Storage** is asked of one document by its `documentId`, which a reload changes too. A page that is too busy to make a change within 8 seconds does not make it later.
- **A tab's cookies** are those of its own store (`cookieStoreId`, checked against `incognito`), of the page's host and the domains above it, that are not partitioned or in the partition of the page's own
  site. What the host has inside other sites is neither shown nor touched.
- **A cookie is deleted by writing it anew as expired**, never with `cookies.remove`: that goes by address and name, and takes the first of several with that name.

## Limits

| What | Limit |
| --- | --- |
| An entry | 4 KB of text, 3 levels, 50 properties each |
| A document's entries | 100 per 50 ms; more are only counted |
| Requests under way | 300 |
| What a request sends | 16 KB |
| A response's text | 64 KB each and 4 MB in all, the oldest going first |
| An area of storage | 500 entries, each name up to 1 KB; the others are only counted |
| An item's value | 1 KB in the list, 64 KB once opened; a longer one cannot be edited |

## Tests

- `ConsoleLogTest`, `NetworkLogTest`, `NetworkTextTest`, `StorageStateTest`, `DevConsoleStateTest` and `DevConsoleScreenTest` have the console, and `EdgeWindowTest` the frame.
- `scripts/tests/dev_console.test.mjs` runs the extension's scripts against stand-ins, through `scripts/tests/test_dev_console.py`.
- `DevConsoleHelperTest`, `DevConsoleMessagesTest` and `StorageMessagesTest` have the Kotlin side.
- `DevConsoleTest` (end-to-end) has what only the engine can answer: strict policies, frames, split view and private tabs, which cookies are whose, and that pages, downloads and sound go
  on as they were. Three of them use the window.
