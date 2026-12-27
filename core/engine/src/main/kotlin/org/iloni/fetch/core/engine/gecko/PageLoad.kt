package org.iloni.fetch.core.engine.gecko

import android.net.Uri
import org.iloni.fetch.core.engine.EngineSessionState
import java.net.IDN

/**
 * Keeps [EngineSessionState] about the page on screen while another is on its way. GeckoView tells of a load
 * as it starts, when the page before it is still up and running and may well stay: the load can be stopped, turn
 * out a download, or never be answered. So the address, title, security and layout are only taken over once
 * their page is there (ADR 0001).
 *
 * Each function is something the user or GeckoView did, and returns the state from then on.
 */
internal class PageLoad(
    desktopMode: Boolean,
    /** Another page has taken the place of the one before. */
    private val onArrived: () -> Unit = {},
) {
    /** The address the user asked for, until its load starts. */
    private var asked: String? = null

    /** A load has started, and its page is still to come. */
    var isUnderWay = false
        private set

    /** The address of the load under way, or of the last one. */
    private var startedUrl: String? = null

    /** The address of a load the user stopped before anything came of it, until another starts. */
    private var givenUpUrl: String? = null

    private var loadingMode = desktopMode

    /** The layout the page on screen was loaded in; [loadingMode] is that of the page on its way. */
    var pageMode = desktopMode
        private set

    /** The title from before the address changed during a load, until it is known whether another page came. */
    private var replacedTitle: String? = null

    /** Whether the page gave a title, rather than keeping the one of the page before at its address. */
    private var titleReported = false

    /** The user asked for [url]. It shows at once: only what the user asks for does before its page is there. */
    fun asked(
        state: EngineSessionState,
        url: String,
    ): EngineSessionState {
        asked = url
        return if (state.isBlank) state else state.copy(loadingUrl = url.takeUnless { it == state.url })
    }

    /** The user goes back or forward, to [url] as far as that is known. It shows once the load starts. */
    fun expected(
        state: EngineSessionState,
        url: String?,
    ): EngineSessionState {
        asked = url
        return state.copy(loadingUrl = null)
    }

    /** What the user asked for has not started: the page may be keeping them, and shows as itself meanwhile. */
    fun heldUp(state: EngineSessionState): EngineSessionState =
        if (asked != null) state.copy(loadingUrl = null) else state

    /** What the user asked for is not going to load, unless it already does. */
    fun forgotten(state: EngineSessionState): EngineSessionState {
        if (asked == null) return state
        asked = null
        return state.copy(loadingUrl = null)
    }

    /** The user leaves for a blank page before the one at its address has come: there is nothing to keep up meanwhile. */
    fun abandoned(state: EngineSessionState): EngineSessionState {
        lost()
        return state.copy(
            url = EngineSessionState.ABOUT_BLANK,
            loadingUrl = null,
            isAwaited = false,
            title = "",
            isLoading = false,
            isSecure = false,
            hasPainted = false,
        )
    }

    /** This empty window is on its way to [url] after all, for which the load has started. */
    fun sent(
        state: EngineSessionState,
        url: String,
    ): EngineSessionState {
        asked = null
        isUnderWay = true
        startedUrl = url
        givenUpUrl = null
        loadingMode = state.desktopMode
        replacedTitle = null
        titleReported = false
        return EngineSessionState(
            url = url,
            isAwaited = true,
            isLoading = true,
            isPrivate = state.isPrivate,
            desktopMode = state.desktopMode,
        )
    }

    /** A load of [url] started, in [desktopMode]. */
    fun started(
        state: EngineSessionState,
        url: String,
        desktopMode: Boolean,
    ): EngineSessionState {
        // The page may have set off by itself just before.
        val isAsked = asked?.let { isSameHost(it, url) } == true
        val loadingUrl = if (isAsked) asked.takeIf { state.hasPage } else state.loadingUrl.takeIf { asked != null }
        if (isAsked) asked = null
        isUnderWay = true
        startedUrl = url
        givenUpUrl = null
        loadingMode = desktopMode
        replacedTitle = null
        titleReported = false
        val loading =
            state.copy(isLoading = true, progress = 0, loadingUrl = loadingUrl?.takeUnless { it == state.url })
        // With no page to mislead about, it shows where it is going; what is in the session until then does not.
        if (!state.hasPage) {
            return loading.copy(
                url = url,
                isAwaited = !isBlankAddress(url),
                title = if (url == state.url) state.title else "",
                isSecure = false,
                desktopMode = desktopMode,
                hasPainted = false,
            )
        }
        return loading.copy(
            // A reload in the other layout is a switch the user just made.
            desktopMode = if (url == state.url) desktopMode else state.desktopMode,
        )
    }

    /** The app chose the layout of the page on its way, or of the one a server sent it on to. */
    fun modeChosen(desktopMode: Boolean) {
        if (isUnderWay) loadingMode = desktopMode
    }

    /**
     * The address is now [url]. During a load that is the new page, or the one on screen changing its own
     * (`pushState`), which GeckoView tells alike. Only a new page's security follows at once ([secured]), and a page
     * cannot take the address of another site. Neither is the end of what the user has asked for since.
     */
    fun moved(
        state: EngineSessionState,
        url: String,
    ): EngineSessionState {
        if (asked?.substringBefore('#') == url.substringBefore('#')) asked = null
        val mayBeSame = state.hasPage && mayBeSamePage(state.url, url)
        val loadingUrl = state.loadingUrl.takeIf { asked != null || (mayBeSame && isUnderWay) }
        if (mayBeSame && !isUnderWay) return state.copy(url = url, loadingUrl = loadingUrl)
        val title = replacedTitle ?: state.title
        if (mayBeSame) replacedTitle = title else arrived()
        titleReported = false
        return state.copy(
            url = url,
            loadingUrl = loadingUrl?.takeUnless { it == url },
            isAwaited = false,
            title = if (url == state.url) state.title else "",
            isSecure = mayBeSame && state.isSecure,
            desktopMode = if (mayBeSame) state.desktopMode else pageMode,
        )
    }

    private fun arrived() {
        replacedTitle = null
        if (isUnderWay) pageMode = loadingMode
        isUnderWay = false
        onArrived()
    }

    fun secured(
        state: EngineSessionState,
        isSecure: Boolean,
    ): EngineSessionState {
        if (!state.hasPage) return state
        if (replacedTitle == null) return state.copy(isSecure = isSecure)
        arrived()
        return state.copy(
            isSecure = isSecure,
            desktopMode = pageMode,
            loadingUrl = state.loadingUrl.takeIf { asked != null },
        )
    }

    /** The page's title is [title]. An empty one while it loads only means it has not come to it yet. */
    fun titled(
        state: EngineSessionState,
        title: String,
    ): EngineSessionState {
        if (!state.hasPage) return state
        if (title.isNotEmpty()) titleReported = true
        return if (title.isEmpty() && state.isLoading) state else state.copy(title = title)
    }

    /**
     * [url] cannot be loaded. If its load had started, nothing is left of the page before; one the engine
     * refuses to start leaves it be.
     */
    fun failed(
        state: EngineSessionState,
        url: String,
    ): EngineSessionState {
        val isRefused = asked?.let { isSameHost(it, url) } == true
        if (!isUnderWay || isRefused || isBlankAddress(url)) return forgotten(state)
        replacedTitle = null
        return state.copy(
            url = url,
            loadingUrl = state.loadingUrl.takeIf { asked != null },
            isAwaited = true,
            title = if (url == state.url) state.title else "",
            isSecure = false,
            desktopMode = loadingMode,
            hasPainted = false,
        )
    }

    /** The load is over. If no page came of it, the one before is still what is on screen. */
    fun stopped(
        state: EngineSessionState,
        success: Boolean,
    ): EngineSessionState {
        val cameToNothing = isUnderWay && state.hasPage
        val title = replacedTitle
        isUnderWay = false
        replacedTitle = null
        // One the user has asked for since is still to start.
        val stopped =
            state.copy(isLoading = false, progress = 100, loadingUrl = state.loadingUrl.takeIf { asked != null })
        if (cameToNothing) {
            val keepsTitle = titleReported || title == null
            titleReported = true
            return stopped.copy(desktopMode = pageMode, title = if (keepsTitle) stopped.title else title)
        }
        // A page that loaded without a title has none; one that did not load keeps its own.
        return if (titleReported || !success || !state.hasPage) stopped else stopped.copy(title = "")
    }

    /** The user stops whatever is under way. */
    fun givenUp() {
        if (isUnderWay) givenUpUrl = startedUrl
    }

    /** Whether the last that was asked of [url] has had no answer: the connection it waits on may be dead. */
    fun isUnanswered(url: String): Boolean = url == if (isUnderWay) startedUrl else givenUpUrl

    /** The page's process is gone, and with it whatever was under way. */
    fun lost() {
        asked = null
        givenUpUrl = null
        isUnderWay = false
        replacedTitle = null
    }
}

private fun isBlankAddress(url: String) = url.isEmpty() || url == EngineSessionState.ABOUT_BLANK

/** Whether a page at [one] can change its own address to [other]. */
private fun mayBeSamePage(
    one: String,
    other: String,
) = isSameOrigin(one, other) || one.substringBefore('#') == other.substringBefore('#')

/** Whether the engine's [started] is the user's [asked], which it may spell otherwise or ask for securely. */
private fun isSameHost(
    asked: String,
    started: String,
): Boolean {
    val host = hostOf(asked)
    // A document without one, such as a file.
    if (host == null && Uri.parse(asked).scheme != Uri.parse(started).scheme) return false
    return host == hostOf(started)
}

private fun hostOf(url: String): String? {
    val host =
        Uri
            .parse(url)
            .host
            ?.lowercase()
            ?.ifEmpty { null } ?: return null
    return try {
        IDN.toASCII(host)
    } catch (_: IllegalArgumentException) {
        host
    }
}
