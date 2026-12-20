package org.iloni.fetch.core.engine

import kotlinx.coroutines.flow.Flow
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
     * The page's vertical scroll position. Kept apart from [state] because it changes every
     * frame while the page scrolls; collect it where the change is consumed, not in
     * composition. Conflation is safe: the distance between any two values is exact.
     */
    val scroll: StateFlow<EngineScroll>

    /** One-off requests from the page to its chrome. */
    val events: Flow<EngineEvent>

    /** Loads [url] as given; resolve typed input with [AddressResolver] first. */
    fun loadUrl(url: String)

    fun reload(bypassCache: Boolean = false)

    fun stop()

    fun goBack()

    fun goForward()

    /**
     * Asks sites for their desktop (or mobile) layout. Without [reload] the change applies
     * from the next navigation, so the current page is never lost to it (ADR 0003), and
     * [EngineSessionState.desktopMode] keeps the current page's mode until then.
     */
    fun setDesktopMode(
        enabled: Boolean,
        reload: Boolean = false,
    )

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

    /** Leaves page-requested fullscreen (a video, a game). */
    fun exitFullScreen()

    override fun close()
}

/** A session's page and navigation state. */
data class EngineSessionState(
    /** The page's URL; empty before the first navigation. */
    val url: String = "",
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
) {
    /** Nothing has been loaded, or only `about:blank`: the app shows its own new tab content. */
    val isBlank: Boolean get() = url.isEmpty() || url == ABOUT_BLANK

    companion object {
        const val ABOUT_BLANK = "about:blank"
    }
}

/** The page's vertical scroll position and the last change to it, in engine pixels. */
data class EngineScroll(
    val scrollY: Int = 0,
    val deltaY: Int = 0,
) {
    val direction: ScrollDirection
        get() =
            when {
                deltaY > 0 -> ScrollDirection.Down
                deltaY < 0 -> ScrollDirection.Up
                else -> ScrollDirection.None
            }

    /** The position after the page scrolled to [newScrollY]. */
    fun scrolledTo(newScrollY: Int): EngineScroll = EngineScroll(scrollY = newScrollY, deltaY = newScrollY - scrollY)
}

/** Which way the page content moved: [Down] reveals content further down the page. */
enum class ScrollDirection { Up, Down, None }

sealed interface EngineEvent {
    /** The page wants the chrome back, e.g. it focused an input or scrolled to the top by script. */
    data object ShowToolbarRequested : EngineEvent
}
