package org.iloni.fetch.core.engine

import android.content.Intent
import android.graphics.Bitmap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * One browsing context: a page, its history and its rendering. A session outlives the
 * views that show it, so an activity can be recreated, or a fold can resize the window,
 * without reloading the page: [EngineSurface] attaches and detaches it.
 *
 * Methods must be called on the main thread.
 */
interface EngineSession : AutoCloseable {
    val isPrivate: Boolean

    /** What the page is and what navigation allows. Changes a few times per load. */
    val state: StateFlow<EngineSessionState>

    /**
     * Whether the surface showing this session has drawn its page: false from the moment an
     * [EngineSurface] takes the session until the page's first frame is in it, and while nothing
     * shows it. [EngineSessionState.hasPainted] is about the page, and stays true for a tab in the
     * background; a tab coming back needs this one, since its new surface is empty at first.
     */
    val surfacePainted: StateFlow<Boolean>

    /**
     * The page's vertical scroll position. Kept apart from [state] because it changes every
     * frame while the page scrolls; collect it where the change is consumed, not in
     * composition. Conflation is safe: the distance between any two values is exact, unless
     * [EngineScroll.placements] changed between them.
     */
    val scroll: StateFlow<EngineScroll>

    /** One-off notices from the page to the app: requests for the chrome, new tabs, visits. */
    val events: Flow<EngineEvent>

    /**
     * Counts up each time the session's [saved state][saveState] changes: a navigation, a
     * scroll, a form edit. Collect it to know when to persist; it never changes for a private
     * session, which is never persisted.
     */
    val savedStateVersion: StateFlow<Long>

    /**
     * The oldest dialog the page is waiting on (`alert()`, a `<select>`, a file input, HTTP
     * authentication), or null. The page stays paused until it is answered; the next one
     * follows. Closing the session dismisses whatever is left.
     */
    val prompt: StateFlow<EnginePromptRequest?>

    /**
     * The oldest permission the engine is waiting on: a site asking for a capability, or the
     * Android permission the engine needs to serve it, or null. Closing the session denies
     * whatever is left.
     */
    val permissionRequest: StateFlow<EnginePermissionRequest?>

    /**
     * The icon of the last page that had one, loaded a moment after the page. It says which
     * page that was ([EngineFavicon.pageUrl]), which may no longer be the one showing. A private
     * session's is requested inside private browsing, and neither kind sends cookies.
     */
    val favicon: StateFlow<EngineFavicon?>

    /**
     * PROTOTYPE (FET-242): how tall the bar is that the page fixes to its foot, as a share of the page's width, by the page's own word;
     * 0 without a clear one, or unless [BrowserEngine.setMeasuresFootBars].
     */
    val footBar: StateFlow<Float> get() = NoFootBar

    /**
     * Whether the page fits the screen and doesn't scroll itself, as a chat with a list inside it, by the page's own word. Known from when a
     * field in it got the focus, and false before.
     */
    val fitsScreen: Boolean get() = false

    /** Loads [url] as given; resolve typed input with [AddressResolver] first. */
    fun loadUrl(url: String)

    /**
     * Loads [url], a link in the page [from] shows, as if the user had followed it there: the site is told
     * where they come from as far as that page allows, and gets the cookies it would get then. Without
     * [sendsReferrer], or with no session that shows the page any more, it is told nothing, and the load counts
     * as one from some other site: never as the user's own, which [loadUrl] is, or a page could have a link pass
     * for an address they typed.
     */
    fun loadLink(
        url: String,
        from: EngineSession?,
        sendsReferrer: Boolean = true,
    )

    /**
     * Leaves the page for a blank one, over which the app shows its new tab page. It takes a place in the history
     * after the page, which [goBack] then returns to, whether or not the user ever touched it. A page that is
     * still to come is given up at once.
     */
    fun loadBlank()

    /**
     * Whether a link that asks for a new window gets one while the page is on screen, which the engine loads
     * itself ([EngineEvent.OpenInNewTab.session]); not at first. Otherwise the engine only tells of the link,
     * and refuses a window without an address.
     */
    fun setOpensWindows(opens: Boolean)

    /**
     * Whether links the user taps here may be handed over ([EngineEvent.LinkTapped]), as
     * [BrowserEngine.setLinkPreviews] says; not at first. It can change under a page.
     */
    fun setOffersLinkPreviews(offers: Boolean)

    /**
     * Whether links the user taps here that only ask for a new tab are handed over ([EngineEvent.LinkTapped]),
     * whichever are previewed; not at first. That tells them from the windows a page may stay in touch with, which
     * it opens as ever ([setOpensWindows]). A page's doubtful ones count as those, and so does a link tapped before the
     * engine is ready to tell.
     */
    fun setKeepsTabLinks(keeps: Boolean)

    /**
     * Loads the page again. With [bypassCache] (a hard refresh) everything on it comes from the
     * network, past the engine's caches and any proxy's.
     */
    fun reload(bypassCache: Boolean = false)

    fun stop()

    fun goBack()

    fun goForward()

    /**
     * Asks sites for their desktop (or mobile) layout. Without [reload] the change applies
     * from the next navigation, so the current page is neither lost to it nor laid out anew (ADR 0003), and
     * [EngineSessionState.desktopMode] keeps the current page's mode until then.
     */
    fun setDesktopMode(
        enabled: Boolean,
        reload: Boolean = false,
    )

    /**
     * Who chooses each page's layout as it is about to be requested, in place of what
     * [setDesktopMode] last asked for. That still decides for Back, Forward and a session without
     * a policy.
     */
    fun setDesktopModePolicy(policy: DesktopModePolicy?)

    /**
     * The tallest the chrome over the bottom of the page can get, in pixels. The engine lays
     * out `position: fixed` content and viewport units with it, so set it when the chrome's
     * size changes, not while it animates.
     */
    fun setDynamicToolbarMaxHeight(heightPx: Int)

    /**
     * How much of the bottom of the page the chrome covers right now, in pixels, from 0 to
     * the [dynamic maximum][setDynamicToolbarMaxHeight]. Bottom-anchored fixed content stays
     * above it.
     */
    fun setVisibleToolbarHeight(heightPx: Int)

    /**
     * Whether that chrome is [behind] the keyboard of the page for now, which then reaches down to the keyboard. What it covered as
     * that began counts as the keyboard's, so that the page keeps its layout, `dvh` included: one that is as tall as the screen, as
     * chats are, would otherwise grow by it, and a list in it that was at its end not find back there. What [setVisibleToolbarHeight]
     * says meanwhile counts from the end of it on.
     */
    fun setToolbarBehindKeyboard(behind: Boolean)

    /**
     * Scrolls the page to its top, for the user: [scroll] follows as if they had done it. It gets there at once unless [smooth].
     */
    fun scrollToTop(smooth: Boolean = true)

    /** Leaves page-requested fullscreen (a video, a game). */
    fun exitFullScreen()

    /**
     * Plays, pauses or stops the page's active media, as the system's media controls ask
     * ([EngineSessionState.media]). Each does nothing when the page has no active media.
     */
    fun playMedia()

    fun pauseMedia()

    fun stopMedia()

    /**
     * Puts the page aside, or takes it back: a tab the user closed that may still return. While
     * [shelved], the page is hidden as far as it can tell and makes no sound: what it plays is paused, which
     * it otherwise is not in the background, and the page is muted. Taken back, it goes on from there.
     */
    fun setShelved(shelved: Boolean)

    /**
     * The page here took the place of [session]'s, as a kept link preview does: [saveState] and [snapshot] have
     * that one's history before this one's, so a session rebuilt from them goes Back into it, and that one's alone
     * until this one has a page. The two stay two
     * sessions as long as both are open, and [state] says nothing of it. What [session] last had counts, closed too.
     */
    fun setHistoryBefore(session: EngineSession)

    /**
     * The engine's serialized state for this session: back and forward history, scroll
     * positions and form contents, to restore the tab after the process dies. Null before the
     * first page, and always for a private session, whose state is never written anywhere.
     */
    fun saveState(): String?

    /**
     * Asks the engine to bring [saveState] up to date now. It otherwise gathers changes, a
     * scroll above all, for a while first, which loses them if the process ends meanwhile.
     * [savedStateVersion] changes when it has.
     */
    fun flushState()

    /**
     * Rebuilds the session from [serialized], a value [saveState] returned, possibly in an
     * earlier process. The page loads from it, and [state] shows its address at once. False
     * when [serialized] cannot be read, leaving the session as it was.
     */
    fun restoreState(serialized: String): Boolean

    /**
     * Everything needed to reopen this session in this process once it has closed, brought up
     * to date first: how a background tab gives its memory back. Unlike [saveState] it also
     * works for a private session, because the result cannot leave memory. Null before the
     * first page.
     */
    suspend fun snapshot(): EngineSessionSnapshot?

    /** Rebuilds the session from [snapshot], as [restoreState] does from a saved state. */
    fun restore(snapshot: EngineSessionSnapshot): Boolean

    /**
     * A picture of the page as it is shown, scaled to at most [maxWidthPx] wide, for the tab
     * switcher. Null when the session is not on screen or shows nothing yet.
     */
    suspend fun captureThumbnail(maxWidthPx: Int = THUMBNAIL_MAX_WIDTH_PX): Bitmap?

    /**
     * The frame on screen now, at full size, to stand in for the page as it moves to another surface. Unlike for
     * [captureThumbnail] the engine draws nothing for it, which can leave the surface empty for a moment.
     */
    suspend fun captureFrame(): Bitmap?

    /**
     * The colors behind the top and the bottom of the page as it is shown: the most common
     * color along each edge, so text, icons and other details there do not count
     * ([pageBackgroundColor]), and the page's background at its top ([pageSideColor]). Read
     * from a small picture of the page, cheap enough to ask a few times a second, but not on
     * every frame of a scroll. Null when the session is not on screen, shows a blank page or
     * nothing yet, or its pixels cannot be read back.
     */
    suspend fun samplePageEdgeColors(): PageEdgeColors?

    /**
     * Find in page: what is searched for, which match is selected and how many there are.
     * Results arrive from the page after each call below, so the counts may trail the query
     * for a moment.
     */
    val findState: StateFlow<EngineFindState>

    /**
     * Highlights every match of [query] in the page and selects the next one, scrolling it into
     * view; called again as the query is typed. An empty [query] is the same as [clearFind].
     */
    fun findInPage(query: String)

    /** Selects the match after the current one, wrapping at the end of the page. */
    fun findNext()

    /** Selects the match before the current one, wrapping at the start of the page. */
    fun findPrevious()

    /** Ends find in page: removes the highlights and resets [findState]. */
    fun clearFind()

    /** The page's language, and its translation. It starts over with each page. */
    val translation: StateFlow<PageTranslation>

    /**
     * Translates the page in place, downloading what that still needs ([PageTranslator.downloadSize]). One that is
     * translated already is loaded again first. How it goes is in [translation].
     */
    fun translate(pair: LanguagePair)

    /** Shows the page as it was before [translate], or calls that off. It loads the page again. */
    fun showOriginal()

    /**
     * The text selected in the page while the app offers actions for it ([setOffersSelectionActions]), or
     * null. It stays while the page scrolls under it or its ends are dragged, and is gone once it is out of
     * view. Text in a field the user can type into is not here: Android's own toolbar has it.
     */
    val selection: StateFlow<PageSelection?>

    /**
     * Whether the app shows what can be done with [selection]; Android's floating toolbar does while it
     * does not, as at first. It can change while text is selected, which then changes hands.
     */
    fun setOffersSelectionActions(offers: Boolean)

    /** Copies [selection] as the page has it, formatting and all; from a private session marked as sensitive. */
    fun copySelection()

    /** Selects everything in the page. */
    fun selectAll()

    /** Selects nothing. It leaves alone what Android's toolbar has. */
    fun clearSelection()

    /**
     * To be called before the app gives the page the focus by itself. A field that has the focus in the page then brings up no
     * keyboard until the user touches the page, types or acts on it in another way.
     */
    fun holdKeyboard()

    /**
     * Asks for the picture of [image], which was held in this session's page, inside the session's own
     * browsing mode. It goes on if the session closes meanwhile. Whatever fails is a
     * [PageImageResult.Failed]; the picture itself is the caller's to read and close.
     */
    suspend fun loadImage(image: PageImage): PageImageResult

    override fun close()

    companion object {
        /** Wide enough for a tab card in a two-column grid on a large phone. */
        const val THUMBNAIL_MAX_WIDTH_PX = 480
    }
}

/**
 * A closed session's history, scroll positions and form contents, held in memory only. It is
 * opaque and has no serialized form on purpose, so a private tab's can never be written down.
 */
interface EngineSessionSnapshot

/** A session's page and navigation state. */
data class EngineSessionState(
    /**
     * The address of the page on screen, which everything that goes by the page's site goes by; empty before
     * the first navigation. While the session has had no page yet ([isAwaited]) it is the one on its way.
     */
    val url: String = "",
    /**
     * An address the user asked for (typed, a bookmark, Back) that is still loading while the page at [url] is
     * up. Never one the page itself loads: it could have any site's shown over its own content.
     */
    val loadingUrl: String? = null,
    /**
     * Nothing has come of [url] yet, or it could not be loaded: whatever the session does show is not that page,
     * and may be from the page that opened this window. The app keeps it covered.
     */
    val isAwaited: Boolean = false,
    val title: String = "",
    val isLoading: Boolean = false,
    /** Load progress from 0 to 100. */
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    /** Whether the page and everything it loaded came over a verified secure connection. */
    val isSecure: Boolean = false,
    val isPrivate: Boolean = false,
    /** The layout the current page was loaded in, desktop or mobile. */
    val desktopMode: Boolean = false,
    /** The page asked for fullscreen (usually a video); the chrome steps aside. */
    val isFullScreen: Boolean = false,
    /** The page's controllable media, for the system's media controls and picture-in-picture. */
    val media: MediaPlaybackState = MediaPlaybackState(),
    /** The page is using the camera or the microphone (a call), which closing it would end. */
    val isCapturing: Boolean = false,
    /**
     * Whether the session has drawn a page since it opened (or since its content process was
     * replaced). Until then its surface shows only the engine's blank color, so the app covers
     * it. A page that could not be loaded has it start over. It stays true from page to page: the
     * engine keeps the old one up until the next paints.
     */
    val hasPainted: Boolean = false,
    /**
     * The page has asked to be closed (`window.close()`), and stays asked. The engine allows that to a window a
     * page opened, but also to any session with nothing before the page in its history, whoever opened it: the
     * app has to know which it is.
     */
    val isCloseRequested: Boolean = false,
) {
    /** Nothing has been loaded, or only `about:blank`: the app shows its own new tab content. */
    val isBlank: Boolean get() = url.isEmpty() || url == ABOUT_BLANK

    /** The page at [url] is what the session shows. */
    val hasPage: Boolean get() = !isBlank && !isAwaited

    /** The address to show the user: where they are going, or where they are. */
    val address: String get() = loadingUrl ?: url

    companion object {
        const val ABOUT_BLANK = "about:blank"
    }
}

/** The page's vertical scroll position and the last change to it, in engine pixels. */
data class EngineScroll(
    val scrollY: Int = 0,
    val deltaY: Int = 0,
    /**
     * Counts up each time a page is put at a position rather than scrolled to it: a new page
     * at its top, a restored one where it was left, or one that the user has yet to touch and that
     * scrolls itself. The distance from before means nothing.
     */
    val placements: Int = 0,
) {
    val direction: ScrollDirection
        get() =
            when {
                deltaY > 0 -> ScrollDirection.Down
                deltaY < 0 -> ScrollDirection.Up
                else -> ScrollDirection.None
            }

    /** The position after the page scrolled to [newScrollY]. */
    fun scrolledTo(newScrollY: Int): EngineScroll = copy(scrollY = newScrollY, deltaY = newScrollY - scrollY)

    /** The position after a page was put at [newScrollY] without scrolling there. */
    fun placedAt(newScrollY: Int): EngineScroll =
        EngineScroll(scrollY = newScrollY, deltaY = 0, placements = placements + 1)
}

/** Which way the page content moved: [Down] reveals content further down the page. */
enum class ScrollDirection { Up, Down, None }

sealed interface EngineEvent {
    /** The page wants the chrome back, e.g. it focused an input or scrolled to the top by script. */
    data object ShowToolbarRequested : EngineEvent

    /**
     * The user followed a link meant for a new window (`target="_blank"`), or a script opened one as they
     * touched the page. It belongs in a new tab beside this one, in the same browsing mode. A window that was
     * opened empty is told of once its page has sent it somewhere.
     */
    data class OpenInNewTab(
        val url: String,
        /** The page the link is in, or null when it is in a frame of another site there. */
        val pageUrl: String? = null,
        /**
         * The new window, where the engine is loading [url] just as the page asked for it, which nothing the app
         * could load does as well: only the engine knows of a link's own `noreferrer`. Whoever hears of it makes
         * it a tab's or closes it. Null when the engine has not loaded the link ([EngineSession.setOpensWindows]).
         */
        val session: EngineSession? = null,
    ) : EngineEvent

    /**
     * The user followed a link that opens in another app (spec: Links open where Android sends
     * them). The engine has not loaded it; the app starts [link] or falls back to the tab.
     */
    data class ExternalAppLink(
        val link: ExternalLink,
        /** The page the link is in, or null when it is in a frame of another site there or hides its page. */
        val pageUrl: String? = null,
    ) : EngineEvent

    /**
     * A regular session committed a top-level web page: one visit for history. Never sent by a
     * private session, for a redirect that led elsewhere, or for an error page.
     */
    data class PageVisited(
        val url: String,
    ) : EngineEvent

    /**
     * The page led to a response the engine will not display (an attachment, an unknown type).
     * Nothing has been saved; the app decides whether to download it, and owns the response's
     * body from here on: it must save or close [request].
     */
    data class DownloadRequested(
        val request: DownloadRequest,
    ) : EngineEvent

    /**
     * The user tapped a link that is to be previewed ([BrowserEngine.setLinkPreviews]) or kept
     * ([EngineSession.setKeepsTabLinks]). The engine has not followed it, and will not.
     */
    data class LinkTapped(
        val tap: LinkTap,
    ) : EngineEvent

    /** The user held a finger on a link or an image. What to offer for it is up to the app. */
    data class LongPressed(
        val hold: PageHold,
    ) : EngineEvent

    /** The user tapped the page, whatever it makes of it. */
    data object PageTapped : EngineEvent

    /**
     * This page is a window that is to come to the front: another page has sent it to an address by its name, or
     * called `focus()` on it, or the window has done so itself. The engine does not say which, and reports it only
     * within a few seconds of the user's touch.
     */
    data class WindowCalled(
        /** The page or frame that has just sent the window on at the user's touch, itself included; null when none has. */
        val sentFrom: String? = null,
    ) : EngineEvent
}

/**
 * A link that leaves the browser for another app. [intent] is safe to start from a page: it
 * only reaches activities that accept links from browsers, grants no access to Fetch's data,
 * and never resolves to a browser, so a handoff cannot bounce back into Fetch.
 */
data class ExternalLink(
    /** The address the page asked for. */
    val uri: String,
    val intent: Intent,
    /**
     * A web address to load in the tab instead, when no app opens the link or the user
     * chooses to stay: the link itself for a web link, or an `intent:` link's fallback.
     */
    val fallbackUrl: String?,
) {
    /** A web address an app claimed, rather than a scheme only apps can open. */
    val isWebLink: Boolean get() = LinkKind.of(uri) == LinkKind.Web
}

private val NoFootBar: StateFlow<Float> = MutableStateFlow(0f)
