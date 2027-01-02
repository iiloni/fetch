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

**The page renders through a `TextureView` by default (v1).** GeckoView can render to a
`SurfaceView`, its own surface composited by the system, or to a `TextureView`, whose frames
the app's render thread draws like any view. Only the second lets Compose sample the page, so
it is what makes the bar, sheets and status bar edge real glass over the page (ADR 0002); the
`SurfaceView` would punch a hole that glass can only tint. Its cost is one extra GPU copy of
each frame and the page's frames riding the app's render thread. Measured on the Galaxy Z Fold
7's cover screen (release build, scrolling a long article in quick flings, December 2026), the
display stayed at 120 Hz throughout, with 1,030 frames at a median of 5 ms, 90% under 8 ms and
1.6% janky, so v1 keeps `TextureView` and its live blur. `RenderBackend.SurfaceView` stays a
working fallback, chosen by `BrowserScreen`'s `renderBackend`, with glass falling back to its tint.

**120 Hz is the system's to give.** Fetch requests no refresh rate or display mode: Android
raises the rate while the user touches or anything animates and lowers it when the page is
still, which an app's request could only override for worse. Fetch's part is to keep frames
inside 8 ms: the page's scroll position, which arrives every frame, is never snapshot state
that recomposes the screen (only whether the bar collapses is), bitmaps are read only when a
page settles at its top or a tab is left, and springs end within a pixel rather than jumping
the last of their travel (ADR 0002).

**Site icons come from a built-in extension.** GeckoView has no favicon API. As Mozilla's
Android Components do, Fetch ships a small read-only extension of its own in the APK, whose
content script reports the icons a page declares over native messaging; it asks for no host or
data permissions. `:core:engine` picks one and fetches it with `GeckoWebExecutor`, without
cookies, in the private context for private tabs, following redirects by hand so that a
public page cannot name a local-network address, or a name under a suffix kept for private
networks (`.lan`, `.internal`); any other name that resolves to one is not caught.
These requests do not pass through uBlock Origin or Tracking Protection.

**An icon that is only an SVG is drawn in a process of its own.** Android cannot decode SVG, so one is used
only when no other icon of the site works, `/favicon.ico` included. The file comes from any website, and a few
hundred bytes can be made to take forever or all memory (a few levels of `<use>` are enough). No thread that draws
one can be stopped, only its process. So `:core:engine` fetches the file as it does every icon and hands it to
`SvgIconService`, which draws it with AndroidSVG, at the size Fetch shows. Android isolates that process
(`isolatedProcess`): it has no permissions, no network and none of Fetch's files. It ends with the drawing, or after five
seconds without one, or once it holds 256 MB, and icons are drawn one at a time. The last is for a small file with a huge
picture in it: one took 1.4 GB in a second, and Android closed other apps for it.

AndroidSVG has had no release since 1.4 of 2019, so nobody fixes what a bad file does to it. That rules it out for Fetch's
own process, and matters little in one that ends anyway. `SvgIconService` rewrites three things that real icons have and that it
gets wrong. Of 53 real icons, it then drew 51 as a browser does. The other two lost soft shading, as it has no filters. What was weighed against it (December 2026):

- The engine, in a `GeckoSession` nobody sees, draws every file right. But closing the session does not stop a file made to
  take forever: on Android, Gecko does not end the process of a closed page by force, and GeckoView has no call for it. It went
  on at full speed for as long as it was watched.
- A background page in the `favicons` extension could draw as well, but Gecko runs all extensions in one process:
  the same file would hold up uBlock Origin there, and with it every page.
- A hidden WebView has a call that ends its process, but is a second engine to load, of whatever version the device has.

**A held image's picture is fetched again.** GeckoView names the image a user holds (`ContextElement`) but
gives out neither the decoded picture nor its bytes, so `:core:engine` fetches it with `GeckoWebExecutor`,
whose requests carry the cookies of the browsing mode asked for (`FETCH_FLAGS_PRIVATE`) and which reads
`blob:` too. Such a request is not the page's: Gecko would send it the cookies a site has from being
visited, where the page's own request to an embedded site gets the ones kept apart for that page (Total
Cookie Protection). So cookies go only to the page's host and those directly above or below it, and redirects
are followed by hand and checked one by one. Asking from inside the page, through a built-in extension, would
get the page's own cookies and cache, at the price of an extension that can read every site and pictures
sent as text between processes.

**Sites with cookies are listed by a built-in extension too.** GeckoView can clear one site's data
but cannot say which sites have any, or how much. A second small extension of Fetch's own
(`assets/extensions/sitedata`), installed the first time the list or a site's sheet asks, reads regular
browsing's cookies through the public `cookies` API and names their sites with `publicSuffix`. It has
access to every site's cookies, but passes on only names of sites and counts. No public API lists other
storage, so Fetch does not claim to know of it and shows no sizes. A privileged experiment API could
reach Gecko's quota manager, but would tie Fetch to internals that change without notice with any
GeckoView update.

A site is cleared with `clearDataFromBaseDomain`. In GeckoView 162, `clearDataFromHost` takes only the
cookies of the exact host, so clearing `www.example.com` would leave the sign-in that `example.com`
holds. Two of GeckoView's flags are never used for one site: `SITE_DATA` includes its permissions, and
`AUTH_SESSIONS` ends every site's HTTP sign-ins. Neither call can be limited to private browsing: they
clear regular cookies and leave private ones, while other storage goes in both. That is why a private
tab offers no clearing. GeckoView also reports success whatever Gecko managed to clear, so the cookies are
counted again afterwards.

**Tapped links are held back by a built-in extension.** Previewing a link when it is tapped needs to know that a
load comes from a link. GeckoView asks before every load (`onLoadRequest`), but in GeckoView 162 says neither
the method nor what caused it: a form, a script and a link with a finger on it look alike, and a form's body is
lost once its load is refused. So another small extension (`assets/extensions/linkpreviews`) listens in the page
itself, after the page's own handlers, for a trusted tap on a web link. It holds back only that, and tells
the app the address, where the link is, and whether it asked for a new tab or no referrer. It can see every page,
but is installed only while the setting is on, or from the first preview on until Fetch ends (below), reads nothing but the
tapped link, and passes nothing on from a tab that offers no previews. What it says is checked, as a page's process could say anything. The preview
then loads with the page's session as its referrer (`Loader.referrer`), so the site is told, and its cookies are
sent, as if the link had been followed. A link that keeps its page to itself (`noreferrer`, or a policy of its own)
cannot load that way, and a load without any referrer counts as the user's own, which would give a page's link the
site's `SameSite=Strict` cookies. So it loads with a referrer that is no website: nothing is sent, and it counts as
cross-site. Within one site, where that would leave cookies behind that belong with the link, the engine follows it
itself. A copy of the extension that a run left installed is removed at the next start. Without the extension, or before it has started, links open as usual.

**A link that the page opens itself is told by its call.** Some sites call a tap on a link off and open its address with
`window.open(link.href, "_blank", "noopener")`. A sign-in opens the same way but for `noopener`, with which `window.open` returns null and the new page has no
`opener`. That is what tells the two apart, and only the call has it: Gecko hands GeckoView the flag (`createContentWindow`), which drops it. A
look at the new page's `opener` would come once the window is a tab, and a page can clear its own. So for the length of a tap on a link, or on a card with one in it, the
same extension puts a Proxy in the place of the page's `window.open`:

- **It takes a call for the link** only if that is the tap's first, for the very address of the link, for `_blank`, and asks for `noopener` or `noreferrer` and nothing else.
  Without a link of that address it is a tab, also in a preview, as a button could be a sign-in that asks its server how it went.
- **A card** is what is around the finger up to three quarters of the screen's height, but for buttons and forms. In a preview it does not count: following the link there takes
  the page away, while over a tab the page stays. The path leaves shadow roots out, so a card made as a web component opens a tab.
- **The page notices nothing of the preview.** It gets the null it would get anyway, and is still in sight: no window is made, so there is none to turn
  into a preview, and nothing to undo.
- **Any other call goes on to the engine as it was made.** Compared in Gecko 162 with and without the Proxy: the return value and errors, `opener`, messages, name, referrer,
  `SameSite=Strict` cookies, `Sec-Fetch-*` and the origin of empty windows are the same. Taps on buttons and in forms are not watched at all.
- **It counts for as long as the page has the tap** (`eventPhase`), and is taken away by a timer right after, or by the next tap. A page that kept it has one that does what the original does, as with the console below. A page can tell
  it from the original only by looking at `window.open` around the tap.
- **A `window.open` that is no longer the engine's** stays as it is, so that an ad blocker's is asked first. Such a page's links open tabs.

**The dev console reads pages through a built-in extension.** GeckoView tells an app nothing of what a page logs, requests or stores, and offers
two ways to it. One is remote debugging, Gecko's own DevTools server (`remoteDebuggingEnabled`), which knows everything. But it is a switch for the
whole engine, private tabs included. It opens a socket on the device that a desktop Firefox can then use for as long as it is on, and speaks a protocol
that is made for that Firefox and changes with it, for which Fetch would need a client. So it stays off. The other is a fifth
extension (`assets/extensions/devconsole`), which is what Fetch does. Remote debugging would add breakpoints, the style inspector and what happened before the
console was opened, and Fetch goes without those.

The extension can see every page and change its scripts' console, so it is installed only while the setting is on, and looks at one tab, while the console is
open. What GeckoView 162 does decided the rest:

- **It is Manifest V3**, as only there an extension can run a string as the page's own script whatever the page's policy (`userScripts.execute`). An
  extension may only ask for that permission later on, so Fetch grants it after installing. V3 ends an idle background page, but not one with a port to the app open.
- **Which tab a session has** is told to neither side. The extension asks to update every tab, changing nothing, and only the attached session's
  delegate allows it. No page has to be asked, so none can claim to be another.
- **The page's console functions become Proxies made in the page's own world**, with the extension's function as their trap. Pages keep such functions for good, and a function of
  an extension that is gone throws. Taking the trap out leaves a Proxy that does what the original did.
- **Values are pictured, not copied**, and no getter or trap is run for it, so a page is not told that it is looked at. It can still find out: a wrapped `console.log` prints without its name.
- **Response bodies are read with `filterResponseData`**, attached only once a response's headers say that it is text. The page gets each piece first. The text stays in the extension's process
  until a request is opened.
- **Cookies come from the `cookies` API**, with the user's changes going back the same way, as scripts of a page cannot see HttpOnly ones. Its `remove` goes by address and name, so of two cookies with one name it can
  take the wrong one; writing a cookie anew as expired deletes that one alone. It also keeps cookies that no site could set, such as an insecure `__Host-` one, so the extension refuses those itself.
- **Local and session storage are read in the document**, by a function apart from the page's scripts. Every change names the document it was typed for (`documentId`), so none can land in the next page.
- **A content script cannot be registered for one tab.** While the console is open, a document that opens in another tab starts the script too, is told to stop, and has its console back with nothing told.
- **An ad blocker's block looks like a request the page gave up**, as the engine reports both alike. Tracking Protection's has an error of its own.

**A page's link never loads as the user's own.** A load Fetch asks for with no referrer counts as the user's: the site
gets every cookie it has, `SameSite=Strict` ones too. So a page's link goes one of two ways:

- **In a new window of the engine's.** For a link that asks for one, in a tab on screen, Fetch lets Gecko open it
  (`onNewSession`) and makes the session a tab. Gecko loads it itself, so the cookies, the referrer, a link's own
  `noreferrer`, a frame's standing and a form's body are all as the page asked. The page and its window can reach each other as the web
  allows. GeckoView opens the session a message after it is handed over, so the app hears of it only then.
  A window without an address yet, which sites open at the tap to send on later, is let through too, or `window.open` would
  return nothing. The adapter keeps it to itself, and answers for its first address by the rules a new window's has: the web
  makes it a tab, just as if it had been opened there, an app's link goes to the app, and any other document is refused and the
  window closed. So no page can put up a document of its own making without an address, and one that goes nowhere closes unseen.
- **From the page's session** (`EngineSession.loadLink`), for what Fetch opens itself: held links and images, links for a new
  tab in a preview, which shows them in place, and fallback addresses of links to apps. Gecko takes the page's standing and referrer
  policy from whatever that session shows by then, so the controller first checks that it is still the link's page
  (`LinkSource`), or, for a link within a site, another page of the same origin. Failing that, or for a link in another site's frame
  (told by `triggerUri`, or a held link's `baseUri`), it loads with a referrer that is no website, as above.

GeckoView 162 does not say that a link is `noreferrer`: not in `LoadRequest`, which drops the flag Gecko passes, nor in
`ContextElement`. On the second way the site may therefore learn the page's origin, as the page's own policy has it, from
a link that meant to hide it. A held link's `baseUri` is the frame's word, which a `<base>` can change. Saved tabs do
not record whose address they have, so one restored without an engine state loads as no website's.

**A preview becomes a tab when its page opens a window it may stay in touch with.** The window can only answer a page that is still there, so
loading it in the preview, over the page, loses a sign-in. As a tab the page stays, session and all, and the window is one like any other's:
it closes, is kept open and is suspended by the rules below. A second window over the preview would have needed all of that again for
a page that is no tab. The preview's page is always a tab of its own, never put in the place of the page under it, which the user has not left.

Ordinary links for a new tab should not do that, but GeckoView asks the same about both (`TARGET_WINDOW_NEW`), and drops the flag that says
whether the window has an opener. The page knows: a plain `target="_blank"` link has none by the web's own rules. So in a preview the
extension above holds back just those, in the page's own frames too, after the page's own handlers, and Fetch loads them in place. What is left to the
engine is a window. That errs on the side of a tab, which costs the user a tap where the other mistake costs the sign-in:

- `window.open` with `noopener` for anything but a tapped link (above), and a form for a new window, count as windows, though nothing can come back from them.
- So does a link whose tap the page keeps from the extension (`stopPropagation`), one in another site's frame, and one
  tapped before the extension is there. It is installed with the first preview, and stays, as installing it takes a moment.
- Another site's frame cannot tell whether its page has it sandboxed. Followed by Fetch, its link would lead the whole preview on even where the
  frame may open nothing, so only the engine decides on it.
- A window for an address that an app owns, and that is not known for a sign-in (`SignIn`), still loads in place, as all links to apps do in a
  preview.

Gecko only lets a page open a window at the user's touch, in a preview as in a tab.

**Whether a page may close its tab is Fetch's to say.** GeckoView only passes `window.close()` on
(`onCloseRequest`). Gecko lets it through from a window that a script opened, but also from any with a single document in
its history, whoever opened it, which every tab starts as. So the engine reports it as state (`isCloseRequested`), and
`BrowserController` heeds it only from a session the engine opened for a page, for as long as that session lives and
until the user types an address in it. GeckoView does not say whether a window has an opener (`noopener`), so a tab from a plain
link for a new one counts as well.

A preview goes by the same rule. Its session is always one Fetch made, with a single document at first, so the engine's report alone would let any
page close it. `LinkPeeks` heeds it only for a tapped link that asked for a new tab, as without previews that tap opens a window that may close
itself. A held link's preview, or an ordinary link's, is the user's own. So is one they have expanded, but if its page asked before that, no tab is made of it.

**Only the page that opened a window may bring it back to the front.** Gecko has one window of a name, so a page that opens "its" window again
sends on the one that is open. GeckoView then asks for it to be shown (`onFocusRequest`) and leaves it to the app. Fetch heeds that only for a window the
engine opened for a page, as with closing, and only while the page that opened it is the active tab, right after the user's tap there, with nothing over it.
A page must never pull the user away from another tab, so when in doubt nothing moves. What GeckoView 162 reports, seen on the real engine:

- **A name used again** (`window.open(url, name)`, or a link into it) is a load in the window, with the user's gesture and the opener's address in it
  (`triggerUri`), and then the focus request, without the page calling `focus()`. The two together name the opener, until the window has its new page. If
  the address did not load, as for an app's, the request is ignored.
- **`focus()`** is the request alone, a few seconds after the user's touch at most. It is the very same from the opener and from the window itself:
  one that keeps calling itself is reported as soon as the user taps its opener. So a request alone counts only right after a tap, when page and window are of one site,
  where it makes no difference which of them called.
- **A frame in the opener**, as sign-in buttons are, sends its window on in its own name. That counts right after a tap on the page, unless the address is the window's own.
- **`window.open('', name)`, and an address given to the window's `location`**, are no request for it to be shown, and Fetch makes none of them. A click
  that only steers a window, as for slides, would otherwise take the user there.

So a page that only calls `focus()` on another site's window leaves it behind. Telling who called would take a script in every such window, which could see to it that the window
does not call itself. A window that calls itself in the moment after its opener has sent it on still comes up.

A window cannot call its opener up: closing itself leads back there already.

**The session's address is that of the page on screen.** GeckoView tells of a load as it starts (`onPageStart`), when
the page before it is still up and running, and stays if the load is stopped, never answered, a download or without content. So
`EngineSessionState.url`, and with it the title, the security and the layout, changes only with `onLocationChange`. What the
user asked for is `loadingUrl` until then, for the bar alone (`address`). It comes from what Fetch was told to load, never from the
engine's word, so a page's own load cannot set it. `PageLoad` has the rules, which follow from what GeckoView 162 does:

- **A session without a page** shows where it is going, as there is no page to mistake it for. The page that opened a window can write in it until
  its own page is there, so until then (`isAwaited`) its title, security and first paint are ignored and the app keeps it covered.
- **A page may change its own address during a load** (`pushState`), which `onLocationChange` does not tell from a new page. Only a new page's
  is followed by `onSecurityChange`, and only a page of the same origin can be the page itself. If none follows, the title
  comes back when the load ends.
- **A failed load** (`onLoadError` after `onPageStart`) has taken the page before it down, so the address that failed stays. An address the engine
  refuses outright, such as a blocked port, reports the error alone and leaves the page.
- **A page can hold up a load the user asked for**, with a question or by being busy, before the engine reports a start. The page's
  own address is back while it asks, and after five seconds.

**A frame that has to stand in for a page is read from the view.** `capturePixels` has the engine draw the page
again. On a `TextureView` that left the surface empty for some 200 ms (seen on the software-rendered emulator), a
blank flash in a page that is on screen. So where the user is looking, as when a preview grows into a tab,
`captureFrame` copies what the view already shows (`TextureView.getBitmap`, or `PixelCopy` for a `SurfaceView`).

**Every page is told of the keyboard by Fetch, and its view made shorter.** GeckoView means to do the telling: as a view is attached,
it puts a listener for the keyboard on the window's root view, and passes on what that hears. That is no use to Fetch, for three
reasons that showed on the real engine (FET-161):

- **The root view has room for one listener.** The last view attached takes it from the others, and any view that leaves takes it away. So one
  pane of a split view never heard of the keyboard, nor did a second tab, or a page after another had left.
- **Hearing of it is only half of it.** Gecko takes the keyboard to have shortened the view already, and adds its height back to lay
  the page out as before. In a view that keeps its height, as Fetch's did, even the page that heard left its field behind the keyboard.
- **Gecko scrolls to the field too early.** It does so within half a second of the field asking for the keyboard, which may take longer to
  be up. No public call asks for it again: `SessionTextInput` does, but only for a field that a touch gave the focus, not one that had it
  already, as in a pane the user comes back to.

So `FetchGeckoView` keeps GeckoView's listener to itself, by overriding the public `addWindowInsetsListener`. The app tells each page's view
what the keyboard has of it, and the view then sends GeckoView's own message for the field
(`scrollToFocusedField`). One that gets shorter does so at once, and again with the first frame at the new height, as the engine may act on the first before
it knows that height. The message can only be sent from GeckoView's package, so that one function is in it. A GeckoView that changes the way there
fails the build, and one that changes the message fails `KeyboardTest`.

The page sees what it would in any browser: a smaller visual viewport over the same layout, or a smaller layout if it asks for one
(`interactive-widget`).

The page makes room once each way: when the keyboard is all the way up, and when it sets off to go. On each frame it would be laid
out dozens of times, and as the keyboard sets off it would leave an empty strip above it. In a view that gets shorter, a `TextureView` would stretch
its last frame over the new height, so that frame is held in place until the next.

**What a page has at its foot moves with the bar, frame by frame.** Measured with GeckoView 162 on the emulator at 60 Hz (FET-242), from the
page's own pixels, with a new `setVerticalClipping` on every frame:

- **The engine keeps up.** What is `position: fixed` at the bottom is drawn where it was asked to be, each time, two frames later. The compositor moves
  it, and the page is not laid out. The page hears of a `resize` of its `visualViewport` only.
- **`dvh` follows as well**, and that does lay the page out on each frame. A page of `100dvh` with 400 messages was three to five frames behind, and
  its longest frame took 46 ms.

So the engine is told where the bar will be two frames on (`FootFollower`), and the two stay together. `setDynamicToolbarMaxHeight` stays as it is meanwhile, as each
change of that lays every page out.

**Behind a page that fits the screen, the keyboard is a toolbar to the engine, and the view keeps its height** (FET-242). A page like that, as chats with a list
inside them are, takes what the keyboard has of it for a change of its own size. A view's new height reaches the page with Gecko's next layout of the window around it, but
what the keyboard and the toolbar take goes straight to the page. So a shorter view came in two steps, whatever the order:

- **Told of the keyboard at once,** a page as tall as the screen was taller by all of it for a frame. A list in it that was at its end lost its place.
- **Told once the page had its new size,** it was too short for some 70 ms and then grew. Gemini took that for the keyboard going, and let go of its field.

Now `PageFootRoom` adds the keyboard to the toolbar, and the page changes once. The bar is behind the keyboard, so only what the keyboard takes beyond it is
added: a page of `100dvh` keeps its height, and one that asks to be resized (`interactive-widget=resizes-content`) ends on the keyboard. Before, it ended
above that by what the bar had covered. The engine hears of the keyboard first, as it lays the page out by that only with the next change of the toolbar.

**Every other page still gets a shorter view.** One that scrolls doesn't mind its height changing for a moment, and needs the view to be as short as it looks: the
engine scrolls to a field, and to what Find in page finds, by the height of the view, and doesn't count what a toolbar covers. With a view of full height, a field at the
foot of a long page stayed behind the keyboard. GeckoView doesn't say which kind a page is, so a small built-in extension (`pagefit`) does, as a field gets the focus.

Asked to scroll to the field, Gecko waits for its window to change its size, for half a second at most. A view that keeps its height doesn't, so the view tells of a size one pixel shorter
and at once of its own again (`TextureSurface.remeasure`).

**Every page draws with a render backend of its own.** GeckoView 162 has all pages share two (`gfx.webrender.render-backend-thread-count`), dealt
out in turn. Ten seconds after a page went out of sight it has that page's backend free its memory, and the backend drops the
finished frame of every page it has. One on screen that has not changed since then does not notice until it is given another size, as when a split view
opens or is left: the engine draws at once in the new surface, has no frame to draw, and shows black until the page is laid out again (FET-186).

With none to share, a page frees only its own. That costs each open page's engine three threads, as in every GeckoView before the pool, which
came in 2026 for desktop windows such as tooltips (Mozilla's bug 2042193). Not freeing the memory, or covering a page while it is resized, would have cost more or shown.
GeckoView has no public setting for it, so `withRenderBackendPerPage` is in its package. `SplitViewTest` fails if it stops working.

**A session's window has a size from the start.** GeckoView tells the engine how large a page is only with its first surface, and from the main
thread. A page that loads before that, being quick or because a frame is slow, runs in a window of nothing by nothing. If it goes to its foot then, it
goes past it by all that is to be in sight. As the size comes, Gecko can take it back by that much twice, so that it rests a screen short of its foot (FET-227).
`SelfScrollRepair` cannot put that right: it brings the page and the compositor together, and here the compositor is at the wrong place too.

So `expectSize` tells the engine a size right behind `GeckoSession.open`. GeckoView has no public call for this either, so it is in its package.

It has to be the size that the page then gets. A page that has loaded hears of any other as a `resize`, and is laid out twice (FET-230). From 0 by 0 it did so
too, in every new tab. So the app tells the engine where a page alone on the screen goes (`expectPagesAt`): below the status bar, clear of what is at the sides, and with
room for the full bar, which the engine takes off a page's height. At a start, when the engine can be sooner than the screen, that is by Android's word for the window. `PageTest`
fails if either stops working.

Some pages still hear of one `resize`, if they load before their surface comes:

- In a pane of a split view, a floating window or a preview, whose size is not known as the session opens. They begin with that of a page alone, a preview without room for the bar.
- At a start, with a bar other than the usual one, as the settings are read later.
- In a window that a page opens: GeckoView opens that session, so it has no size until its surface comes.

**Pages are translated by Gecko's own translator.** It is the one of Firefox for Android (Bergamot, in WebAssembly), which GeckoView has behind
`TranslationsController`. It runs on the device: the page's text goes to no server, which a translation service would need. Its languages are not in the APK.

- **What is downloaded, and from where.** Gecko fetches the list of languages, the translator itself (a little over 1 MB) and each language's files through Mozilla's Remote
  Settings (`firefox.settings.services.mozilla.com` for the lists, its attachment CDN for the files), and keeps them in the profile. A language takes some tens of MB for each direction. Every pair goes by way of
  English, so between two others it takes both. Mozilla sees an address asking for a language's file, not for which page. Fetch asks for a language's files only once
  the user has seen the size and tapped the button. Gecko fetches the lists by itself as pages load, with or without this feature.
- **Fetch makes the offers, not Gecko** (`setTranslationsOfferPopup` stays off, and so does everything that translates without being asked). Gecko's own offer comes once for each host until a restart, counting private
  tabs with the others, only for a page that was in sight as it loaded, and also for a page in the user's second language, as on Android it goes by the first alone. Its *never* for a site is a site permission, which clearing
  browsing data removes, and the one for a language a preference that private tabs would write too. So Fetch goes by the language Gecko finds, and keeps both choices in DataStore.
- **How sure Gecko is of a language it does not say.** But it first tells what the page declares, or its text if that says otherwise with some certainty, and only then a guess. `TranslationTracker` takes a language as certain if
  it was the first told. A page that declares none and has little text can still be offered by mistake.
- **The original comes back by loading the page again.** Gecko changes the page's text in place and keeps no copy: `restoreOriginalPage` is a reload, and so is a second translation of a page. The
  sheet says so. Putting text aside in a script of Fetch's own would have to follow every change the page makes meanwhile.
- **Gecko's answers do not say enough.** `translate` succeeds on a page it did nothing with, such as a PDF, and a failed download comes as the same state as any
  other failure. And it says nothing of a page whose text it translated before and still has, so three seconds after the translator is ready the page counts as translated. `TranslationTracker` tells failures apart by what the state had before, and by whether there is still something to download.
- **Sizes are worked out.** GeckoView lists a language as downloaded only with both directions, while translating fetches just the one it needs. So Fetch takes what each direction still misses from the
  language's whole.
- **Gecko notes the last three languages translated to** in a preference, a file, also for private tabs. Fetch puts back what was there before a private translation.
- **Its memory** is a process of its own, which was 210 MB larger while it translated to English, and 310 MB between two others (x86_64 emulator, December 2026). It was gone once the
  translated tab was left.
- **Nothing is reported.** The translator has counters for Mozilla's telemetry, which in GeckoView reach an app only if it asks for them, and Fetch sends nothing on.
- **`PageTranslator` and `EngineSession.translation` are the engine's way of translating**, in place. Another, such as a site that serves a translated copy at an address of its own, is a
  navigation and not a translation of the page that is loaded: Google's, a choice in Settings ([0010](0010-google-translate.md)). So the menu's entry only opens the sheet, and nothing outside that assumes the page stays where it is.

**Background sessions close under memory pressure.** Android 14 and later send only
`TRIM_MEMORY_UI_HIDDEN` and `TRIM_MEMORY_BACKGROUND`, so those are the thresholds that matter:
hidden, the three background tabs shown last stay open; in the background (or on the low-memory
levels older versions send), none do. A suspended tab keeps its engine state and picture and
reopens when shown. A page and the window it opened can only reach each other while both sessions live, and a sign-in
often sends the user to another app for a password or a code. So a tab's opener stays open for as long as the tab does,
whatever keeps it: at most one more session each, but for windows that opened windows. That holds for what
Fetch does; if Android ends the page's process or all of Fetch, the page comes back from its state and the sign-in
starts over. One private session always stays open while private tabs remain, because
Gecko discards the private context, and its sign-ins, with the last one. That goes by the pages
Gecko has, not by the sessions opened: a new one has none for some 300 ms. If the last page went in
that time, private browsing ended and a private download still arriving failed (FET-243). So a private
session that closes while its only successor is on its way really closes once that has its page. The
page lives on that much longer, for five seconds at most: hidden, silent, loading nothing more and refused
every permission. One that uses the camera or microphone closes at once, whatever is lost with it. When
nothing private is on its way, private browsing ends at once.

## Consequences

- A GeckoView update is a one-line change, but must be checked against Kotlin, compileSdk
  and the AAR's declared minimums; the build fails loudly when they disagree.
- Features that Android Components would have provided (download handling, prompts,
  media) are Fetch's own code, inside `:core:engine` or behind its interfaces.
- **Revisit trigger (backend):** default to `SurfaceView` if the `TextureView` costs
  measurable battery or frame time on a target device (ADR 0002 keeps glass legible without
  the blur).
- **Revisit trigger (render backends):** share them again once a GeckoView marks the frame as gone when it frees memory (`ApiMsg::MemoryPressure` in
  WebRender's `render_backend.rs`).
- **Revisit trigger:** reconsider Android Components if more than a third of the adapter
  ends up reimplementing one of its modules unchanged.
