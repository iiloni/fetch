package org.iloni.fetch.core.engine

/** A web page a session is about to request. */
data class EngineNavigation(
    val url: String,
    /** The server at the address before sent the session on to this one. */
    val isRedirect: Boolean = false,
    /** The user was acting on the page it started from: a link they followed, not a script alone. */
    val hasUserGesture: Boolean = false,
    /** Fetch asked for it ([EngineSession.loadUrl]). */
    val isDirect: Boolean = false,
) {
    /** The user set off for this address, rather than being sent on to it from another. */
    val isUserStarted: Boolean get() = isDirect || (hasUserGesture && !isRedirect)
}

/**
 * Chooses a page's layout before its request is sent, so a site gets the right one the first time.
 * Asked on the main thread for every navigation of the tab's own page: redirects included, and
 * [EngineSession.goBack] and [EngineSession.goForward], but not a page moving through its history
 * by itself.
 */
fun interface DesktopModePolicy {
    /** Whether to ask for [navigation]'s desktop layout. */
    fun wantsDesktop(navigation: EngineNavigation): Boolean
}
