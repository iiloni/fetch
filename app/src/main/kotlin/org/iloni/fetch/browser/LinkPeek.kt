package org.iloni.fetch.browser

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.DesktopModePolicy
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionSnapshot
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
    sourceTabId: String,
    val isPrivate: Boolean,
    /** The link's own address; the session's state has where it led. */
    val url: String,
    val session: EngineSession,
    origin: Rect? = null,
) {
    /** The tab it is over, whose page has the link; or, for one that was [parked][PeekEnd.Parked], that it came back over. */
    var sourceTabId: String = sourceTabId
        internal set

    /** Where the link is, in the window's pixels, for the preview to come out of; null when not known, or no longer. */
    var origin: Rect? = origin
        internal set

    /**
     * How it ended, set before it is gone from the screen's state; null while it is open. Snapshot state: one still on
     * its way to the pill can become a tab's, and its window has to let go of the page for that.
     */
    var end by mutableStateOf<PeekEnd?>(null)
        internal set

    /** Why it was [kept][PeekEnd.Kept], if its page opened a window of its own; null when the user kept it. */
    @Volatile
    var opened: PeekOpened? = null
        internal set

    /**
     * Whether its page may close it (`window.close()`). As with tabs, only what a page opened may: the preview of a link
     * that asked for a new tab. Any other is the user's own.
     */
    internal var mayCloseItself = false

    /** Whether its page is done, and only the preview's way out is left. */
    internal val isDone: Boolean get() = mayCloseItself && session.state.value.isCloseRequested

    /** Whether it was [parked][PeekEnd.Parked] and is back from there. */
    var isReturned = false
        internal set

    /** What its page last looked like, to show when it comes back until the page has drawn; null for none. */
    @Volatile
    var picture: Bitmap? = null

    /** What its page comes back from, if it closed while parked to give its memory back. */
    internal var snapshot: EngineSessionSnapshot? = null

    /** What hears its page, for as long as it is no tab's. */
    internal var following: Job? = null

    /** What has its page fall silent once it is parked and out of sight, and whether that is done. */
    internal var settling: Job? = null
    internal var isSettled = false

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

    /** A tab of its own after that one, in a window over the page (ADR 0008). */
    Floating,
}

/** What became of a preview. */
enum class PeekEnd {
    /** The user is done with it. Its page can still be seen for a moment. */
    Dismissed,

    /** Its page is a tab's now. */
    Kept,

    /** The user has put it aside for later, its page as it is ([BrowserController.parkedPeek]). */
    Parked,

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
 * there to be seen for a moment, silenced, before its session closes. One they [park] is out of the way until they
 * [bring it back][unpark], over whichever tab they are at by then.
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

    private val parkedPeeks = ParkedPeeks(scope)

    /** The preview put aside in the browsing mode on screen. */
    val parked: StateFlow<LinkPeek?> = parkedPeeks.shown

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
     * [sendsReferrer] ([EngineSession.loadLink]). With [mayCloseItself], the link asked for a window of its own.
     */
    fun open(
        url: String,
        sourceTabId: String,
        isPrivate: Boolean,
        origin: Rect? = null,
        from: EngineSession?,
        sendsReferrer: Boolean = true,
        mayCloseItself: Boolean = false,
    ) {
        dismissMenu()
        if (LinkKind.of(url) != LinkKind.Web) return
        close()
        val session = newSession(url, isPrivate)
        val peek = LinkPeek(sourceTabId, isPrivate, url, session, origin)
        peek.mayCloseItself = mayCloseItself
        // Subscribed before the load can report anything.
        follow(peek)
        mutablePeek.value = peek
        session.loadLink(url, from, sendsReferrer)
    }

    private fun newSession(
        url: String,
        isPrivate: Boolean,
    ): EngineSession =
        engine.createSession(isPrivate = isPrivate, desktopMode = desktopMode(isPrivate, url)).apply {
            setDesktopModePolicy(desktopModePolicy(isPrivate))
            setKeepsTabLinks(true)
            setOpensWindows(true)
        }

    private fun follow(peek: LinkPeek) {
        peek.following =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                launch(start = CoroutineStart.UNDISPATCHED) {
                    peek.session.state.first { it.isCloseRequested }
                    onCloseRequested(peek)
                }
                peek.session.events.collect { event -> onEvent(peek, event) }
            }
    }

    /** The page of [peek] closes itself: it goes as if the user had closed it, wherever it is by now. */
    private fun onCloseRequested(peek: LinkPeek) {
        if (!peek.isDone) return
        when (peek) {
            mutablePeek.value -> dismiss()
            parkedPeeks.of(peek.isPrivate) -> dismissParked(peek.isPrivate)
        }
    }

    /**
     * Puts the peek aside with its page as it is, in the place of one put aside before. Until it is back its page
     * opens nothing, and what it asks for waits.
     */
    fun park() {
        val peek = remove(PeekEnd.Parked, isFollowed = true) ?: return
        finishLeaving()
        peek.session.setOpensWindows(false)
        parkedPeeks.put(peek)?.closeNow()
    }

    /** Has the parked peek be open again, over [tabId], the tab on screen. */
    fun unpark(tabId: String) {
        if (mutablePeek.value != null) return
        val parked = parkedPeeks.takeShown() ?: return
        dismissMenu()
        finishLeaving()
        mutablePeek.value =
            parked.snapshot?.let { reopened(parked, tabId, it) }
                ?: parked.apply {
                    end = null
                    sourceTabId = tabId
                    origin = null
                    isReturned = true
                    isSettled = false
                    session.setShelved(false)
                    session.setOpensWindows(true)
                }
    }

    private fun reopened(
        parked: LinkPeek,
        tabId: String,
        snapshot: EngineSessionSnapshot,
    ): LinkPeek {
        val url =
            parked.session.state.value.url
                .ifEmpty { parked.url }
        val session = newSession(url, parked.isPrivate)
        return LinkPeek(tabId, parked.isPrivate, parked.url, session).also {
            it.isReturned = true
            follow(it)
            if (!session.restore(snapshot)) session.loadLink(url, from = null)
        }
    }

    /** Closes the parked peek: the user is done with it. */
    fun dismissParked(isPrivate: Boolean = parkedPeeks.isPrivate) {
        val taken = parkedPeeks.take(isPrivate) ?: return
        // It may still be on its way to where it waits, its page in sight.
        if (!taken.isSettled) {
            taken.following?.cancel()
            letLeave(taken)
        } else {
            taken.closeNow()
        }
        taken.end = PeekEnd.Dismissed
    }

    /** Closes the peek the user is done with, its page staying in sight for as long as it takes to leave. */
    fun dismiss() {
        letLeave(remove(PeekEnd.Dismissed) ?: return)
    }

    private fun letLeave(taken: LinkPeek) {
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

    /**
     * Hands the peek over with its session still open: whoever takes it closes it. There is nothing to keep of one whose
     * page has just closed itself.
     */
    fun take(): LinkPeek? {
        if (mutablePeek.value?.isDone == true) {
            dismiss()
            return null
        }
        return remove(PeekEnd.Kept)
    }

    private fun LinkPeek.closeNow() {
        end = PeekEnd.Closed
        following?.cancel()
        session.close()
    }

    private fun remove(
        end: PeekEnd,
        isFollowed: Boolean = false,
    ): LinkPeek? {
        val taken = mutablePeek.value ?: return null
        taken.end = end
        if (!isFollowed) taken.following?.cancel()
        mutablePeek.value = null
        return taken
    }

    /** [tabId] is the active tab now, in private browsing or not; a menu or a peek over another one's page goes. */
    fun onShown(
        tabId: String?,
        isPrivate: Boolean,
    ) {
        if (mutableMenu.value?.tabId != tabId) dismissMenu()
        if (mutablePeek.value?.sourceTabId != tabId) close()
        parkedPeeks.onModeShown(isPrivate)
    }

    fun onTabClosed(tabId: String) {
        if (mutableMenu.value?.tabId == tabId) dismissMenu()
        if (mutablePeek.value?.sourceTabId == tabId || leaving?.first?.sourceTabId == tabId) close()
    }

    /** The last private tab closed, and nothing private may outlive it. */
    fun endPrivateBrowsing() {
        parkedPeeks.take(isPrivate = true)?.closeNow()
        if (leaving?.first?.isPrivate == true) finishLeaving()
    }

    /** Memory is short: a parked peek can do without its page. */
    suspend fun giveMemoryBack() = parkedPeeks.giveMemoryBack()

    private fun onEvent(
        peek: LinkPeek,
        event: EngineEvent,
    ) {
        val session = peek.session
        val isParked = peek.end == PeekEnd.Parked
        when (event) {
            is EngineEvent.OpenInNewTab -> {
                val window = event.session
                when {
                    // Asked for as it was being parked. A page nobody is looking at opens nothing.
                    isParked -> window?.close()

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
                    ?.let {
                        // As a tab's: it has something to show after all, even if the page closes itself after the link.
                        peek.mayCloseItself = false
                        session.followOwn(it, event.pageUrl)
                    }
            }

            is EngineEvent.DownloadRequested -> {
                when {
                    // The link was a file, not a page: there is nothing to preview.
                    !session.state.value.hasPainted -> {
                        onDownload(event.request, peek.isPrivate)
                        if (isParked) parkedPeeks.take(peek.isPrivate)?.closeNow() else close()
                    }

                    // As from a tab in the background.
                    isParked -> {
                        event.request.close()
                    }

                    else -> {
                        onDownload(event.request, peek.isPrivate)
                    }
                }
            }

            is EngineEvent.LongPressed, is EngineEvent.PageVisited, EngineEvent.ShowToolbarRequested,
            EngineEvent.PageTapped, is EngineEvent.WindowCalled,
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

    companion object {
        /** Longer than any way out takes (`PeekWindow`). */
        const val LEAVING_MS = 800L
    }
}
