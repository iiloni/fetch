package org.iloni.fetch.browser

import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.DesktopModePolicy
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.PageHold

/** A link or an image the user holds in the tab on screen, until the screen has offered what to do with it. */
data class LinkMenuRequest(
    val tabId: String,
    val isPrivate: Boolean,
    val hold: PageHold,
)

/** A link previewed over the page it is in, in a session that is no tab's until it is kept. */
class LinkPeek internal constructor(
    val sourceTabId: String,
    val isPrivate: Boolean,
    /** The link's own address; the session's state has where it led. */
    val url: String,
    val session: EngineSession,
    /** Where the link is, in the window's pixels, for the preview to come out of; null when not known. */
    val origin: Rect? = null,
) {
    /** How it ended, set before it is gone from the screen's state; null while it is open. */
    @Volatile
    var end: PeekEnd? = null
        internal set

    /** Why it was [kept][PeekEnd.Kept], if its page opened a window of its own; null when the user kept it. */
    @Volatile
    var opened: PeekOpened? = null
        internal set

    /** Whether [session] shows what came of the preview: its page, or the window that opened. */
    fun ledTo(session: EngineSession?): Boolean =
        session != null && (session === this.session || session === opened?.session)
}

/** A window that the page of a preview opened, and that is on screen in its place. */
class PeekOpened internal constructor(
    /** The tab that the preview's page is in now. */
    val openerId: String,
    /** The window's session. */
    val session: EngineSession,
)

/** Where the page of a preview goes that the user keeps ([BrowserController.promotePeek]). */
enum class PeekPlace {
    /** A tab of its own after the one its link is in, which stays open. */
    NewTab,

    /** The tab its link is in, whose page Back returns to. */
    ThisTab,

    /** A tab of its own beside that one, in split view. */
    Beside,
}

/** What became of a preview. */
enum class PeekEnd {
    /** The user is done with it. Its page can still be seen for a moment. */
    Dismissed,

    /** Its page is a tab's now. */
    Kept,

    /** Its page went from under it, as when its tab closed. */
    Closed,
}

/**
 * Links and images held in a page: the [menu] waiting to show for one, and the [peek] at one. Like tabs, a peek
 * lives above any activity, so a fold or a recreation keeps it. It is no tab: it is not in the strip,
 * never saved and records no visit. It takes the browsing mode of the tab it is over, so a private
 * tab's peek is in private browsing, and it closes with that tab, so that it never keeps private
 * browsing's cookies after the last private tab.
 *
 * Its links open in it, those for a new tab too. A window that its page may stay in touch with, as a sign-in does to
 * report back, needs that page to stay: [onWindow] is given it, to [take] the peek for a tab and open the window from there.
 *
 * One the user [dismisses][dismiss] is gone at once for everything but its own way out: its page is still
 * there to be seen for a moment, silenced, before its session closes.
 */
internal class LinkPeeks(
    private val engine: BrowserEngine,
    private val scope: CoroutineScope,
    private val desktopMode: (isPrivate: Boolean, url: String) -> Boolean,
    private val desktopModePolicy: (isPrivate: Boolean) -> DesktopModePolicy,
    private val onDownload: (DownloadRequest, isPrivate: Boolean) -> Unit,
    /** The page of the open peek has opened a window, now the callee's to show or close. */
    private val onWindow: (EngineEvent.OpenInNewTab, window: EngineSession) -> Unit,
) {
    private val mutableMenu = MutableStateFlow<LinkMenuRequest?>(null)
    val menu: StateFlow<LinkMenuRequest?> = mutableMenu.asStateFlow()

    private val mutablePeek = MutableStateFlow<LinkPeek?>(null)
    val peek: StateFlow<LinkPeek?> = mutablePeek.asStateFlow()

    private var following: Job? = null

    /** The last one dismissed, and what closes it. */
    private var leaving: Pair<LinkPeek, Job>? = null

    fun offer(
        tabId: String,
        isPrivate: Boolean,
        hold: PageHold,
    ) {
        if (mutablePeek.value == null) mutableMenu.value = LinkMenuRequest(tabId, isPrivate, hold)
    }

    fun dismissMenu() {
        mutableMenu.value = null
    }

    /**
     * Only the web is previewed: anything else belongs to another app or to the page itself. The site is asked as
     * if the link had been followed in [from], the session whose page has it, and told where that was if
     * [sendsReferrer] ([EngineSession.loadLink]).
     */
    fun open(
        url: String,
        sourceTabId: String,
        isPrivate: Boolean,
        origin: Rect? = null,
        from: EngineSession?,
        sendsReferrer: Boolean = true,
    ) {
        dismissMenu()
        if (LinkKind.of(url) != LinkKind.Web) return
        close()
        val session = engine.createSession(isPrivate = isPrivate, desktopMode = desktopMode(isPrivate, url))
        session.setDesktopModePolicy(desktopModePolicy(isPrivate))
        session.setKeepsTabLinks(true)
        session.setOpensWindows(true)
        // Subscribed before the load can report anything.
        following =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.events.collect { event -> onEvent(session, isPrivate, event) }
            }
        mutablePeek.value = LinkPeek(sourceTabId, isPrivate, url, session, origin)
        session.loadLink(url, from, sendsReferrer)
    }

    /** Closes the peek the user is done with, its page staying in sight for as long as it takes to leave. */
    fun dismiss() {
        val taken = remove(PeekEnd.Dismissed) ?: return
        finishLeaving()
        taken.session.setOpensWindows(false)
        taken.session.stop()
        taken.session.pauseMedia()
        leaving =
            taken to
            scope.launch {
                delay(LEAVING_MS)
                finishLeaving()
            }
    }

    /** Closes the peek at once, and whatever is left of the one before. */
    fun close() {
        remove(PeekEnd.Closed)?.session?.close()
        finishLeaving()
    }

    private fun finishLeaving() {
        val (peek, job) = leaving ?: return
        leaving = null
        job.cancel()
        peek.session.close()
    }

    /** Hands the peek over with its session still open: whoever takes it closes it. */
    fun take(): LinkPeek? = remove(PeekEnd.Kept)

    private fun remove(end: PeekEnd): LinkPeek? {
        val taken = mutablePeek.value ?: return null
        taken.end = end
        following?.cancel()
        following = null
        mutablePeek.value = null
        return taken
    }

    /** [tabId] is the active tab now; a menu or a peek over another one's page goes. */
    fun onShown(tabId: String?) {
        if (mutableMenu.value?.tabId != tabId) dismissMenu()
        if (mutablePeek.value?.sourceTabId != tabId) close()
    }

    fun onTabClosed(tabId: String) {
        if (mutableMenu.value?.tabId == tabId) dismissMenu()
        if (mutablePeek.value?.sourceTabId == tabId || leaving?.first?.sourceTabId == tabId) close()
    }

    private fun onEvent(
        session: EngineSession,
        isPrivate: Boolean,
        event: EngineEvent,
    ) {
        when (event) {
            is EngineEvent.OpenInNewTab -> {
                val window = event.session
                when {
                    window != null -> onWindow(event, window)

                    // The engine opened none, as while the page is off the screen.
                    LinkKind.of(event.url) == LinkKind.Web -> session.followOwn(event.url, event.pageUrl)
                }
            }

            // Only a link for a new tab ([EngineSession.setKeepsTabLinks]).
            is EngineEvent.LinkTapped -> {
                session.loadLink(event.tap.url, from = session, sendsReferrer = event.tap.sendsReferrer)
            }

            is EngineEvent.ExternalAppLink -> {
                event.link.fallbackUrl
                    ?.takeIf { LinkKind.of(it) == LinkKind.Web }
                    ?.let { session.followOwn(it, event.pageUrl) }
            }

            is EngineEvent.DownloadRequested -> {
                onDownload(event.request, isPrivate)
                // The link was a file, not a page: there is nothing to preview.
                if (!session.state.value.hasPainted) close()
            }

            is EngineEvent.LongPressed, is EngineEvent.PageVisited, EngineEvent.ShowToolbarRequested,
            is EngineEvent.PageInput, is EngineEvent.WindowCalled,
            -> {
                Unit
            }
        }
    }

    /** Follows a link to [url] in the session's own page, or in another site's frame there without a [pageUrl]. */
    private fun EngineSession.followOwn(
        url: String,
        pageUrl: String?,
    ) = loadLink(url, from = this, sendsReferrer = pageUrl != null)

    private companion object {
        /** Longer than any way out takes (`PeekWindow`). */
        const val LEAVING_MS = 800L
    }
}
