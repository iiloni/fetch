package org.iloni.fetch.core.engine

/** A link in a page that the user held a finger on. The page wrote it: its address is data, never trusted. */
data class PageLink(
    /** The full address, of a [LinkKind.Web] or [LinkKind.External] scheme only. */
    val url: String,
    /** The link's text, or its picture's description; empty when it has neither. */
    val text: String = "",
    /** Where the finger was, in the window's pixels. */
    val x: Float = 0f,
    val y: Float = 0f,
) {
    /** Whether it opens in a tab, rather than only in another app (`mailto:`). */
    val isWeb: Boolean get() = LinkKind.of(url) == LinkKind.Web
}

/**
 * The link at [uri], or null when there is nothing to offer for it: no link at all, or one only the
 * engine can follow from its own page (`javascript:`, `blob:`, `data:`, `file:`).
 */
internal fun pageLinkOf(
    uri: String?,
    text: String?,
    x: Float = 0f,
    y: Float = 0f,
): PageLink? {
    val url = uri?.trim().orEmpty()
    if (url.isEmpty() || LinkKind.of(url) == LinkKind.Engine) return null
    val label =
        text
            .orEmpty()
            .replace(WHITESPACE, " ")
            .trim()
            .take(MAX_LINK_TEXT)
    return PageLink(url, label, x, y)
}

private val WHITESPACE = Regex("\\s+")

/** A link can wrap a whole article; its first words are enough to tell which one it is. */
private const val MAX_LINK_TEXT = 200
