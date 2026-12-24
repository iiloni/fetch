package org.iloni.fetch.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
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
)

/**
 * Links and images held in a page: the [menu] waiting to show for one, and the [peek] at one. Like tabs, a peek
 * lives above any activity, so a fold or a recreation keeps it. It is no tab: it is not in the strip,
 * never saved and records no visit. It takes the browsing mode of the tab it is over, so a private
 * tab's peek is in private browsing, and it closes with that tab, so that it never keeps private
 * browsing's cookies after the last private tab.
 */
internal class LinkPeeks(
    private val engine: BrowserEngine,
    private val scope: CoroutineScope,
    private val desktopMode: (isPrivate: Boolean, url: String) -> Boolean,
    private val desktopModePolicy: (isPrivate: Boolean) -> DesktopModePolicy,
    private val onDownload: (DownloadRequest, isPrivate: Boolean) -> Unit,
) {
    private val mutableMenu = MutableStateFlow<LinkMenuRequest?>(null)
    val menu: StateFlow<LinkMenuRequest?> = mutableMenu.asStateFlow()

    private val mutablePeek = MutableStateFlow<LinkPeek?>(null)
    val peek: StateFlow<LinkPeek?> = mutablePeek.asStateFlow()

    private var following: Job? = null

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

    /** Only the web is previewed: anything else belongs to another app or to the page itself. */
    fun open(
        url: String,
        sourceTabId: String,
        isPrivate: Boolean,
    ) {
        dismissMenu()
        if (LinkKind.of(url) != LinkKind.Web) return
        close()
        val session = engine.createSession(isPrivate = isPrivate, desktopMode = desktopMode(isPrivate, url))
        session.setDesktopModePolicy(desktopModePolicy(isPrivate))
        // Subscribed before the load can report anything.
        following =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.events.collect { event -> onEvent(session, isPrivate, event) }
            }
        mutablePeek.value = LinkPeek(sourceTabId, isPrivate, url, session)
        session.loadUrl(url)
    }

    fun close() {
        take()?.session?.close()
    }

    /** Hands the peek over with its session still open: whoever takes it closes it. */
    fun take(): LinkPeek? {
        val taken = mutablePeek.value ?: return null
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
        if (mutablePeek.value?.sourceTabId == tabId) close()
    }

    private fun onEvent(
        session: EngineSession,
        isPrivate: Boolean,
        event: EngineEvent,
    ) {
        when (event) {
            // A preview opens nothing of its own: where its links lead shows in the preview.
            is EngineEvent.OpenInNewTab -> {
                if (LinkKind.of(event.url) == LinkKind.Web) session.loadUrl(event.url)
            }

            is EngineEvent.ExternalAppLink -> {
                event.link.fallbackUrl
                    ?.takeIf { LinkKind.of(it) == LinkKind.Web }
                    ?.let(session::loadUrl)
            }

            is EngineEvent.DownloadRequested -> {
                onDownload(event.request, isPrivate)
                // The link was a file, not a page: there is nothing to preview.
                if (!session.state.value.hasPainted) close()
            }

            is EngineEvent.LongPressed, is EngineEvent.PageVisited, EngineEvent.ShowToolbarRequested -> {
                Unit
            }
        }
    }
}
