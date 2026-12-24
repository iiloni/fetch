package org.iloni.fetch.core.engine

/**
 * The readable text of a page, for features that work on it on this device. It is whatever the site
 * chose to write, so treat it as untrusted, and keep it out of logs.
 */
data class PageText(
    /** Plain text, without the page's menus and the like where the engine can tell them apart. */
    val text: String,
    /** The page's language as a BCP 47 tag (`en`, `nl-BE`), or null when the page does not say. */
    val language: String? = null,
    /** Whether the engine takes the page for an article, rather than a list, a form or an app. */
    val isArticle: Boolean = true,
    /** Whether the page has more text than was asked for. */
    val isCut: Boolean = false,
) {
    override fun toString(): String = "PageText(${text.length} characters, $language, article=$isArticle, cut=$isCut)"

    companion object {
        /** About 8,000 English words: more than any model on a phone reads at once. */
        const val MAX_CHARS = 50_000
    }
}

/** [raw] as a [PageText] of at most [maxChars], without half a character at its end. */
internal fun pageTextOf(
    raw: String,
    language: String?,
    isArticle: Boolean,
    maxChars: Int,
): PageText {
    val text = raw.trim()
    val end =
        when {
            text.length <= maxChars -> text.length
            maxChars > 0 && text[maxChars - 1].isHighSurrogate() -> maxChars - 1
            else -> maxChars
        }
    return PageText(
        text = text.substring(0, end),
        language = language?.trim()?.takeIf { it.isNotEmpty() },
        isArticle = isArticle,
        isCut = end < text.length,
    )
}
