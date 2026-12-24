package org.iloni.fetch.core.engine

import androidx.compose.ui.geometry.Rect

/** Which links the user taps are handed to the app to preview, instead of followed. */
enum class LinkPreviews {
    /** None: the engine follows every link itself. */
    Off,

    /** Those that lead to another site than the page's (another registrable domain). */
    OtherSites,

    All,
}

/**
 * An ordinary web link the user tapped, which the engine has not followed: what happens now is up to the
 * app. The page wrote it: its address is data, never trusted.
 */
data class LinkTap(
    val url: String,
    /** Where the link is, in the window's pixels, or null when that is not known. */
    val bounds: Rect? = null,
    /** It was meant for a new window (`target="_blank"`). */
    val opensNewTab: Boolean = false,
    /** Whether the site it leads to may be told where the user comes from ([EngineSession.loadLink]). */
    val sendsReferrer: Boolean = true,
)
