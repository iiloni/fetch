# Fetch: product and UX spec

Status: accepted (2026-12-20). This describes the first version (v1).

The product decisions here are locked. Items marked **(default)** were not decided by the
owner: they are starting points that fit the rest and can change without a new decision.
The reasons are in [decisions](decisions/).

## Purpose

Fetch is a standalone, open-source Android browser meant to be the owner's daily driver,
replacing Samsung Internet. It runs on phones, foldables (Galaxy Z Fold 7, both screens)
and tablets (Galaxy Tab S8+), and must feel native on each.

Fetch is a browser, not a web-app host:

- **Chrome owns installed PWAs.** Fetch does not install web apps or WebAPKs, and offers no
  "Add to Home screen" for them. Fetch's own action of that name is only a link to a page in Fetch (see *Pages on the
  home screen*): it reads no web app manifest and opens no window of its own.
- **Links open where Android sends them.** Standard Android App Links apply: a link that a
  native app or an installed PWA has verified opens there, as it would from any browser.
  Fetch handles the rest, and can be chosen as the default browser. Only links the user
  follows leave Fetch, never ones they type or another app sends, and following links
  within the site already open stays in Fetch. A private tab asks before a link leaves for
  an app **(default)**. Signing in at one site for another ("Continue with …") stays in Fetch until it is
  done, also where an app owns one of the sites, as the app could not answer the page that asked **(default)**.
- **A link from another app shows its page**, in a new regular tab, whatever Fetch had open: the tab switcher, the
  menu, a sheet, a held link's menu, a preview, Find in page, an address being typed or Settings. The switcher is gone
  at once, without its way back into a tab **(default)**. A dialog in which a page, a permission or a download waits for an answer
  stays unanswered.
- **A link shared from another app** opens the same way, with Fetch picked in Android's share sheet. Of a text with words around it,
  the first `http` or `https` link opens. Android offers Fetch for any shared text: one without a link opens nothing and a short message says
  so, rather than searching for it **(default)**. What Fetch itself shares is not offered to that same Fetch **(default)**.

The name, icon and accent are Fetch's own. It shares a design language with Catch, Throw and
Bounce but no code, accounts or data.

## The bar

One compact **floating pill**, detached from the screen edges and anchored at the bottom,
within thumb reach. It has four states, morphing between them on the shared motion springs
([ADR 0002](decisions/0002-design-system-and-glass.md)), and room for what goes on beside the page (see
*While something is going on*):

| State | What it shows |
| --- | --- |
| **Browsing** | The page's host (or title), its security state, the tab count (on a rounded square; tapping it opens the switcher, holding it opens a new tab in the mode showing, or does what the user chose) and the menu. A host too long for the pill reads from its start and is cut in the middle, never through the site that owns it (`en.…wikipedia.org`). Tapping the host starts editing. Over a loaded page, Back and Forward float on a small glass pill, each dimmed while there is nowhere to go: in Compact above the pill's start, rising with the pill when a swipe up lifts it; in Expanded at the screen edge away from the URL pill. It flies in from and out past the nearer screen edge **(default)**, and does so with the tab switcher too (see *Tab switcher*). |
| **Collapsed** | A mini-pill showing only the host, while the page scrolls down (see *Scroll collapse*). A tap (its press shown on the pill alone, though the touch area is larger) or an upward scroll restores Browsing, without a haptic. |
| **Editing / Search** | The address field with the keyboard, suggestions above the pill (see *Suggestions*). Back, a tap outside or another tab showing returns to Browsing. |
| **Find in page** | The query field, match count and previous/next, replacing the address. Closing it, Back, switching tabs or a new page returns to Browsing and clears the highlights. |

The bar is glass: the page shows blurred through it where the engine's surface allows,
and a translucent tint otherwise ([ADR 0002](decisions/0002-design-system-and-glass.md)).
A page starts below the status bar, so its top is always in view. At the very top of the page
the status bar takes the page's own background color, with its icons light or dark to suit it.
Once the page's content scrolls under it, the status bar fades to the page's background there, with
a hint of the page's top edge blurred through it, following the page as it scrolls and feathering
out over the top of the page (the background alone where the page cannot be blurred). It is always in the page's colors, never the theme's, and
the system bars' icons suit them. While the bar is in its full Browsing form
over a page, in either tier, the page is blurred the same way in the space below the bar,
feathering out by halfway up it; it fades out as the bar collapses or hides, and for editing and Find in
page. In fullscreen and picture-in-picture the page takes the whole screen.

### The address on the bar

The address names the page on screen, and so do the site's icon, the site's settings and everything done with the page: sharing, copying,
bookmarking and pinning it, and its name in the tab switcher and in history.

- **Where the user is going** shows at once, before that page is there: what they typed, picked or searched for, and Back
  and Forward as they start to load. It has no icon until its page is there.
- **Before the address is the site's icon**, or its host's initial, on the bar and the mini-pill **(default)**. A page over an open connection has an open lock
  in its place, so that no site's icon can pass for a sign of safety. Site settings say more of the connection.
- **Where a page is going by itself**, through a link or a script, shows only once the new page takes its place. The progress line
  starts at once.
- **A load that leaves the page** (stopped, a download, an answer with nothing in it, a page the user chose to stay on) brings its address
  back. So does a page that takes more than five seconds to let the user leave **(default)**.
- **A page that could not be loaded** keeps the address that failed, ready to be edited, and the page before it is gone.
- **A new tab or window** shows where it is going, over Fetch's own background. Nothing is shown in it before its page is there.
- **Previews and private tabs** do the same.

### Addresses and searches

What is submitted loads if it is an address and is searched for otherwise:

- **Addresses**: anything with a web scheme, `localhost`, an IPv4 address, a host with a port, and
  a dotted name with a real suffix (`example.co.uk`), by the ICANN section of the Public Suffix
  List, or a reserved or local one (`printer.local`, `wiki.internal`, `nas.lan`) **(default)**.
- **Searches**: everything else, so `node.js`, `main.kt` and `v1.2` are looked up. A path that
  ends in a slash (`node.js/`, `build.box42/jobs/`) loads a dotted name whatever its suffix; any
  other path does not (`build.box42/jobs`) **(default)**.
- A file extension that is also a top-level domain (`README.md`, `main.py`) loads as an address.

### Buttons on the bar

The browser's actions can stand on the bar as icons, before or after the address: Back, Forward, Reload,
Share, Bookmark, Pin page, Add to Home screen, Home, New tab, New private tab, Reopen closed tab, Bookmarks, History, Downloads, Find in page, Desktop
site, Dark page, Split view, Floating window, Translate page, Site settings and Settings. The tab count and the menu button are buttons of the bar like
these, to be put anywhere on it.

- **Each form of the bar has its own buttons**: the phone's pill and its two rows, the unfolded row and the unfolded two-row card
  (see *Responsive tiers*). The pill and the unfolded row start with only their own controls (the tab count and the menu on the pill, the menu on
  the row), so the bar is as it always was until it is changed. The unfolded card starts with Back, Forward and Reload before
  the address and Bookmark and the menu after it, and the phone's two rows with Reload after the address and Back, Forward, Share,
  the tab count and the menu below **(default)**. Changing the layout changes no buttons: each layout has its own back.
- **The address stays readable.** Beside the tab count and the menu, a phone's pill takes up to three, and beside
  the menu the unfolded row takes five, for which its URL pill grows up to half the row, and the card ten; a
  narrow window shows fewer, leaving out the last ones but never those two **(default)**.
- **A phone's two rows take ten**: up to three beside the address and seven below, or two and five on the
  narrowest phones (320 dp). Any button can be in either row. The lower row, whose buttons share its width evenly, always
  keeps at least one **(default)**.
- **The menu button cannot be taken off**, as it leads to everything else; it opens the menu over itself wherever it
  stands. The tab count can: the menu always has Show all tabs, which assistive technology also finds on the
  address. So the switcher is always a visible tap or two away, whatever a swipe up does (see *Gestures*) **(default)**.
- **A button on the bar is in the menu too**, in its usual place (see *The menu*), so an action can always be found
  there, whatever the bar has room for. Only Back and Forward are not in the menu: each is on the bar or on the floating
  pill, which goes once both are on the bar **(default)**.
- A button looks and reads as it does in the menu: dimmed where it does nothing, in the accent (the private accent
  in private tabs) for a bookmarked or pinned page or a switch that is on, which also has a dot. Holding one does something more (see *Holding a button*).
- **Customize toolbar**, in Settings › Toolbar, shows the bar as it will be over
  a board of its buttons and a tray of the others. Holding a button lifts it, and it goes with
  the finger while the others make room, onto the bar, along it, across the address, from one row to the other or off it. The new bar is
  kept as the button is let go; Back, a second finger or a fold calls the drag off. Without dragging, a tap
  on a button in the tray adds it (to a phone's lower row while that has room, then beside the address), and a tap on one on the bar offers Move earlier, Move later and
  Remove from bar, which assistive technology also has as actions, over a card with what holding the button
  does. **Reset to default** is for the layout showing, and leaves the holds alone **(default)**.
- **It shows the bar the device has**: the pill on a phone, the unfolded bar on a tablet. Only a foldable that opens
  into the unfolded bar has a Phone / Unfolded switch, starting with the one in use. A flip phone, which opens
  into a phone, has none.

#### Holding a button

Each button does one more thing when held, the first of these unless the user chose another or `Off` **(default)**:

| Button | Held |
| --- | --- |
| Back, Forward | `History`, `Search history` |
| Reload | `Hard reload`, past the cache |
| Share | `Copy address` |
| Bookmark | `Bookmarks`, `Search bookmarks` |
| Home | `New tab` in the mode showing, with the address field and the keyboard ready |
| New tab | `New private tab`, `Show all tabs` |
| New private tab | `Switch private mode`, `New tab` |
| Bookmarks | `Bookmark this page`, `Search bookmarks` |
| History | `Search history` |
| Downloads | `Downloads folder`, in the device's own app for files |
| Desktop site | `Site settings` |
| Dark page | `Site settings`, `Dark web pages`, the setting for all sites |
| Site settings | `All sites`, the page of Settings |
| Settings | `Customize toolbar` |
| Pin page, Add to Home screen, Find in page, Translate page | Nothing more: holding it shows its name |

The tab count and the menu button have the choices they have under *Gestures*, the same settings in both places.

- **Nothing is closed or lost by a hold** unless the user chose that: no default closes a tab, and `Bookmark this page` only adds,
  never taking a bookmark away **(default)**.
- **A choice is the button's**, on every form of the bar and wherever it stands. The floating Back and Forward are not
  buttons of the bar and have none **(default)**.
- **It is chosen in Customize toolbar**, on the card that a tap on a button of the bar opens between the bar and the tray. A tap in the tray adds
  the button instead, so its card is a second tap away. While a button is dragged there is no card.
- **What the icon is** shows in the tray of Customize toolbar, under a mouse, and when it is held while its hold is `Off`. Where nothing
  else on the screen shows what a hold did (a hard reload, a bookmark, dark web pages), a label over the button says so.
- **A hold needs no tap that does something**: the star opens Bookmarks on the new tab page too, though dimmed. With nothing
  to act on itself, such as bookmarking a page that is bookmarked, it leaves the button to its tap **(default)**.
- `Search history` and `Search bookmarks` open the sheet with the keyboard up for its search, privately in a private tab.
- Assistive technology has the button's name as ever, and the hold as an action by its own. A dimmed button that can be held is
  read as unavailable rather than disabled, which would take the hold away.

### While something is going on

Text selected in the page, media playing or a download uses the bar for a while. It is no state of its own: only
the address makes way, and the tab count, the menu and the bar's gestures stay where they are.

| What | What the bar shows |
| --- | --- |
| **Selected text** | **Copy**, **Search**, **Share** and a menu with Select all and what other apps offer for text (Translate, Read aloud), in place of the address for as long as the text is selected. Search looks it up with the user's search engine in a new tab of the same mode. |
| **A download** | While files are being saved, a button with their progress around it before the address, which opens the Downloads list. As one starts, finishes or fails, a notice takes the address's place for a few seconds: tapped, it opens the finished file, or otherwise the list **(default)**. |
| **Media** | While a tab plays sound or video, on screen or not, a button before the address. It opens the controls in the address's place: play or pause, what is playing, which leads to its tab, and stop. They close 5 seconds after they were last used, and paused media keeps its button for a minute **(default)**. |

- **What comes first**: editing the address and Find in page keep the bar, then selected text, then a download's notice, then
  the media controls. The others wait or keep to their buttons; none closes what the user is doing **(default)**.
- **The user's own buttons stay** where there is room. Where there is not, the last of them step aside and
  are in the menu meanwhile, and Back and Forward on their floating pill. A pill with room for one more button shows the media's rather than the download's, as the
  notices and Android's notification tell of that **(default)**. The unfolded row's URL pill grows for them, up to half the row.
  With a phone's two rows only those beside the address step aside, and the row below stays as it is.
- **A collapsed bar** shows on the mini-pill that media plays or how far a download is. For selected text and a notice it
  comes back with nothing but those, the tab count and the menu, a hidden bar too, and collapses again after **(default)**.
- **Selected text** has its actions on the bar instead of Android's floating toolbar, which would say the same twice over
  the page. Text fields keep Android's, with Cut, Paste and what the keyboard adds, and so does any page while
  the bar is out of sight, as in fullscreen **(default)**. The actions stay while the page scrolls or the ends of
  the selection are dragged, and go with the selection: with a tap elsewhere, another page or tab, Back, or a moment after it
  has scrolled out of view, from where scrolling back brings them again. Touching the bar leaves the text selected; using an action
  lets go of it. Text copied in a private tab is marked sensitive.
- **Private browsing stays private.** Outside it, the bar says only that a private tab plays something or
  that a private file was saved; the name shows in private browsing alone.
- Assistive technology hears a notice once, and a download's progress only in quarters when it asks. Controls stay longer
  for those who asked Android for more time.

### The menu

The menu button opens the browser's actions on a card of thick glass just over the bar, as wide as the pill on a phone.
From top to bottom:

| Part | Holds |
| --- | --- |
| **The page** | Reload (or Stop), Share, Bookmark, Pin, Shortcut (Add to Home screen) and Find, each an icon over a word, with a line under them |
| **Switches** | Desktop site and Dark page, on one ground they share |
| **Settings** | Split view (Exit split view in one), Float ([Floating window](#floating-tabs)), Translate ([Page translation](#page-translation)), Site settings and Settings, each an icon over its name, with [Summarize](#ai) and the [dev console](#dev-console) before Settings once they are set up or turned on |
| **Places** | Bookmarks, History and Downloads, each on a tile in a color of its own |
| **Tabs** | Home (the new tab page in this tab), New tab, New private tab, Reopen closed tab (Close private tabs in private browsing), Close tab and Show all tabs (the tab count), icons alone with a line over them |

- **Holding an icon without a word shows its name**, a dimmed one too, and does nothing more. Reopen closed tab also says which tab
  **(default)**.
- **Every name under an icon is whole.** That row has five, and six with Summarize or the dev console. With both, its seven are on two lines **(default)**. With six, on a phone under 364 dp wide and on one on its side they are
  Split, Site and Console there, still read out in full **(default)**.
- **Everything is one tap away**: there is no second level.
- **Back and Forward are not in it**: they float beside the bar whenever they are not on it.
- **A switch that is on has its icon on the accent.** It says no more than its name while it is just off, and otherwise On, On or Off for
  this site, or Paused under it. The full reason (the screen, Settings) is read out **(default)**.
- **Everything keeps its place**, folded or unfolded, whatever the bar has. The menu stands on the bar, so what
  comes and goes is above what stays **(default)**.
- **A new tab page has no page to act on**, so the page's icons and the switches are left out and Translate and Site settings are dimmed; the
  others are where they were **(default)**.
- **Split view** is dimmed where two pages do not fit (see *Split view*), and **Float** where a window over the page has no room, or on a new tab page
  (see *Floating tabs*).
- **On a phone on its side** the switches and settings share a row, or with six settings the switches and places, so that all of it fits. In another **short window** what is
  between the two rows of icons scrolls, starting at its end, and dissolves into the glass where there is more. Where the text is too large for all this, that
  part is a list, and the icons over it name themselves while held, as those under it do **(default)**.
- The star and the pin leave the menu open, to show the change. Everything else closes it.

### Reopening a closed tab

A regular tab that the user closes outside the tab switcher, with the strip's close control, the menu or a gesture, can
be taken back: a small glass pill beside Back and Forward shows the site's icon and **Reopen tab** for five seconds,
rising out of the bar and sinking back into it by itself **(default)**. With reduced motion it only fades.

- **It comes back as it was**: its page with its history, scroll position and form contents, its place, its group, pinned if it was, its split
  view where there is room for one, and on screen if it was. Usually the page was never gone and does not load
  again. One with media or a call, or closed while memory is short, comes back from its saved state and loads
  anew, as a suspended tab does **(default)**.
- **Holding the pill chooses where it comes back**: a small menu over it, under the page's address, has **Floating window**, over the page on screen, and
  **Split view**, beside it. The tab goes straight there, as it was, with the focus, and keeps its place in the strip, its pin and its group.
  - Beside a page it was in split view with before, it has its pane back. Otherwise it is the second one, or takes the place of the pane without
    the focus **(default)**. In the window it takes the place of a tab that floats, on that one's side.
  - The offer stays for as long as the menu is open. Closed without a choice, the pill has its time once more **(default)**.
  - What cannot be had now is left out: split view without room for two pages, a window without room for one. Over the new tab page that only took the place of
    the last tab there is nothing to stand beside, so holding the pill does no more than a tap **(default)**.
  - Assistive technology has both as actions of the pill. Reopen tab in the menu, held, only says its name and the tab's.
- **The menu always has Reopen tab**, which reads out the title of the one it would bring back, for the last 25 regular tabs
  that the user closed, in the tab switcher too, once its undo is over. It brings them back one by one, the last one
  first, each on screen, and is dimmed when there is none. Once the pill is gone, they come back from their saved state **(default)**.
- **A closed tab is closed** meanwhile: it is silent, not among the tabs and not saved. What brings it back is only in
  memory, so it is gone once Android or the user ends Fetch, and with Clear browsing data. Tabs that Back closed and new tab
  pages nothing was done with cannot be reopened **(default)**.
- **Private tabs never come back**, and in private browsing the menu has Close private tabs in its place.
- **Several closed in a row** come back one by one, the last one first, each with its own five seconds. The icon tells them apart.
- **Where Back and Forward are not floating**, as on the new tab page or with both on the bar, it stands in their place. A new
  tab page that only took the place of the last tab goes again as that tab comes back.
- **It is out of the way** with the bar's other company: while the bar is small or hidden, on typing, in the menu, sheets, tab
  switcher and Settings, and in fullscreen. Its time runs on; if some is left afterwards, it is there again **(default)**.
- **Its time follows Android's "Time to take action"** setting, and is fifteen seconds with a screen reader, which also
  announces it with the page's name **(default)**.
- **Never offered**: private tabs, of which nothing is kept, and in private browsing nothing at all; a new tab page nothing was done with; and a tab that Back left from its first page.

### Suggestions

While an address or a search is typed, up to five matching pages float on thick glass above the
editing pill, as wide as it is:

- **Only what is on the device**: pinned shortcuts, bookmarks and history. Nothing typed is sent
  anywhere until it is submitted, so there are no search suggestions **(default)**.
- **Nothing until typing starts**: a field just opened, cleared or still holding the page's own
  address shows no panel **(default)**.
- **Best match nearest the pill**, under the thumb. A whole address or title comes first, then
  the start of one, then the start of a word, then a match anywhere. Among equals, pinned and
  bookmarked pages start ahead of history, and frequent and recent visits count for more. A page
  shows once, and a site takes two places at most while others match **(default)**.
- Each row has the site's icon (or its host's initial), the title, the address and a mark for its
  source. A tap opens it. Above the keyboard in a short window, the best matches stay in view and
  the rest scroll.
- **A private tab** is offered shortcuts and bookmarks, never history, and shows no icon kept by
  regular browsing **(default)**.

### Gestures

What a gesture on the bar does can be changed in Settings › Toolbar. This is how they start:

- **Swipe left or right on the pill** moves to the adjacent tab, in the Compact tier and on the small bar of the
  Expanded tier (whose full bar has the tab strip) **(default)**. The pill stays put: the page's address slides
  out of it and the next tab's slides in from the side that tab comes from. The pages slide side by side under the finger,
  as in a phone's app switcher: the open one live, the next one as its last picture until it has
  drawn, both a touch smaller with rounded corners while they move. A drag that stops short springs back, and past the last tab the page only stretches.
  With reduced motion the pages stay put and the new one replaces the old **(default)**.
  - A phone's small bar is the full one again after the swipe. The Expanded tier's stays small, while the new page loads too, so
    the next swipe can follow; a tap or scrolling up brings it back as ever **(default)**.
  - In split view it goes from the focused pane's tab, in the strip's order, and does what picking that tab in the strip does: the one in the other
    pane gets the focus where it is, any other shows alone, and going back to either of the two brings the pair
    back. Only the addresses slide then, not the pages **(default)**.
  - It skips the floating tab, whose window stays as the page under it changes (see *Floating tabs*).
- **Swipe up on the pill** takes the page into the tab switcher under the finger, as does a swipe up anywhere on the
  Expanded tier's tab strip. A flick opens it at once (see *Choices*).
- **Hold the tab count** for a new tab in the mode showing.
- **Hold a tab in the Expanded tier's strip and drag it out** to put it beside the open page (see
  *Split view*). Let go where it was held, a small menu over it has **Pin tab** and **Close tab** **(default)**.
- **Hold a link or an image** for its menu (see *Links and peek previews* and *Images*).
- **Pull down at the top of a page** refreshes it. **Holding** the pull past that point for a
  moment turns it into a **hard refresh**, which bypasses the cache: a ring around the indicator
  fills meanwhile, then a second, firmer haptic and a "Hard refresh" label say so before the
  finger lifts. Pulling back up drops it. Once a pull has begun the finger moves only the indicator:
  the page stays still until the next touch. The pull can also do nothing (see *Choices*).
- **System back** goes back in the tab's history, then returns to the page a preview replaced, then closes a tab that was opened by
  another app (returning to that app) or by a link in another tab (returning to that tab)
  **(default)**, then leaves the app. It goes by the page touched last: in a floating tab's window it goes back in that page, and from its first page
  it parks the window. Predictive back previews each step as the finger moves, and
  springs back if the gesture is called off: a sheet or Settings draws back, the peek preview leans toward its link, a menu
  goes back toward the control it came from, a selection of tabs lets go of its bar,
  the tab switcher zooms part of the way back into the tab, and a page that will go back, or whose tab will close, leans a little away from the edge the
  finger came from **(default)**. Text selected in the page is let go of first. Leaving the app is Android's own preview. Ending an edit, a search
  in the page, a selection of text or fullscreen, or going up from a bookmark folder, has none. With reduced motion, menus and sheets
  only fade a little, and the page, the switcher and Settings stay put until Back goes through.

#### Choices

- **Swipe sideways**, one choice for the phone's bar and the unfolded small one: `Switch tabs` **(default)**, `Back and forward` or `Off`. In a left-to-right layout a swipe to the right
  goes back, and to the left forward, the other way around in a right-to-left one. Back takes the steps the
  floating Back does. No page slides in, as there is no picture of the one to come: the open page
  leans away with the finger as for system Back, and an arrow on a glass disc comes in from the edge it leaves,
  in the accent once letting go commits. Where there is nowhere to go the page only gives a little, without an
  arrow. With reduced motion the page stays put and the arrow fades in in place **(default)**.
- **Swipe up**, on the pill and the tab strip alike: `Drag to all tabs` **(default)**, `Show all tabs`, `New tab` in the
  mode showing, `Edit address`, `Toggle two rows` or `Off`. **Toggle two rows** switches the layout of the bar it is used on, the phone's or the
  unfolded one, as *Layout* in Customize toolbar does; a foldable's other bar keeps its own. On a phone on its side, whose bar has
  one row whatever the layout, it does nothing **(default)**. With **Drag to all tabs** the page goes into the tab switcher in the finger's
  hold:
  - From where the swipe turns up, on any form of the bar, the page shrinks and the end of it that the finger has stays
    under it, up and sideways. The other tabs' cards come in around it. They go by how far the drag has come, never by where
    the finger is, and stand still well before the page is in **(default)**.
  - The bar stays where it is and turns into the switcher's dock from there. A swipe that went
    sideways first still changes tab, goes through the history or scrolls the strip, whatever it does after **(default)**.
  - Letting go past 96 dp, marked by a haptic, or with a flick, opens the switcher; short of that, on the way back down, with
    a second finger or with Back, the page returns **(default)**. Either way it goes on from where the finger left it, at the
    finger's speed **(default)**. A fold, another page or leaving the app meanwhile puts the page back at once.
  - The new tab page follows as a web page does. Where no page can, with reduced motion or with text selected in the page, it
    is a plain `Show all tabs`. Swipes from Android's own strip at the bottom edge stay Android's.
  - In split view both pages go along, one beside or above the other as they were, and each lands on its own tab's card. The
    finger has the page it is over; of two above each other, the upper slides in under the lower where the screen ends. Let go
    early, both return to their panes. A page whose card is out of sight
    leaves the screen toward where that card is in the grid, and comes back from there **(default)**.
  - **On a phone held upright the upper half of the screen is split view.** As the finger, not the page, nears the middle,
    the half shows in outline. Once the finger is over it, that is thick glass with a line in the accent, the page
    in hand draws in to 132 dp wide with **Split view** on a small glass pill over it, the cards dim and sink a little, and a
    haptic says so. Let go there, the page lands in that half, and the tab to go beside it is chosen (see *Split
    view*). Back below 54% of the height it is the switcher again, and further down the page returns, with a haptic
    as the half lets go. A flick is always the switcher, however far it goes: a fast finger is only taken once it slows down or
    rests. A new tab page can go there too. There is no such half in a split view or with
    reduced motion **(default)**. A phone on its side and a large screen have their targets at the sides instead.
  - **The middle of that half's top is a floating window** (see *Floating tabs*). Once the finger is in the upper half, a smaller shape shows inside
    its outline. With the finger above 32% of the height and within 28% of the width from the middle, that takes the glass, the line and the shape
    the window will have, the half steps back, and the pill says **Floating window**, with the same haptic. It lets go
    a little further out, and is then the half again. A new tab page has the half alone **(default)**.
  - **On a large screen and on a phone on its side, the sides are split view and floating windows**, where they are for a tab dragged out of the strip. From 70% of the height up, both
    halves show in outline, with a slim glass tab with the window's icon at the middle of either edge. With the finger above 58%, and further than 20% of the width from the middle, that half is
    split view; within 88 dp of an edge, or of a camera's cutout there, in the middle 44% of the height, it is a window at that side. The one the finger is over fills with glass, as on a phone, and
    the others step back. The middle is the switcher's all the way up. On a phone on its side, whose bar is over both halves,
    a side also takes 64 dp of the finger's way toward it, so that straight up is the switcher from anywhere on the bar **(default)**. Let go at a side, the page goes there, and the tab to go beside or behind it is chosen
    from the cards on the free side, on a large screen too, where every other way in takes the tab shown last **(default)**.
- **Swipe up and hold**: the same choices, `Off` **(default)**. It acts as long after the touch as Android has a
  hold take, as holding the tab count does, once the finger has rested for half that time past where letting go would
  commit, with a firmer haptic; letting go sooner is a swipe up. It never waits for the finger to lift, and a finger that
  creeps on a little (24 dp in that half) still rests. While it is off, resting makes no difference. It is off, and muted in
  Settings with its choice kept, on a bar whose swipe up is `Drag to all tabs`, which it does not offer itself. Whoever chose a
  hold before that was the default, and no swipe up, keeps `Show all tabs` and so the hold **(default)**.
- **Swipe down**, on the pill and the tab strip alike, and anywhere on a card of two rows, on its buttons too: `Off`
  **(default)** or `Collapse bar`, which gets the bar out of the way at once as scrolling down does (see *Scroll collapse*), wherever the
  page is. It commits past 32 dp, marked by a haptic, or with a flick. A foldable has one choice for both its bars. On a new tab
  page and on a bar that is collapsed already it does nothing **(default)**.
- **Unfolded gestures**: on a foldable, a swipe up and a swipe up and hold can each do something else on the
  unfolded bar. Both start as `Same as above`, which follows the choice for the folded one.
- **Hold the tab count**: `New tab` in the mode showing **(default)**, `New private tab`, `Close tab` or `Switch private mode`,
  which goes to the private tabs, opening the first one, or back to the regular ones, or `Off`. Close tab closes at once, as
  the menu's row does, and can be taken back the same way (see *Reopening a closed tab*).
- **Hold the address** and **Double-tap the address**: `Off` **(default)**, `New tab` in the mode showing, `Copy address`, `Reload`, `Bookmarks`,
  `History`, `Share`, `Desktop site` or `Home`. They are on the full bar in either tier, as the mini-pill has a choice of its own, and what
  needs a page does nothing without one. New tab on a new tab page not used yet stays on it and opens the address **(default)**. Only while double-tap is on does a single tap wait a moment to open the address.
- **Hold the menu button**: `Off` **(default)**, `Toggle two rows`, as with a swipe up, or any of what holding
  the address can do. It is on the full bar in
  either tier and layout, whatever has the address's place meanwhile. What has nothing to act on, such as Reload on the
  new tab page or the rows of a phone on its side, leaves the button to its tap.
- **Hold any other button**: chosen with the buttons themselves (see *Holding a button*).
- **Hold the small bar**, the mini-pill of either tier: `Off` **(default)**, `Edit address` or any of what holding the address
  can do. **Edit address** opens the field with the keyboard straight from the small bar, whatever the page. With the others the bar
  stays small **(default)**, but for `New tab`, which opens with the address ready, and `Reload`, `Desktop site` and `Home`, whose fresh load brings it back as every load does. A tap still
  brings it back, as does letting go of a hold while this is off or has nothing to act on.
- **Pull down the page**: `Refresh` **(default)** or `Off`. The tab switcher, once a choice here, is the swipe up's; whoever had
  chosen it has Refresh **(default)**.
- An address copied in a private tab is marked sensitive, so Android's preview and keyboards leave it out.
- A drag along the pill whose gesture is off does nothing, rather than counting as a tap on what is under it.
- Assistive technology is offered what each gesture does as an action, and nothing for one that is off.

### Links and peek previews

Holding a link in a page opens a thick-glass menu at the finger, under the link's own address:
**Peek preview**, **Open in new tab** (behind the page, with a note that says so), **Open in split
view** (wherever two pages fit), **Copy link** and **Share link**. A link that is no web page (`mailto:`) can
only be copied or shared **(default)**.

A **peek preview** shows where a link leads without leaving the page:

- It is a window floating over the page, which stays in sight, dimmed. It grows out of the link and shrinks
  back into it. On a phone it takes nearly all the room, on a wide screen it is as wide as a page needs to be
  **(default)**.
- Its controls stand outside it, where a thumb is: close, park, the site's host with its security state, share (where there is
  room), split view (wherever two pages fit), a [floating window](#floating-tabs) and expand. They are a row under the window, or a column beside it on a phone held
  sideways, which leaves the site out where the keyboard takes its room, and the browser's own bar makes way for them. A line along the window's top shows it loading.
- **A tap on the site** opens a small menu over it, with the page's whole address, **Copy link** and **Share link**. A small arrow
  beside the host tells of it, and TalkBack has both as actions of the site **(default)**.
- **Share** hands Android's share sheet the address and title of the page the preview shows by then, and the preview stays open under it. It
  is a button of its own on a large screen and on a phone held sideways. On a phone held upright a fifth button would leave too
  little of the site to read, so it is in the site's menu alone **(default)**. On a page that is not on the web, both are dimmed.
- The page in it is live: it scrolls, and every link in it opens in it, those for a new tab too **(default)**.
- **A page that opens a window of its own**, as for signing in, needs to stay for it to report back to. So the preview becomes a new
  tab, just as if expanded, and the window opens from there **(default)**. That is so whatever expanding is set to do: the page
  the preview was over stays, one Back further. Only a tap on the page does it, never the page alone.
- **Expand** has the window grow into the whole page, exactly as it is, scrolled and filled in, without
  loading it again, while the preview's site turns into the bar's address, in whatever form the bar has. It takes in the status bar as it
  grows: that turns to the page's color along with the window, and the clock and icons once the window is behind them **(default)**. **Open in split
  view** keeps the page beside or below the one it came from: the window makes way for it, and the bar stays with the page
  the link was in.
- **Open in floating window** has the preview turn into the floating tab's window, exactly as it is, over the page it came from. It is
  a tab after that one, has the focus, and its site turns into the bar's address. On a phone held upright one button stands for both:
  a tap floats the preview, and holding it opens split view. Everywhere else each has a button. A tab that floats already, parked or
  not, goes back among the tabs, still open, and the new window stands on its side. That is so for a link held in the floating window
  too, which leaves the page under it where it is **(default)**. Where a floating tab has no room, there is no such button.
- Expanding **opens a new tab (default)** or **replaces the current tab**, as chosen in Settings. Holding the button
  does the other one, and the button and its hold are named after what each does.
  - **A new tab** joins the others once the bar is in place: the tab count goes up, or its chip comes in, in sight
    **(default)**.
  - **Replacing** keeps the tab, with its place, group and pane. Back returns to the page the link was in, as it was, and
    Forward does not lead to the preview's page again **(default)**. That page stays open out of sight, as a tab behind would, one to a
    tab; when memory is short, it plays or records something, or the tab is closed for good, only its history is kept, and it loads again when gone back to. A
    sign-in window and its page stay open for each other, unless one records. Both pages
    are in the tab's own history once it has been suspended or restored, and that page then comes back at its top.
- **Close**, a tap outside, Back or a swipe to a side on its controls dismisses it. **Park**, a swipe up or down on its controls,
  or a pull on the page where it cannot scroll any further, down at its top or up at its end, puts it aside (see *Parked
  previews*). Only the button expands it. The window follows the finger, a haptic tells once letting go will do something, and it springs
  back if it is let go early. Between up and sideways, a swipe parks, which loses nothing. A pull within half a second of the page scrolling
  is left to the page **(default)**.
- **A page that closes itself** closes its preview, open or parked, if the link asked for a new tab: a tap on it would otherwise have
  opened a window that may do so. A preview of any other link, a held one included, stays, as a tab of the user's own does. So does one that has been
  expanded, unless its page was done before that: then no tab opens **(default)**.
- Closing a preview while typing in it closes the keyboard, so the bar is back at once. Expanding it leaves the keyboard up.
- A dismissed preview is in no tab and not in History. The site itself has been visited, though:
  its cookies are kept as any page's are, and links to it show as visited **(default)**.
- With reduced motion it only fades.
- From a private tab the preview is private too. A link copied from a private tab is marked
  sensitive, so the system's clipboard preview hides it.

#### Parked previews

A preview can be put aside to read the page under it and come back to, without loading again. It shrinks into a glass pill above the
bar with the icon and the name of its site, and stays there until it is brought back or closed.

- **A tap brings it back** as it was: loaded, scrolled and filled in. It grows out of the pill, over whatever tab is on screen by then, and one
  that is caught on its way into the pill turns around there. **A swipe to a side on the pill closes it**. A screen reader is offered both as
  actions, and announces the pill once, as the preview is parked.
- **Holding it** opens a small menu over it, with the page's whole address: **Open in floating window**, **Open in split view** (each where there
  is room), **Open in new tab** and **Close preview**. The page goes there at once, without the preview coming back first, as a tab
  after the one on screen, and does not load again. A screen reader has them all as actions of the pill.
- **Where it is**: across from Back and Forward on the same row (beside them while a floating tab's window is out at a side), at the end of the bar on a phone and over the address unfolded, with split view
  as without. An offer to reopen a tab stands between them, and the pill is only the icon where that leaves too little room for a name, or beside the pill of a [window at the top](#floating-tabs). The media
  controls are in the bar and take nothing from it **(default)**.
- **Over a collapsed bar** it stays, as the icon alone, on the mini-pill's row and as high as that: right beside it, always with the same gap. A
  mini-pill at a side keeps its corner and has it on the inner side, toward the middle of the screen: left of one at the right. One in the middle has it on the side it
  has over the full bar, and stays there, with less of a long address on a narrow phone. Where the bar hides, the icon is in its place **(default)**.
- **It stays from tab to tab**, and when the tab it came from closes **(default)**. It makes way for what is over the page, as Back and Forward
  do: the menu, sheets, typing an address, Find in page, the tab switcher, Settings, the page's keyboard and fullscreen.
  Parking a preview while typing in it closes the keyboard, so the pill is there at once.
- **One is parked at a time**, for regular and for private browsing each. Opening another preview hides the pill for as long as that is open,
  and only parking that one replaces it: with links previewed when tapped, a tap in the page would otherwise lose what was put aside **(default)**.
- **A private preview** is only ever shown in private browsing, and closes with the last private tab.
- **Its page is out of sight** meanwhile, and stands still as a tab's in the background does: its scripts, sound and video go on when it is back,
  and what it would ask comes then. Only a call goes on. A question, a sign-in prompt or a permission it had already asked for waits, with a
  dot on the pill to tell. It can open no window or tab and start no download, as a tab in the background cannot;
  a link that turns out to be a file still downloads, and the pill goes **(default)**.
- **It is not saved**: it is gone once Android or the user ends Fetch, and is not in History. While memory is short its page may close, as
  a background tab's does, and then loads again as it comes back, where it was. That never happens to one that is open.
- With reduced motion, window and pill only fade.

**Preview links when tapped** (Settings, off **(default)**) has a tap open the preview too, for **Links to other
sites** or **All links**. A site is its registrable domain, so `news.example.com` and `example.com` are one.
While it is on, the held link's menu starts with **Open link**, which follows it in the tab as usual.

- **Counts as a tapped link**: a finger on an ordinary web link, once the page has had its say. That includes
  links that ask for a new tab, as many sites mark every link that leaves them so **(default)**.
- **So does a link the page opens itself**, as sites do whose whole card works like its link: right at a tap on the link, or on the card around it,
  a script opens the link's address in a new window that it says it wants nothing more from (`noopener`). No sign-in that reports back
  opens like that. In a preview such a link stays in the preview, but there only a tap on the link itself counts, not one on its card **(default)**. In any doubt it is a tab: for a window with a size or a name, a tap on a button, in a
  form or in something nearly as tall as the screen, a script that takes its time, and a page or an ad blocker with a `window.open` of its own.
- **Goes through untouched**: forms, scripts, redirects, any other tap the page handles itself, buttons inside a link, links to
  another place in the same page, links within a site that hide the page they are on (`noreferrer`), downloads the page marks as such, links that belong to an app, and links into a
  window the page has named or stays in touch with, as sign-ins use. A link that turns out to be a file downloads, and its
  preview closes.
- Private tabs do the same, in private browsing.

**A page's link stays the page's**, wherever it opens: in a new tab, split view, a preview, or in place of an app that did
not take it. The site it leads to is told where the user comes from as far as the page allows, and gets the cookies it
gets for links from there, never those it keeps for addresses the user goes to themselves. What the user types, picks or
searches for, and links other apps send, are the user's own.

- **A link that asks for a new tab** loads in it exactly as the page asked, a form's contents and `noreferrer` included. A
  window a page opens can answer the page, as sign-ins use.
- **A window that closes itself**, as a sign-in does when it is done, takes its tab with it, and the page that opened it is
  back, as with Back. If the user is in another tab by then, they stay there. It is not offered to be reopened **(default)**.
- **A tab that only led to a file** closes by itself, however it was opened: by a page's link, held or tapped, by another app, or for
  an address typed in a new tab. It goes as the download starts, or once the user has said no to it **(default)**: until then the question
  stands over it.
  - The tab it came from is back if it was showing, or else the one shown last. For another app's link that means that the user stays in Fetch, where
    the bar tells of the download, and that no private tab comes up **(default)**. Without any other tab there is a new tab page.
  - The download goes on. If it was the last private tab, a private new tab page takes its place, as private browsing would otherwise
    end, and its downloads with it **(default)**.
  - It is not offered to be reopened, and is not in History.
  - A tab that has shown a page or has one to go back to stays, and so does a pinned one.
  - One that is out of sight by the time the file answers asks when it is next shown **(default)**.
- **A window that is used again** comes to the front, as when the user taps "Sign in" a second time and the site sends its open window to another address or
  asks for it to be shown. Only the page that opened it can do that, while the user is looking at that page with nothing over it, and right after their tap
  there. When in doubt nothing moves **(default)**, as when a page only asks for another
  site's window to be shown: that can't be told from the window asking for itself. A page never pulls the user away from another tab, the address they are typing, the switcher or a
  preview. In split view the window comes up in the pane it is in. A window cannot bring up its page, but closing itself returns there.
- **A preview that replaces such a window** is the user's own page. Back returns to the window, or, if it was done meanwhile,
  to the page that opened it.
- **No page can close a tab of the user's own**: one with an address they typed, picked or searched for, a link they held or
  another app sent, a kept preview, or a tab that came back after a restart or being suspended. Typing an address in a
  window a page opened makes it theirs too. Previews go by the same rule: only that of a link that asked for a new tab closes with its page
  (see *Links and peek previews*).
- **A window opened empty**, as sites do while they work out where to send it, is a tab once it has an address. One that has
  none after thirty seconds, or whose page has gone on, closes without ever having shown **(default)**. It can only be sent to
  the web or to an app, and what a page writes into it itself is not shown.
- **In a preview** a link that only asks for a new tab opens in the preview. Any other window has the preview become a tab: one a script
  opens, a link into a window with a name or one that may answer (`rel="opener"`), a form for a new window, and a link for a new tab in
  another site's frame. When in
  doubt it is a tab too **(default)**: an extra tab is easily closed, while a sign-in without its page is lost.
- **A held link** says where it was unless its page forbids that: Fetch cannot see a `noreferrer` on the link itself, so
  the other site may learn the page's site, though never its address unless the page allows it **(default)**.
- **A link opened behind the page** loads when it is first shown. If its page is gone by then (the tab closed, suspended or on
  another page), the site is told nothing and takes it for a link from elsewhere, which can mean signing in again **(default)**.
  So is a tab that comes back after a restart before it had ever loaded.
- **A link in another site's frame** is that site's, never one of the page around it.

### Images

Holding an image opens the same menu, under the image's description and address: **Open image in new
tab** (behind the page), **Copy image**, **Copy image address**, **Save image** and **Share image**,
which hands over the picture itself, not its address. An image that is part of its page (`data:`,
`blob:`) has no address to open or copy, so it offers only the other three **(default)**.

- **An image that is a link** has a switch at the top of the menu, **Link** and **Image**, and shows one
  set at a time, the link's first **(default)**: both at once would fill a phone's screen.
- **Not images here**: a video, an audio player, a drawing (`<canvas>`, inline SVG) and a picture a page
  shows as a background do nothing when held, or offer their link's menu if they are in one. A page that
  handles the hold itself keeps it, as for links. Held inside a peek preview, nothing is offered.
- **The picture is asked for again**, as the engine gives out neither the one it has drawn nor its bytes
  ([ADR 0001](decisions/0001-engine-geckoview.md)). A private tab's request stays in private browsing.
  Cookies go along only to the page's own host, or one directly above or below it, and a site is told the
  page's origin, never its address **(default)**. A picture that another site only gives to people
  signed in there may therefore be refused. `file:`, `content:` and the engine's own addresses are never
  read, a redirect cannot lead to them, and a page from the internet cannot have Fetch ask an address on
  the user's network.
- **What arrives decides** the type and the extension: a file's first bytes, not what the page or the
  site calls it. Anything that is no image is refused, such as a sign-in page.
- **Save** is a download like any other, with its question, notices and list (see *Downloads*).
- **Copy and Share** take pictures up to 32 MB. The app that gets one may read that one alone. From a
  regular tab it is a file in Fetch's cache, deleted with the history, or at the first launch a day or more later. From a private
  tab it is only ever in memory, marked sensitive on the clipboard, and gone when private browsing
  ends, so it can no longer be pasted then **(default)**.
- A picture that takes over a second says so, and one that cannot be had says why in a toast, leaving
  nothing behind. A share still on its way is dropped once its tab is no longer on screen,
  in either pane of split view, and a regular tab's copy or share when the history is cleared.

### Scroll collapse

How the bar gets out of the way while a page scrolls down is a setting, `CollapseStrategy`:

| Strategy | Behavior |
| --- | --- |
| `Center` **(default)** | Shrinks to the mini-pill at the bottom center. |
| `Side` | Shrinks to the mini-pill at the bottom corner on the thumb's side. |
| `Hide` | Slides off screen until the page scrolls back up. |

**Expand only on tap** (off by default) keeps a collapsed mini-pill small while the page scrolls
back up: only a tap, the top of the page or the page's own request brings Browsing back. A hidden
bar (`Hide`) has nothing to tap, so it always comes back on an upward scroll.

**A page that scrolls itself**, however long after it has loaded, leaves the bar as it is until the user has first touched the page or scrolled
it in any other way.

**Collapsed by a swipe down** (see *Gestures*), the bar goes the same way and comes back the same ways. It stays collapsed on a page at
its top, until the page is scrolled down and up again. A page at its top may have nowhere to scroll, so there a drag down on the
page (24 dp), or a turn of the wheel, brings a hidden bar back, even if the page takes the touch for itself **(default)**.

### Scroll to top

On a long page, a small round glass button takes it back to its top.

- **It comes and goes with the bar** while the page is a screen or more down **(default)**: scrolling back up brings both, and scrolling down
  takes both away. With *Expand only on tap*, scrolling back up brings it
  beside the small bar, outside a parked preview and a window's pill, and it rises with the bar as a tap expands that. Without room there it stays
  as high as over the full bar **(default)**.
- **It stands across from Back and Forward**, over the bar's other end. A parked preview and a window's pill there move
  inwards for it and back. Where they don't all fit, or it is on the side of Back and Forward, it has a row of its own above them.
- **In split view** it acts on the page with the focus and stands over that pane, at the foot of the upper one of two. A floating window's own page
  has none; with a window at a side, the button is at the other.
- **A tap scrolls smoothly**, however long the page is, and at once with reduced motion. The bar is back at the top, and pulling down refreshes as ever.
- **It is out of the way** on typing, in Find in page, with the page's keyboard, in the menu, sheets, tab switcher and Settings, and in fullscreen.
- **The page is not laid out anew** for it: what is fixed to the page's foot may be under it.
- Pages that scroll only a part of themselves have none, as the engine does not say where they are.
- There is no setting for it **(default)**.

### Tab switcher

A **grid** of tab cards, anchored to the bottom so the newest tabs and the New tab control
sit under the thumb: two columns on a phone, and as many more as keep each card at least
180 dp wide, up to four, on an unfolded Fold or a tablet. The cards **fill it from the bottom left**, to the right
and then upward: the pinned tabs first (see *Pinned tabs*), then the others from the newest to the oldest **(default)**. So a row that
is not full is at the top, or right below a group, with its gap at the right. Private tabs lie the same way, and so do the cards to choose from for a split view or
behind a floating tab. A short set leaves the top empty
rather than growing its cards. A long one opens at its bottom, or as far up as it takes to have the active tab's card in sight. As tabs come and go, the cards
before them stay where they are and those after them move up or down. Cards close by swiping sideways or with their close control.
A swiped card fades out from where it was let go. A card keeps its page's picture through every change around
it, and until a newer one is there; only a tab without a picture shows its site's icon and host instead. A picture
that is still being read, as after Android ended the app, leaves its place plain for that moment **(default)**, and so does a site's icon that Fetch let go of to free memory.
Private tabs are a separate set in the same switcher, visually distinct. In the Expanded tier
the tab strip slides off the bottom edge as the switcher opens and back up as it closes. Dragging a page
up from the bar opens it with the page under the finger all the way (see *Gestures*). It also has the cards to choose from for a
split view (see *Split view*).

**Back and Forward** fly out past their screen edge as the switcher opens and back in as it closes, in step with it:
under a finger that has the page or a Back gesture, and turning back with it midway **(default)**. A plain swipe up sends them off
from where it lifted them to. They come back as the buttons of the page being returned to, or not at all where there is no
page to go back in, such as the new tab page. With reduced motion they fade in place.

- **The controls in the top corners** (Select, and Close all) lie flat on the background until cards come
  under them, and only then on glass. Holding any of the switcher's icon buttons shows its name.
- **Close all** is a red icon alone at the top right, for the set showing. Regular tabs can be brought back
  from the undo bar for a few seconds, all at once and as they were, and one by one from the menu after that; closing several private tabs asks
  first, as they never come back **(default)**. It leaves pinned tabs open (see *Pinned tabs*).
- **Selecting tabs** starts by holding a card or a group's header, or with the button at the top left. Dragging
  on from the hold selects every tab up to the finger, in the order the grid fills up **(default)**, the grid scrolling by itself near its
  ends; taps then choose more or fewer. The dock turns into a bar that offers Select all or Deselect, Group (a new
  group, an existing one, or out of theirs), Pin or, with only pinned ones chosen, Unpin, Bookmark (web pages not bookmarked yet), Split and Close. **Split** opens a split view and takes
  exactly two tabs, in the order they were chosen or, for those of one drag, in the order the grid fills up. It is dimmed otherwise, and where two pages do
  not fit **(default)**. The switcher closes into the two panes, which take the place of the pair the set had; no tab moves and groups stay
  as they are. Back ends the selection before it closes the switcher.
- **Tab groups** gather tabs of one set under a color and, if wanted, a name
  ([ADR 0007](decisions/0007-tab-groups.md)). In the grid a group is one card, tinted in its color, with its
  name on a colored tag and its tabs' cards on it. It takes the grid's whole width, on
  phones and tablets alike, with its tabs in as many columns as the grid has. They fill it from the bottom left as well, under the header **(default)**, and what comes after a group starts a row of its own above it. Its header folds its tabs away; the tab on screen stays in sight, and a header in a long grid stays under the finger. The header's button changes the name and
  color, or ungroups the tabs, which stay open. A link opened from a grouped tab joins its group
  **(default)**, and a group ends with its last tab. Private groups are never saved.
- **A floating tab's card** has a small window badge, and choosing it brings its window out. It stays in sight in a folded group
  (see *Floating tabs*).

### Pinned tabs

A tab can be pinned, to keep it at hand and open ([ADR 0009](decisions/0009-pinned-tabs.md)). That is one thing: there
is no separate way to lock a tab. It is told apart from the menu's *Pin page*, which puts a page on the new tab page, by its
name, **Pin tab**, and an icon of its own.

- **Where to pin**: hold a tab in the switcher, and more with it if wanted, then Pin; or hold it in the tab strip and let go.
  The same places unpin it, and so does the pin on its card in the switcher. Assistive technology has it among the tab's own actions. It is
  not in the menu.
- **In the tab switcher** all tabs are one grid, with the pinned ones at the bottom: the first is at the bottom left, and the others follow right after them. Their cards are like the others', but
  a pin has the close button's place, and a tap on it unpins the tab. A swipe closes the card as ever, and so does Close once it is selected.
- **In the tab strip** they are at the left, before all others, and only their site's icon shows, without a close control.
  *Pinned tabs as icons* in Settings › Toolbar, on at first, gives them their titles back, after a small pin. They scroll along with the
  others, so that many of them leave a narrow strip its room **(default)**. In split view the icon has Exit split view beside it.
- **They come first** wherever tabs have an order, such as a swipe on the pill. One newly pinned goes after the others that are, and one
  unpinned before all that are not, or after those from the switcher, where that is next to the pinned ones: the last of them stays under
  the finger, and another only makes way for those still pinned **(default)**. Tabs cannot be reordered by hand, so there is no dragging one across the border.
- **They stay open** when many tabs close at once. Close all keeps them, and the undo bar says how many; with nothing else open it only
  says that they stay. Closing selected tabs with pinned ones among them asks first, naming how many, and can keep those. Closing one by
  a swipe, its menu or a gesture is as with any tab, and so is bringing it back. A window that its page would close stays too
  **(default)**.
- **In no group**: pinning takes a tab out of its group, and grouping a pinned tab unpins it **(default)**.
- **A link opened from one** opens beside the others as an ordinary tab, before all that are not pinned, and Back from
  there returns to it. A tab pinned after a link opened it is the user's own: Back from its first page no longer closes it **(default)**.
- They can be a part of a split view or float in a window, and are suspended as any tab is. Should Close all leave only the floating one, it fills the screen. They are saved, and pinned again after a restart.
- **Private tabs** can be pinned as well, for as long as private browsing lasts: Close all and Close private tabs close them too, the first
  asking as ever, and nothing of them is saved **(default)**.

### New tab page

Clean: the **stacked wordmark** (the app icon in use over the "Fetch" lettering), **pinned
shortcuts** in a grid, and the bar in Editing state ready for input. No
feeds, news, sponsored tiles or suggestions from the network. Shortcuts are added from the
menu ("Pin to new tab page", or "Unpin from new tab page" for a page that has one) or the grid's `+`
tile; a private tab's page can be pinned too, as it can be bookmarked **(default)**. Holding a shortcut lifts it with a haptic:
let go where it is, it opens to be edited or removed; dragged, it takes another place, the others making
room as it passes them and the page scrolling by itself near its ends. The order is kept once the finger
lets go; Back, a second finger or a fold calls the drag off **(default)**. Assistive technology moves a
shortcut with "Move earlier" and "Move later" instead. An edited shortcut keeps its place. With reduced
motion the others change place at once. A private tab shows no shortcuts, only what private browsing keeps
**(default)**.

A shortcut shows its site's icon, or its first letter while Fetch has none. Fetch never goes online for
one: the letter stays until the site is opened in a regular tab. The icon may come from where the site
itself sends its visitors (`https`, with or without `www.`, `m.`), never from another site that the address
redirects to **(default)**.

**Home** shows the new tab page in the tab that is open, from the menu, a button on the bar, or a hold or double tap that is
set to it. It is on no bar until the user puts it there, and has no address to choose:

- No tab opens or closes. A private tab gets the private page, and the tab keeps its group and, in split view, its pane.
- The page left is a step back, even one never touched, and Forward goes to the new tab page again. That holds after a
  restart too. A page that was still to come is given up.
- The address waits for a tap, so that the shortcuts are in full view and one Back returns to the page **(default)**.
- On a new tab page it is dimmed.

**A new tab page that is open is used again.** Asking for a new tab, from the menu, the bar, a gesture, the tab
strip or the tab switcher, shows the one that is there instead of adding another, with the address ready
**(default)**:

- Regular and private tabs each have their own.
- It comes in just as a new one would and moves to the end of the tabs. Already on screen, in either pane of split
  view, it stays where it is.
- Only a page nothing was done with counts: not one with an address on its way, or with a page to go back or forward
  to. A tab whose first page failed keeps that address, so it is not one either.
- One in a tab group, pinned, or in a split view that is out of sight, stays there, and a new tab opens outside. Of several, the
  last is shown, and none is closed.
- A tab closed in the switcher that Undo can still bring back is never the one shown.
- Links, links from other apps and split view open tabs of their own as ever.

### Bookmarks and History

Every sheet the menu opens closes with Back, a tap outside or a swipe up or down: from its header, or
from its content once that is at the end being pulled against **(default)**.

**In the Expanded tier these sheets are windows at the side** (Bookmarks, History, Downloads and Site settings), the
page in sight beside them, undimmed. Compact keeps them at the bottom, across the screen.

- **Side**: the URL pill's, so within reach of the thumb that opened it. With the bar in two rows, the half of the screen
  the menu button is in **(default)**. All of them open there, from a button or a gesture elsewhere too.
- **Size**: 46% of the width, but 360 to 420 dp, about a phone's **(default)**. It fills the height between the status bar
  and the browser's bar, which stays in sight, clear of both; Site settings is only as tall as its content, just above the
  bar. While the keyboard is up it stands on that instead.
- **Coming and going**: it slides in from its side, and back there with Back or a tap outside it. A swipe up or down
  closes it, as in Compact. The tap that closes it does nothing in the page or the bar **(default)**.
- **Parking**: pushed out over its side, it stays at the edge as a short handle with its icon, and the page and the bar are
  in use again. Pulling the handle, or a tap on it, brings it back with the same folder, search and place in the list. The push
  starts anywhere on the window's background, its headings and the empty room in a list among it, but not on the rows, which
  have sideways swipes of their own.
  - A swipe up or down on the handle closes it. Back is the page's while it is parked **(default)**.
  - One is parked at a time: opening a sheet from the menu takes the place of a parked one, or pulls out the same one.
    Site settings follows the open tab's site, and closes on a page that has none **(default)**.
  - The handle steps aside for the menu, typing an address, Find in page, the tab switcher, a link's preview, fullscreen
    and the page's keyboard, and is back after **(default)**.
  - Assistive technology can park it from its title, and pull it out or close it from the handle.
- **Folding and unfolding** turn one into the other with the same folder, search and place in the list. A parked one stays
  parked; in Compact it comes out as the sheet there, which cannot be parked again **(default)**.
- Over a split view it covers the pane on its side, whichever has the focus **(default)**.

These and Downloads share one layout **(default)**: rows on groups of tiles, let into the sheet's thick glass;
what is used every day in a dock at the sheet's foot, within the thumb's reach (search, the way back out of a
folder, Add); and what is not at the top (a menu, Clear browsing data). A list dissolves into the glass at its
ends. Rows make room and close up as others come and go. With reduced motion things fade, and nothing slides.

Two sheets opened from the menu:

- **Bookmarks**: search, the open folder's folders (two beside each other where the sheet is wide enough) and then its
  bookmarks, each by name, and a
  dialog to add, edit or delete a bookmark. Each bookmark can be pinned to the new tab page
  from the list or the dialog **(default)**.
  - **Folders nest** to any depth. A tap opens one, coming in from the end, and the path under its name, Back or the dock's
    arrow leads out again, before Back closes the sheet. A folder can be added, renamed, moved with all
    that is in it (never into itself) and deleted. A bookmark's dialog chooses its folder, or
    makes a new one on the way **(default)**.
  - **Deleting a folder deletes what is in it**, once a dialog has said how many folders and bookmarks
    that is; an empty one goes at once. Shortcuts pinned to the new tab page stay **(default)**.
  - **Search** looks in every folder, folders' names included, and says where each match is. In a folder,
    Back leaves the results for that folder first **(default)**.
  - **Import and export** go through Android's document picker, from the sheet's menu: the HTML file other
    browsers read and write, or Fetch's own JSON, which has everything
    Fetch stores ([bookmark files](bookmark-files.md)). An import adds to what is there, joins folders of the same
    name, skips addresses their folder already has and anything that is not a web page, and says how many
    of each. It is all or nothing, and can be cancelled **(default)**.
- **History**: one entry per page at its latest visit, grouped into Today, Yesterday and
  Earlier, each with when it was, then its address; with search, delete by button or swipe, and **Clear browsing data**: history
  alone, or everything (history, the engine's cookies, site data and cache, site settings
  and finished downloads). Either also clears pictures kept for sharing and cached site
  icons, but for the icons of open tabs' and pinned shortcuts' sites, and closed tabs can no longer be reopened. Open
  tabs and pinned shortcuts are never cleared themselves **(default)**.
- Both lists show each site's icon, or its host's initial when Fetch has none.

### Pages on the home screen

**Add to Home screen**, in the menu under the word Shortcut, has Android put an icon for the open page on the device's home
screen, once the user agrees. It is apart from Pin, which is for Fetch's own new tab page.

- **The icon** has the page's name and its site's icon on a light ground, or the name's first letter while Fetch has none,
  and fills whatever shape the launcher gives it.
- **Tapping it shows the tab that has the page open**, as it was left, or else opens the page in a new regular tab
  **(default)**. A suspended tab counts, and one in a split view or a folded group comes up in it. Whatever Fetch had open
  makes way, as for a link from another app. Those links still always open a new tab.
- **The page is its exact address**, whatever is after `#`. Of several tabs with it, the one used last is shown **(default)**.
- **Private tabs are left out**: the action is dimmed in them, and an icon neither shows one nor tells of one. With private
  browsing on the screen, it leads to the regular tabs **(default)**.
- **Only the launcher can use it.** Another app can't have an open tab shown this way, nor find out that there is one.
- With a launcher that takes no icons from apps, the action is left out. Changing Fetch's app icon leaves the pages' icons alone.

## Responsive tiers

Fetch has exactly **two tiers**, picked from the window's width, height and aspect ratio and
from Jetpack WindowManager's `FoldingFeature`
([ADR 0003](decisions/0003-responsive-tiers-and-ergonomics.md)):

| Tier | Where | Layout |
| --- | --- | --- |
| **Compact** | Phones, the Fold 7's cover screen, short or very narrow windows | The floating bottom pill above **(default)**, or two rows on one card: the address over a row of buttons. |
| **Expanded** | The Fold 7 unfolded, tablets, wide windows | One row at the bottom: a slim detached URL pill (the site's icon, host and menu) on the **Right (default)** or **Left**, and an inline tab strip filling the rest **(default)**. Or two rows on one card as wide as the window: the tab strip over the address. |

- **The tab strip** lists the tabs of the set showing, the active one raised in the accent
  (the private accent for private tabs) on an accent-washed backing that slides from tab to
  tab as a segmented control's does, lifting behind the tabs with a soft shadow while it
  moves (tabs show no press tint of their own), each with its site's icon (its host's initial
  when it has none) and title, which fades out where its room ends, and ends
  with New tab, a plus over the strip's end that tabs slip under through a feathered blur.
  Regular and private tabs switch in the tab switcher. Tabs share
  the strip's width down to a minimum, then it scrolls, always keeping the active tab in
  view. As tabs open, close and fold away, the others take or give up the room in one movement, and a tab's
  close control stays at its end throughout. Each tab is one surface that selects it, with a circular close control over its end
  while it is wide enough; the active one always has it **(default)**. A swipe up anywhere on
  the strip opens the tab switcher; a sideways drag scrolls it. While editing, finding in the
  page or collapsed, the strip steps aside and the URL pill behaves as in Compact, on its side
  of the row, except that the address field opens in the middle of the row; a swipe up on it
  opens the tab switcher.
- **Two rows on a phone** (*Layout* in Settings › Toolbar › Customize toolbar) gives the address a row of its own over a row of
  buttons, on one card of glass as wide as the pill. There are no tabs on it. The address's row is a field of its own, with the
  buttons beside the address in it: a fill well inside the card, with no outline.
  - Back and Forward are in the lower row at first, so nothing floats over the page. Taken off the bar, they float above the
    card as they do above the pill **(default)**.
  - Scrolled away it is the same mini-pill, or hidden, as otherwise, and while editing or finding the same pill. It
    morphs between them, and into the tab switcher's dock, as a whole; the address stays at the top of the glass meanwhile.
  - The bar's gestures start anywhere on the card, on the buttons too: a sideways swipe over them switches tabs and taps none.
  - The page, the new tab page, the ad blocker banner, Reopen tab and the blurred foot of the page go by its whole height.
  - **Windows less than 480 dp tall**, such as a phone on its side or half a split screen, have the pill and the pill's
    buttons, as two rows would take too much of the page **(default)**.
  - With reduced motion it changes size at once, as the pill does.
- **Two rows unfolded** (the same *Layout*, chosen apart from the phone's) puts the tab strip and a full-width address
  row on one card of glass, with room for more buttons beside the address. The address is in an outline-free field, as on
  the phone's card, but has it to itself: the buttons stand beside the field, on the card's glass. The field takes the room
  they leave, up to the end of the row on a side with none, and what takes the address's place shows in it, as do the small media and
  download buttons before the address **(default)**. The row is in line with the tabs over it. While editing, finding or
  collapsed it is the same pill as otherwise, in the middle of the row, and it morphs into the tab
  switcher's dock as a whole. A swipe up anywhere on the card opens the switcher, and a tab held and
  dragged out of it opens in split view. The page is told of all of its height.
- **Tab groups** show in the strip as a label in the group's color before its tabs, all on one tint
  of it, a single rounded shape that grows and shrinks with them. A tap on the label folds the group, all but the tabs on screen; holding it opens the group's name and
  color.
- **Pinned tabs** stand first in the strip, as icons alone (see *Pinned tabs*).
- **Split view** puts two tabs side by side (below), and on a phone one above the other.
- **A floating tab** has a window of its own over the page (below).
- **Switching tabs never flashes.** The last page stays until the new one is drawn, then a brief
  crossfade brings it in; with reduced motion it is replaced at once **(default)**.
- **Fold and unfold are seamless.** The visible tab, its scroll position, form contents and
  any playing media survive; nothing reloads. The layout morphs between tiers on the shared
  springs.
- **Desktop or mobile sites switch automatically**: the Expanded tier requests desktop sites
  and Compact mobile ones. A per-site override (from the menu or Site settings) wins over the tier
  and is remembered. It is chosen before a page is requested, so a link, redirect, Back or Forward
  to another site asks for that site's layout the first time. A tier change applies to each tab's next navigation, so continuity is never
  broken by a reload; the menu reloads the current page in the other mode on request
  **(default)**. Choosing the mode the tier would pick from the menu removes the site's override,
  so it follows the tier again; Site settings can keep a site on either whatever the screen. Private tabs keep their overrides in memory until private browsing
  ends.

### Split view

Two tabs of the same set can be on screen together, both live, on every screen:

- **Side by side or one above the other.** In the Expanded tier and on a phone on its side they are left and right, on a
  phone held upright one is above the other. The two have a first and a second place: left is upper, and right is lower.
- **Folding, unfolding or turning the device keeps them**, and reloads neither: they only change from one arrangement to the
  other, and keep their shares as far as the least sizes allow **(default)**. A window with no room for two, such as half of a phone in Android's own
  split screen, shows the page with the focus alone, and the other is back beside it once there is room.
- **Ways in, on every screen**: a held link's menu, a link preview's controls, two selected tabs in the tab switcher, and
  **Split view** in the menu, which can stand on the bar too. In a split view that is **Exit split view**. A closed tab comes back into one
  from its held pill (see *Reopening a closed tab*).
  A link or a preview opens second and leaves the focus with the page it came from. Of two selected tabs, the one chosen first
  comes first and has the focus.
- **Choosing the other tab.** On a phone Split view in the menu, and on any screen the page dragged up from the bar into a half (see *Choices*),
  puts the page there, the menu in the first one, and the other tabs' cards show in the other half, as if they had been under it. The switcher's
  dock is there as ever, but says "Choose the other tab" where its toggle is, and has a cancel button where Done is.
  - The one chosen grows from its card into its pane and has the focus. A new tab opens there, ready for its address,
    and with no other tab it does so at once **(default)**.
  - Nothing changes among the tabs before that. The cancel button, Back or a tap on the page has the page fill the screen
    again, and so does whatever else becomes of it: another app's link, Settings, or its tab closing. A fold only moves
    the two halves, and one onto a screen without room for two ends it.
  - The cards are those of the page's own set, without its own, and can only be chosen: not closed, held or swiped.
  - On a large screen the menu's Split view puts the tab shown last beside the page at once, without a choice, and the
    page keeps the focus **(default)**.
- **Drag a tab out of the strip**, in the Expanded tier. Held, a tab lifts out with a haptic as a glass card with its
  icon, title and picture, and follows the finger. Over the left or right side, an outline shows where the tab would land, and nothing else moves, so that a tab can be carried on to the edge. Once the finger has rested there for a moment (180 ms), the page on
  screen gives way: it draws back into the other half as a card, blurring as it goes, and the outline fills with glass, for as long as the finger is over that side. Let go there, rested or not, and the card grows into its pane, passing under the
  bar, where the tab's chip is back at once, and gives way to the page as soon as it is in place and
  the page has drawn; anywhere else it returns to its place in the strip, wherever that is by then, turning back into
  its chip on the way (the picture fades and the glass thins out into the strip's, while the icon and title stay as the chip has them),
  and the page to the whole screen. Dragged over an open split
  view, a tab replaces the pane on that side. The active tab dragged out itself leaves the tab shown
  before it on the other side **(default)**. The middle of each side's edge is a floating window's instead (see *Floating tabs*).
- **The focused pane is the active tab.** It has a thin ring in the accent (the private accent in
  private browsing), and the address, Back and Forward, Reload, Find in page and the menu act on it.
  Touching the other pane moves the focus there, and the touch still reaches the page. The bar stays as
  it is then, collapsed or not: only scrolling, a tap or the page itself changes it. In the strip the
  focused tab alone has the active backing, and both tabs have an **Exit split view** control where
  the close control would be; it leaves the focused tab on screen and both tabs open, with their close
  controls back. Picking a third tab shows it alone; going back to either of the two brings the
  split view back **(default)**.
- **The divider** is a slim handle between the panes, clear of both. Dragging it resizes them, with a light hold at
  the middle. No pane stays narrower than 280 dp, or 240 dp on a phone on its side, nor shows less than 180 dp of its height one
  above the other; one pushed well past that leaves the split view, its tab still open **(default)**. Tapped, it grows into a glass
  pill along the divider with three icons, **Swap sides** (**Swap panes** one above the other), **Floating window** for the focused pane
  and **Exit split view**; holding one shows its name.
- **One above the other**, the bar stays at the bottom and the lower page runs on under it, as a single page does. Even panes show
  the same height of each page above the bar. Neither is scaled or blurred as the divider moves: a page is cut off at its foot and laid
  out once, when the divider is let go.
- **The keyboard**: side by side, both pages end above it. One above the other, a field in the lower page has that pane
  rise over the upper one until both show half of what is above the keyboard, or 200 dp of the lower one. The upper page is only
  covered meanwhile, and the divider is away. For a field in the upper page nothing moves **(default)**.
- **To and from the tab switcher** both pages fly between their panes and their own cards, whether the switcher was opened by a drag or
  a tap, and whichever of the two is picked in it **(default)**.
- **A swipe on the pill** to or from a split view changes the tab, and only the addresses slide, not the pages (see *Gestures*).
- **Closing either tab** leaves the other on the whole screen.
- **Regular and private tabs never share it**, each set has its own, and it is not saved: after a
  restart the tabs are back, each alone **(default)**.
- **Without dragging**: the strip's tabs have "Open in split view" on the left and right as
  accessibility actions, the menu's Split view does what a drag into the upper half does, and the divider can be moved as a
  slider and has its pill's actions.
- With reduced motion the panes change place at once and nothing blurs; without live blur the pages
  fade toward Fetch's background instead.

### Floating tabs

One tab of a set can stand in a window over the page, live, and be put away at the edge without being closed:

- **It stays a tab**, in its place in the strip and the switcher and in its group, with a small window badge on its chip and card. Choosing it there
  brings its window out. In a folded group it stays in sight.
- **One for each set (default)**. Floating another puts the first back among the tabs, still open. Private tabs have their own, and neither shows over
  the other set.
- **Ways in**: **Float** in the menu, which can stand on the bar too, floats the page on screen, or the focused pane, which
  leaves the other one the whole screen. So does the handle between two panes. A link's preview goes
  there from its controls, or from the menu of its pill once it is parked, and a closed tab from its held pill (see *Reopening a closed tab*). Any other tab floats from its card or chip through
  assistive technology. With a tab floating already, Float brings its window out or parks it. And by dragging:
  - **The page dragged up from the bar**, to the top of a phone held upright, and to the middle of the left or right edge of a phone on its side or a large screen (see *Choices*).
  - **On a large screen**, a tab dragged out of the strip to the middle of the left or right edge. Once it is lifted, a slim glass tab with the window's icon waits
    at each edge. With the finger within 88 dp of it, in the middle 44% of the height, the
    window's outline grows out of the edge, over a page that stays as it is; let go there, the tab floats at that side. Above and below that, the edge is split view's
    as ever. The floating tab's own chip can be dragged to the other side, or into a pane. A pinned tab floats as any other **(default)**.
- **What it floats over**: on a large screen the tab shown last before it, unless the page was dragged up from the bar. Then, and on a phone whichever way the
  page that is alone on the screen was floated, **you choose it**:
  - The page stands where its window will be, and the other tabs' cards show below it, or beside it on a phone on its side, with "Choose a tab to show here" in the
    dock. The one chosen grows from its card to fill the screen behind the window, and has the focus. A new tab can be chosen too, and so can the tab that
    floats already, which leaves its window for it.
  - Nothing changes among the tabs before that. The cancel button, Back or a tap on the page undoes it all, and otherwise it goes as the choice for split view does
    (see *Choosing the other tab*).
  - On a phone with **When you float a page** at `Show the last tab` the tab shown last is there at once, and the window keeps the focus.
  - There is nothing to choose under a pane, whose other one stays, or under a preview or a tab from the background, which floats over the page on screen.
  - Where there is no other tab, a new tab page comes up at once. If the last other tab closes, the
    floating one fills the screen: a window never floats over nothing. A new tab page can't be floated **(default)**.
- **Where it stands**: at the top of a phone held upright, over 48% of the room there, from 180 dp to 72% of it. On a phone on its side
  and on a large screen it is at a side, 46% as wide as the screen and between 320 dp (360 on a large screen) and 420 dp.
  It opens at the side where a window last stood, also after a restart, and away from the bar's pill until one has. Regular and private tabs share that
  side, and however a window came to it counts, but not the top of a phone **(default)**. A tab dropped at a side, a pane and a tab that takes the place of a floating one have a side already.
  A fold or a turn only moves it, to the side it was last on, and reloads nothing. A size the user gave it lasts until the app ends **(default)**.
- **Its controls are one row at its foot**, within the thumb's reach: close the tab, park, move to the other side (where it is at
  one), split view and fill the screen. Holding one shows its name.
  Whose page it is, the bar says, as the window is touched; a bar that hides on scrolling comes back for it. A tap in the row's middle does no more than that. All it is moved and sized by is on that row, never on the page, whose gestures are its own.
  - At the top the short line in its middle is dragged to make the window taller or shorter, and drawn well past the least, or flicked up, that parks it.
    Pushed up from anywhere else on the row the window goes out as it is, at its size.
  - At a side the row pushed outward parks it, and its inner edge resizes it, by a short line that is seen over the ring.
  - Moved to the other side, it crosses the screen to it.
  - While it is resized the page keeps its layout and is only cut off, or goes on in its own color, and is laid out once at the end.
  - **Split view** there puts it beside the page under it, on the side it stands or above. Over a split view it replaces the pane on that side.
- **Back and Forward, floating, are on the side it leaves free** while it is out at a side, a parked preview's pill beside them, and go back to their places when it goes **(default)**.
- **Parked** it leaves a handle at its edge with the site's icon, on the status bar's own strip on a phone, as the dev console's is. On its way there the row
  itself turns into that strip and the handle: its buttons fade, and its glass reaches out to the sides and stays over the status bar. A tap or a pull brings it back with
  the focus. A swipe along the edge puts it back among the tabs, still open. The page behind the handle is a tab in the background: it plays on as those do,
  and is the last of them to be suspended.
- **On a phone held upright a pill above the bar** does the same within the thumb's reach, for the window of a floating tab or of the dev console: a small one at the
  end of the row, with the site's icon, or the console's, and an arrow. With the window parked the arrow points down, and a tap brings it back with the focus. With the window open it points up,
  and a tap parks it. It never closes anything, and the handle at the top stays.
  - It is there for as long as the window is, and makes way with the bar for what is over the page: the menu, sheets, typing an address, Find in page, the tab switcher, a
    preview, the page's keyboard and fullscreen.
  - With both windows there it is for the one used last **(default)**.
  - A parked preview's pill stands beside it, on the inner side, as its icon alone. An offer to reopen a tab has the room left, and is two icons where that is too little for its name **(default)**.
  - Beside a small bar it is on that one's row and as high, outside the preview's **(default)**. Where the two leave the address no room, it is without its arrow.
- **The focus** is with the page touched last, which has the ring of a focused pane. The address, Back, Reload, Find in page and the menu act on it, and
  the touch still reaches the page. Opening the window gives it the focus, and parking it gives it back. Only the page under it collapses the bar,
  colors it and can be pulled down.
- **Links it opens in a new tab** come up under it and it stays, so it can be a list to open things from. Back from the first page of one, or a sign-in that
  closes itself, returns to the window, brought out if it was parked.
- **It makes way** and comes back by itself for typing an address, the tab switcher, a link's preview, Settings, the choice of a tab for split view or for another window, a video in
  fullscreen or picture-in-picture under it, Find in page under it and, on a large screen, a library window. Its own video in fullscreen, or in picture-in-picture, has it all.
  A sheet or the menu on a phone stands over it.
- **The dev console and it take turns**: opening one parks the other, on every screen. Parked at the top, their handles hang beside each other, the console's
  on the left. At a side there are two handles at most, and a third one parking closes the library's window **(default)**.
- **The keyboard**: for its own field the window ends above it. For a field in the page under it on a phone held upright the window goes until the
  keyboard does, with its handle showing.
- **A very small window of Fetch's**, as in Android's own split screen, has no room for it: it waits as if parked, and choosing it fills the screen.
- **It is not saved**: after a restart it is an ordinary tab **(default)**. Closed, Reopen closed tab brings it back as one.
- With reduced motion the window fades in and out in its place.

## Page translation

**Translate** in the menu turns the page on screen into another language, in place and on the device: the page's text is sent nowhere
([ADR 0001](decisions/0001-engine-geckoview.md)). The user can choose [Google Translate](#with-google-translate) for it instead. It opens a sheet over the page, at its side in the Expanded tier.

- **From and To** start out as the page's own language and the last one translated to, or the first of the device's languages, that is another one. Both can be changed, from a list by name
  **(default)**. A page in a language Fetch cannot translate, or that says nothing of its own, leaves From to the user.
- **What it downloads is said first**: the size, the first time a language is needed, and that the connection may charge for data where Android says so. Nothing is
  downloaded before the button for it, **Download and translate**, is tapped. After that the language works offline.
- **While it works** the sheet says whether it is downloading or translating, with Cancel. It can be closed meanwhile. Once the page changes, the
  sheet goes by itself, and the rest of the page is translated as it is scrolled to.
- **The way back** is in the same place: Translate is in the accent while a page is translated, and its sheet has **Show original**, and other languages to
  change to. Both load the page again, so what was typed into it is lost, and the sheet says so **(default)**. So does Cancel. Without a connection none of them can be used, as the page would be gone.
- **What went wrong is said** in the sheet, or in a short message if it was closed or is out of the way at the edge: no connection for the list of languages or for the download, a page that cannot be
  translated (a PDF), or a device that cannot do it. The page stays as it was.
- **Fetch offers it by itself** when a page is in a language that is none of the device's: a small glass pill over the bar, "Translate". A screen reader also says from which language.
  - **A tap** does what Translate in the menu does. With nothing left to download it also starts at once, and the sheet shows how it goes. Otherwise the sheet says the size first, as ever **(default)**.
  - **It stays for as long as the page is there**, and is the icon alone after ten seconds **(default)**, longer with a screen reader or by Android's own setting. On the site's other pages it is the icon from the start, until Fetch starts again.
  - **A swipe to a side** sends it away on that site until Fetch starts again **(default)**.
  - **Holding it** opens a small menu over it, with *Never for* the language and *Never for* the site. A screen reader has them as actions of the pill. Both are kept, and undone in Settings › Translation, where a switch turns offers off.
  - **In a private tab** nothing of it is stored: a *Never* chosen there counts in private tabs, until private browsing ends **(default)**. Those chosen elsewhere count there too.
  - **It is one of the pills over the bar**, in the row of Back and Forward and across from them, like a parked preview's, which moves inwards for it. A [window at the top](#floating-tabs) and the button to the page's top have the end of the row.
  - **It gives way to them**: it is the icon alone where the others leave too little room for its name, and isn't there where they leave none. Its time stands still meanwhile **(default)**.
  - **Over a collapsed bar** it is the icon alone beside the mini-pill, as a parked preview is.
  - A page whose language is only a guess is not offered to be translated.
  - **With Google Translate chosen** a tap opens its sheet, which says what Google learns, and nothing is sent before its button is tapped. Google's copies are not offered to be translated, and the original's site has the icon alone from then on, until Fetch starts again **(default)**.
- **While a page is shown translated**, on the device or as Google's copy, the same place has the pill as its icon alone, in the accent instead of the plain color. A tap opens the sheet, with **Show original**. It has no time limit and doesn't depend on the switch for offers. It
  moves over, gives way and goes down beside the mini-pill as the offer does. A swipe to a side hides it until the page is shown anew **(default)**.
- **It is for this page only.** Back to a page that is still open finds it translated. A link, a reload, a restored or suspended tab and a tab reopened after a restart show the page in its own language, and nothing is
  translated without being asked for **(default)**. Two pages in split view, and one in a floating window, are each translated by themselves: the menu acts on the one with the focus.
- **Find in page** looks through what the page shows: the translation where it was scrolled to, and the original further down.
- **Private tabs** translate too. Neither the page nor the languages chosen are remembered. A language downloaded there stays, as it says nothing of the page but its language **(default)**.
- **Settings › Translation** has the choice of what translates pages, **On your device** **(default)** or **Google Translate**, and lists the downloaded languages with their sizes, each to be deleted.
  Clear browsing data leaves them alone **(default)**.

### With Google Translate

Translate then opens Google's translated copy of the page in the tab ([ADR 0010](decisions/0010-google-translate.md)). It is free and needs no account or download.

- **The sheet says what it means** before anything is sent: Google gets the page's address and loads the page itself, so pages behind a sign-in don't work. Only To is to be chosen, from Google's
  languages: Google makes out the page's own. It starts out as above, and both ways of translating go on from the same last language.
- **A private tab, or an address on the user's own network** (localhost, private addresses, `.local`, names without a dot), is pointed out in the sheet, with **Translate on this device** first and **Send to Google anyway** below it.
- **Never sent** are addresses that aren't `http` or `https`, and a user name and password in the address. What follows the `#` is not part of what is sent either, but the copy's scripts can read it.
- **The way back** is Back, or **Show original** in the same place as above and behind the same small pill, also after following links in the copy, which stay with Google. Another language can be chosen there as well.
- **The copy is a page of Google's.** The address bar, sharing, bookmarks, history, site settings and a tab opened again have its `translate.goog` address **(default)**.
- **If Google can't open the page,** its own page says so, and Back and Show original lead back. If Google can't be reached at all, a short message says that and the page loads again by itself **(default)**.

## AI

Fetch summarizes the page on screen with an AI provider that the user sets up with an account and key of their own ([ADR 0011](decisions/0011-ai-providers.md)). It is off until then, and nothing in the menu speaks of it.

- **Settings › AI** has the choice of what summarizes pages: **Nothing** **(default)**, **Anthropic**, **Google Gemini** or **OpenAI-compatible**, which is any address with that interface, such as OpenAI, OpenRouter or Ollama. Each keeps its
  setup while another is in use **(default)**.
  - **The key** is encrypted on the phone, is never shown again and can be removed. It is sent only to the address it was entered for. Another address needs its key and model anew. A compatible server can do without one.
  - **The model** is picked from the provider's own list, or typed by name.
  - **Test connection** asks the model for one word, and says what is wrong if it fails.
  - **An address without encryption** (`http://`) is only possible in the user's own network, and Settings warns that others there can read along.
- **Summarize** in the menu opens a sheet over the page, at its side in the Expanded tier, which names the provider and the model throughout. Without a page that has loaded it is dimmed.
  - **The first time at each address** it says what is sent and to whom, and nothing is sent before **Send and summarize** is tapped. After that the tap on Summarize is enough **(default)**.
  - **What is sent** is the page's text and no more about it, neither its address nor its title: at most the first 50,000 characters, and the summary says so if there was more **(default)**. Text that only the user can
    see, as on a page behind a sign-in, is part of it.
  - **The summary** is a few lines in the page's language, with its key figures, and shows as it is written. It is plain text to read and copy: links and markup in it do nothing. It says that a model wrote it.
  - **Closing the sheet ends it**, and so does another tab, a reload or going on from the page. A finished one is kept while its page stays open, in memory alone, and never on disk.
  - **What went wrong is said** in Fetch's own words with what to do about it: a wrong key, no credit, too many requests, no connection, a page too long. An answer that breaks off is not shown **(default)**.
- **Never in private tabs**: Summarize isn't in the menu there.
- **Nothing is sent by itself**: only on Summarize, on opening the list of models and on Test connection.

## Engine and privacy

- **Raw GeckoView** is the engine, behind the `:core:engine` adapter: nothing outside that
  module depends on it ([ADR 0001](decisions/0001-engine-geckoview.md)).
- **Tracking Protection** is GeckoView's built-in content blocking, at the Standard level by
  default **(default)**, with Strict available.
- **uBlock Origin** is installed on first launch from addons.mozilla.org, its download
  verified against a SHA-256 hash pinned in the source. It is never committed to this
  repository or bundled in an APK, which keeps both MIT-clean
  ([ADR 0004](decisions/0004-ublock-origin-amo-licensing.md)).
- **Dark web pages** (a setting, off by default **(default)**) gives light pages dark colors with
  Dark Reader's engine, built in ([ADR 0006](decisions/0006-dark-web-pages.md)). It only runs while
  Fetch itself is dark, by the Theme setting or, with System, the device: in light, the setting and
  every site's choice are paused, not lost, and apply again at once when Fetch turns dark. The menu
  and the site sheet show it paused and take no taps; Settings' Sites page can still change and
  reset choices. A site with a dark
  theme of its own shows that instead. The menu's "Dark page" turns it on or off for the page's
  site at once, without reloading; choosing what the setting says removes the site's choice.
  Private tabs keep theirs in memory until private browsing ends.
- **Private tabs** are isolated: their cookies, storage, cache and history are kept apart
  from regular tabs and discarded when the last private tab closes. Their site icons are
  fetched in the private context and kept in memory only. The keyboard is asked not to learn from
  what is typed in private browsing: in the address, Find in page, the search and bookmark fields of
  the sheets, a private group's name and the dialogs of private pages, as the engine asks for the
  pages' own fields. It is only a request, which a keyboard app may ignore, so Fetch does not
  promise it **(default)**.
- **Android's app switcher never keeps private browsing.** While it shows, Fetch's card there is a plain color in the theme's
  private shade, and a regular tab keeps its picture. Private browsing shows in a private tab and all that goes with it (split view, a
  floating window, a preview, a sheet or Settings over it), in the tab switcher while it lists the private tabs, and in the Downloads sheet or the
  question before a download when they name a private tab's file, also over a regular tab **(default)**.
  - Opened from Fetch, the app switcher has the live page in the card, which Android can't leave out. Fetch covers it
    a moment after the gesture begins, so the page is seen as it starts to shrink. The cover says "Private tab". Android draws the
    card itself once Fetch has left the screen, and takes only a color for it.
  - Screenshots, recording and casting stay possible: only the app switcher is meant.
  - In Android's split screen the live window is not covered, and on Android 12, which can't leave out the picture alone, one taken on the
    way to the home screen still shows the page **(default)**.
- **Background tabs** are suspended when Android asks for memory back or Fetch leaves the
  screen, and reopen where they were when next shown. The active tab and tabs with media never
  are **(default)**. A page that opened a window stays open as long as the window does, so that a sign-in finds it again
  after a trip to a password manager.
- **Passwords and passkeys** go through Android Autofill and Credential Manager, so the
  user's own manager (Bitwarden, Google Password Manager) fills logins and passkeys. Fetch
  keeps no password store of its own. A manager that only trusts known browsers with
  passkeys needs Fetch added once ([setup](passwords-and-passkeys.md)).
- **Page dialogs** are Fetch's own: `alert()`, `confirm()`, `prompt()`, `<select>` lists,
  HTTP sign-in, leaving a page with unsaved changes and resending a form show as Fetch
  dialogs headed by the host of the page that asks, never by text it chose or by an address still loading. File
  inputs open the system document picker with the input's types.
- **Site permissions** (location, camera and microphone, protected content, persistent
  storage, cross-site cookies, local network access) are asked in an Allow / Don't allow
  dialog naming the site. Android's own permission is asked when the engine first needs it:
  after the user allows a site's location, and before the site dialog for camera and
  microphone, as GeckoView orders them. Approximate location is enough. Allowing is remembered for the site in regular tabs and lasts only for the private
  session in private tabs; denying is not remembered, so the site may ask again; camera and
  microphone are asked for each call, unless Site settings allows or blocks them **(default)**. Web notifications and WebXR are not
  offered in v1, and media with sound waits for the user to start it, without a dialog
  **(default)**.
- **Site settings**, opened from the menu on a glass sheet over the page (at its side in the Expanded tier), holds everything of the
  open site: its layout (Automatic, Mobile, Desktop), dark pages (Automatic, Off, On) and its
  permissions (Ask, Allow, Block), with a reset of them all. Camera and microphone are always
  listed, other permissions once the site has asked for them. A new layout reloads the page; a page
  already using a permission keeps it until it reloads. In a private tab the sheet shows and changes
  private browsing's own choices, in memory until it ends: the layout and dark page start from the
  regular ones, and no permission carries over in either direction **(default)**. Settings' Sites
  page lists every site with choices in regular browsing, with the same controls, and resets one or
  all of them.
- **Cookies and site data** can be cleared for one site, apart from resetting its settings: from the
  open site's sheet, which says how many cookies it has, or from the list on Settings' Browsing data
  page. A dialog asks first: cookies and site data **(default)**, which signs the user out, or site data
  only. It covers the whole site, its subdomains and what sites embedded in its pages kept there, and
  keeps its settings, permissions and history. Clearing from the sheet reloads the page; other open pages
  stay until they load again. The list shows the sites with cookies, then those only known from history
  or site settings, saying that Fetch cannot tell whether they stored anything else, or how much. A
  private tab offers no clearing: its site data goes when private browsing ends, and private cookies are
  never listed. Clearing a site from a regular tab keeps private tabs' cookies, but takes what else the
  site stored in them ([ADR 0001](decisions/0001-engine-geckoview.md)).
- **Downloads** save the response the engine already received into the public Downloads folder
  (`MediaStore`), fetching nothing twice, so files behind a sign-in or a form and `blob:` and `data:`
  files save too. A Downloads list in the app, a sheet opened from the menu like Bookmarks and
  History, shows their progress and checks off one that finishes in sight. The bar shows it too, and says when one
  starts, finishes or fails (see *While something is going on*). While it cannot, as under a sheet or Settings or
  while editing, a toast says it instead, never both. One the user cancels ends without a word **(default)**.
  A page's download waits for a "Download file?" confirmation naming the file and its site,
  unless the page already asked (the PDF viewer's save) **(default)**. A tab that only led to the file then closes
  (see *Links and peek previews*). Other apps see a file only
  once it is whole, and a cancelled or failed one is deleted. One that ends with fewer bytes than the site announced was cut off, and fails. Without a
  size to go by (none announced, or a compressed response, whose size is not the file's) only the engine's own
  error tells, and it has none for some connections; more bytes than announced are kept **(default)**.
  A private tab's downloads are listed only in memory until private browsing ends, which cancels any still arriving; their finished files stay **(default)**. Downloads
  go on with Fetch in the background, closed from recents or the screen off, under a notification with
  their progress and a Cancel; another says when each finishes, and opens it, or fails. The first
  download asks for Android's notification permission, and downloads run without it too. Notifications
  do not name private downloads **(default)**. A download cut short all the same (Android ends the
  process, or six hours in the background on Android 15 and later) shows as failed on the next launch.
  - **The list** is grouped by when: Today, Yesterday, Last 7 days, Last 30 days and Earlier, of which only those with
    something in them show. They count days back from today, so that nothing changes group because a week or a month
    began **(default)**.
  - **Delete** takes the file with the entry, always after a question that names the file or says how many. It cannot be
    undone. Only the very file Fetch saved goes: one that is missing, in the trash or replaced by another counts as gone,
    and its entry leaves with a word about it. One that Android will not delete stays listed, with a word too. An entry
    without a file, as of a failed or cancelled download, goes without a question **(default)**.
  - **Share** hands one or several files to Android's share sheet, which may only read them, at most 500 at once
    **(default)**. **Rename** renames the file in the folder. It keeps the extension unless another is typed, says so when the
    name will not be just what was typed, and gives a name that is taken a number **(default)**.
  - **Swipes**: towards the end shares, and towards the start asks to delete; both turn around in a right-to-left language,
    as in History **(default)**. The row follows the finger and stays aside while the question is open. A row without a file only
    goes towards the start, and one still arriving does not move. Each file's More menu has Share, Rename and Delete too, as
    has assistive technology.
  - **Several**: holding a row, or Select in the header, starts selecting, as in the tab switcher, with Select all, Share and
    Delete. Back ends it first. Only downloads that have ended can be selected, and sharing leaves out those without a file
    **(default)**.
  - Downloads that earlier versions left to Android's download manager can be shared and deleted, but not renamed, as
    Android offers no way to **(default)**.
- **Media**: fullscreen video, `MediaSession` (lock screen and notification controls) and
  picture-in-picture when leaving the app during fullscreen playback. A private tab's media
  shows a generic title on the lock screen **(default)**. The bar has the controls of the same media as the
  lock screen, in whichever tab it plays (see *While something is going on*). When another app takes the audio, or the
  headphones go, every tab pauses. In split view a fullscreen page covers both
  panes, and only the focused one is shown in picture-in-picture.
- **Data stays local.** History, bookmarks, tabs and their groups, shortcuts, site overrides, the downloads
  list and settings live in Room and DataStore in `:core:data`, behind repository interfaces shaped so that sync can be
  added later without changing their callers. Android backup and device transfer exclude
  browsing data **(default)**.

## Dev console

For people who build websites: what a page logs, a line to run code in it, what it asks the network for and what it stores, in a window that leaves the page in use. It is
hidden until it is turned on: **Developer mode**, in Settings › About and off by default, brings up a **Developer** page with a
switch for each such tool, and the console's own is off too. Turning Developer mode off turns all of them off at once, and keeps their switches for
the next time.

- **Opening**: *Dev console* in the menu opens it, pulls it out when it is parked, and closes it when it is open. The icon has the accent
  while it is either. On a new tab page there is nothing to open it for **(default)**.
- **On a phone it is at the top**, 42% as high as the room there **(default)** and never lower than 320 dp where there is room for that, with the page below and the bar at the foot as ever. The grip at its foot makes it larger or smaller.
  **On a wide screen it is at the side**, where the library's windows open, as wide as those, and its inner edge resizes it. *Move to the
  other side* takes it off the page behind it, across the screen. A phone on its side has it at the side too **(default)**. It keeps a size for the top and one for the sides.
- **Nothing lies under it**: a tap or scroll beside it is the page's, and a tap there does not close it.
- **Parking**: pushed out over its edge, from anywhere in it or by the grip at its smallest, or from its menu, it leaves a handle there with the number of errors, and moves as the
  library's windows do. At the top a list keeps its scrolling: a swipe up on one parks the window only if it starts with nothing further to scroll. Parked it goes on
  following the page. The handle pulls it out, as does the [pill above the bar](#floating-tabs) on a phone, and a swipe along the edge closes it. At a side it stands above a parked library window's.
- **Parked at the top, the whole status bar has the console's own background**, with the clock and icons on it in the colors that suit it rather than the page, and the handle hangs from its middle,
  one piece with it, over the top of the page. Nothing on the page moves. It is the window's foot, which stays behind there as the window goes on over the edge, under the finger too, and is
  the window's again as that comes back. Parked at a side, it leaves the status bar to the page.
- **Back** closes what is open in it, then parks it, and is the page's from then on.
- **It makes way** and comes back by itself for typing an address, Find in page, the tab switcher, a link's preview, Settings, fullscreen, picture-in-picture
  and, on a wide screen, a library window. At the top it also does for the page's keyboard, where the two would leave less than 120 dp of the page.
  Split view's handle is away while the console is open, and on a phone the console stands over the upper of two pages **(default)**. A link from another app parks it **(default)**,
  and so does a [floating tab's](#floating-tabs) window as it opens.
- **It follows the active tab**, split view's focused pane or a floating tab in use. Another tab starts empty, and so does another page in the same one, unless *Preserve log* is on. A
  move within the page keeps it.
- **It listens only while it is open or parked.** What was logged before is not there, so an empty console offers to reload the page. If the page's process ends it
  says so and goes on; if it stops itself it says so and offers to try again.
- **The Console** shows the newest 500 messages, errors and results, the same one in a row as one with a count, and stays at the newest unless the user has scrolled away. A tap on
  one opens all of it, with its time and source, and copies it. Errors, warnings and the rest can be shown alone, and searched.
- **Tabs**: the header has the Console, Network and Storage beside the menu and the cross, and no name of the page, which the browser's bar shows. Where large text leaves them too little room they
  scroll, and fade at that end. One fades into the other, while a request or a stored entry slides in from the end, and back; with reduced motion it only fades. The first two listen whichever is
  showing **(default)**, and *Preserve log* is for them. *Clear* is for the one showing.
- **Typed code** runs as the page's own, and shows with what it comes to, or that there is no result after 10 seconds. The last 20 are a tap or an arrow key away.
- **Network** shows the newest 300 requests in the order they began: status, method, address, type, and size and time where they are known. They can be shown by kind (Fetch/XHR, Doc, JS/CSS,
  Media) or errors alone, and searched by address. Errors are answers from 400 on, failures and what Tracking Protection blocked; what was cancelled is none, as the ad blocker's blocks cannot be told
  from the page's own **(default)**. A new page keeps the requests that brought it.
- **A tap on a request** opens it in the list's place: a summary, the headers, what was sent (up to 16 KB) and the response, as text of up to 64 KB, with JSON laid out unless asked otherwise. It stays open
  while the page moves on. Its address, its response and a cURL command for bash or zsh can be copied; the command has the request's cookies and sign-in headers, and the menu says so **(default)**.
- **Storage** shows the page's cookies, its local storage or its session storage, the first 500 by name, and searches names and values, as far as they are in the list. It is read as it is opened, once a page has loaded, after a change
  and with *Refresh*, as pages don't tell when they store something **(default)**. Cookies are all those of the page's host and the domains above it, HttpOnly ones and other paths' too; what the
  host keeps while embedded in other sites is not there.
- **A tap on an entry** opens it in the list's place, to copy, change or delete; *Add* makes a new one. A cookie has its domain, path, expiry, SameSite, Secure and HttpOnly there, and keeps whatever is
  not changed. Whether it is partitioned can only be seen **(default)**. A name that is taken is never overwritten, and an item of more than 64 KB can't be edited **(default)**. *Clear* deletes the whole area
  that is showing, found by the search or not, and asks first.
- **A change is only ever made in the page it was typed for.** After a move to another page, or a reload, the open entry says so, and can be copied but not saved. With another tab it is gone. A copy is the text as the page has it, with what is hidden in it written out beside the field **(default)**.
- **All of it is in memory alone** and goes with the tab or as the console is closed. It works in private tabs, whose messages, requests, storage, code and drafts never show in
  another tab, whose copies are marked sensitive, and where the keyboard is asked not to learn.
- **What a page logs or stores or a server sends is shown as plain text**: no links, no styles, and characters that hide or turn text around are written out.

## Design

- **Palette**: warm graphite neutrals in the family of Catch, Throw and Bounce, with
  Fetch's own **Royal Iris** accent (`#5B55E6 → #3E37BD → #241F7D`). Every text pair clears
  WCAG AA in light, dark and pure black where it is used, including on glass over any page, tinted by
  any site ([ADR 0002](decisions/0002-design-system-and-glass.md)).
- **Glass**: Haze backdrop blur over the page when GeckoView renders to a `TextureView`
  (`BACKEND_TEXTURE_VIEW`); with `BACKEND_SURFACE_VIEW` the bar falls back to a translucent
  tint without blur.
- **Type**: Figtree for interface text and Bricolage Grotesque for display text.
- **Motion and haptics** come from central tokens: springs for every transition, and a small
  set of haptic patterns for gestures and confirmations.
- **Icons**: the brand package in `branding/`, one icon per channel, with a themed
  (monochrome) icon for Android 13+. Preview and dev builds can switch between them (Settings).

## Settings (v1)

Only what v1 needs, beside the engine's privacy and site settings:

- **Scroll collapse**: `Center`, `Side` or `Hide`, and **Expand only on tap** (off).
- **URL pill side** in the Expanded tier: `Right` or `Left`.
- **Pinned tabs as icons**: on **(default)** or off, only where the device has the Expanded tier's tab strip (see *Pinned tabs*).
- **Gestures**: what a sideways swipe, a swipe up, one that is held, a swipe down, holding the tab count, the menu button or the small bar, holding or
  double-tapping the address, and pulling down the page do (see *Gestures*). Swiping sideways is for the
  small bar alone on a device without the phone's bar, and muted there while Scroll collapse is `Hide`; a foldable's row says that it is
  only for the small bar while unfolded. Holding the tab count is muted while no bar of the device has one, and holding the
  small bar while Scroll collapse is `Hide`. A foldable has **Unfolded gestures** below them, for the two swipes up.
- **When you float a page**: `Choose a tab` **(default)** or `Show the last tab` (see *Floating tabs*), only where the device has the phone's bar. A foldable's says that it
  is for the phone's screen alone.
- **Customize toolbar**: the bar's buttons, for each of its forms, what holding each of them does, and the layout, `One row`
  **(default)** or `Two rows` (see *Responsive tiers*). A foldable has one layout for the phone's bar and one for the unfolded one, under its Phone / Unfolded switch.
- **Translate pages with**: `On your device` **(default)** or `Google Translate` (see *Page translation*).
- **Translation**: the downloaded languages and their sizes, to delete them, whether Fetch offers translations, on by default **(default)**, and the languages and sites it never does for (see *Page translation*).
- **AI**: the provider that summarizes pages, if any, with its address, key and model (see *AI*).
- **Search engine**, from a built-in list: Google **(default)**, DuckDuckGo, Startpage,
  Kagi, Brave Search and Ecosia. No custom engines in v1.
- **Preview links when tapped**: `Off` **(default)**, `Links to other sites` or `All links` (see *Links and
  peek previews*).
- **When you expand a preview**: `Open in new tab` **(default)** or `Replace current tab`. Holding the expand button does
  the other one.
- **Theme**: `System` **(default)**, `Light` or `Dark`.
- **Pure black**: off **(default)** or on, drawing the dark theme on true black for OLED screens. Muted
  with the Light theme; with System on a light device it can be set ahead of time.
- **Dark web pages**: off **(default)** or on, only running while Fetch is dark. With the Light theme
  the switch is muted; with System on a light device it can be set ahead of time.
- **Tracking Protection**: `Standard` **(default)** or `Strict`.
- **Live blur**: on **(default)**; off, glass is always the translucent tint.
- **Site tint**: off **(default)** or on, giving the glass over a page a hint of the site's color. Never
  in private tabs, on the new tab page or in the tab switcher.
- **App icon**: on preview, Preview **(default)** or Stable; on dev, Dev **(default)**, Preview or
  Stable. It changes the home screen, the splash and the new tab page. Stable has only its own, so
  it shows no picker.
- **Developer mode**: off **(default)** or on, which brings up the Developer page, and on that **Dev console**: off **(default)** or on (see
  *Dev console*).

Settings is a full screen opened from the menu, over the browser, which keeps its tab and page
underneath. Beside the settings above it shows uBlock Origin's status (with Retry and a check
for updates), every site's settings (**Sites**), **Clear browsing data**, which opens History's dialog, with each site's cookies and site data below it, **Updates** (the self-updater: its status, a
button for the next step, the release's notes and the installed version) and **About**: the
version, release channel, engine version and license **(default)**, with Developer mode below them. The Theme
applies to Fetch's own interface and system bars at once; pages keep following the device's
light or dark mode **(default)**, unless Dark web pages is on and Fetch is dark.

Settings is split into pages, one topic each, as Catch's and Bounce's are: Toolbar, Links, Appearance,
Search, Translation and AI under Browsing; Tracking, Ad blocker, Sites and Browsing data under Privacy; and Updates and
About. It has no top bar: each page's large title settles into a small glass pill in the top
corner as the page scrolls under feathered glass. In the Compact tier the bar becomes Settings' dock in place,
Back and the open page's name, which opens a glass picker of the pages (tap, or hold and slide);
in the Expanded tier the pages are listed in a column beside the open one, under a Back pill.
The Browsing data page's site search floats on glass at the bottom of the screen, above the dock in
Compact, once there are more than ten sites **(default)**.
Settings opens on its first page, Toolbar, on Updates from the update prompt, or on the page that holding a button of the bar leads to.

In the Compact tier Settings can also be swiped away, from any of its pages: pull a page **down from its top** or
**up from its bottom**; one that does not scroll goes either way.

- The page comes off the browser as a rounded card that follows the finger, holding back a little. The dock stays where it
  is. Letting go past 110 dp, marked by a haptic, or with a flick, closes Settings; short of that the page springs back.
- Pulled down, the card goes into the dock as the dock turns into the bar, the way a new tab's page grows out of it.
  Pulled up, it leaves over the top **(default)**.
- **Customize toolbar** goes back to the Toolbar page instead, as with Back, and only the page moves **(default)**.
- A gesture that starts anywhere else in a page only scrolls it. So does the last of a few quick swipes to a page's end, unless the
  finger slows down there; a flick counts once the page has been still for half a second **(default)**.
- A second finger, opening the picker of pages, or turning back calls it off. A fold, another page or a new window size puts the page back at once.
- It does not start on the dock, the floating title or the site search, nor with a mouse or while TalkBack explores by touch.
- With reduced motion nothing follows the finger: the haptic says when letting go closes Settings, which then fades out.
- The Expanded tier, with its pages in a column, has no swipe.

The bar is always bottom-anchored in v1. The code carries a `BarPosition` value from the
start so a top-anchored bar can come later without reworking layouts, but Settings does not
offer it.

## Release channels

`stable` (`org.iloni.fetch`), `preview` (`.preview`) and `dev` (`.dev`) install side by
side, each with its own launcher icon by default. Outside the launcher (app info, recents, the
default browser picker) preview shows Stable's icon, and dev its own. Stable and preview update themselves from GitHub Releases
([ADR 0005](decisions/0005-release-pipeline-and-self-updater.md)): when the daily check finds a
release, a dialog over the browser offers it once (Later, or View update, which opens Settings'
Updates page), and Updates downloads, verifies and installs it.

## Not in v1

**Later (v2 or after):**

- In the dev console: IndexedDB, Cache Storage and the storage of frames from other sites.
- In the dev console: breakpoints, an element inspector and what happened before it was opened, which only remote debugging has
  ([ADR 0001](decisions/0001-engine-geckoview.md)).
- Sync of history, tabs, shortcuts and settings (the repository seams are ready).
- A top-anchored bar (`BarPosition.Top`).
- Add-ons other than uBlock Origin **(default)**.
- Reader mode **(default)**.
- Google Translate as another choice to translate pages with.
- More than one floating tab for each set, and split views and floating tabs that outlast a restart **(default)**.

**Never:**

- Installing PWAs or WebAPKs: Chrome owns them.
- A Chromium or Android WebView engine.
- uBlock Origin, or any other GPL code, in this repository or its APKs.
- A built-in password manager: Android Autofill and Credential Manager cover it.
- Telemetry, analytics, ads or sponsored content **(default)**.
