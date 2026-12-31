package org.iloni.fetch

/**
 * The first `http(s)` address in what another app [shared], or null. Apps put words around a link, so it ends
 * where the text around it goes on: at a space, a quote or a bracket that was opened before it, and without the
 * punctuation of the sentence. A link that is all of the text keeps its own. Any app can send any text, so this reads each character once, however long it is.
 */
internal fun firstWebLink(shared: CharSequence): String? {
    val text = shared.trimEnd()
    val start = LINK_START.find(text)?.range?.first ?: return null
    val open = IntArray(CLOSING.length)
    var end = start
    while (end < text.length) {
        val char = text[end]
        if (char.endsLink()) break
        OPENING.indexOf(char).let { if (it >= 0) open[it]++ }
        // One that closes a bracket of the link's own is part of it, as in Wikipedia's addresses.
        val closed = CLOSING.indexOf(char)
        if (closed >= 0 && --open[closed] < 0) break
        end++
    }
    val link = text.substring(start, end).trimEnd { it in JOINERS }
    // Nothing is around it, so the punctuation is its own: https://en.wikipedia.org/wiki/Apple_Inc.
    if (end == text.length && text.subSequence(0, start).isBlank()) return link
    // Chat apps and Markdown write emphasis as *link* or **link**.
    val emphasis = text.getOrNull(start - 1)?.takeIf { it in EMPHASIS }
    return link.trimEnd { it in SENTENCE_END || it == emphasis }
}

private fun Char.endsLink(): Boolean =
    // Format characters are invisible, and some turn the direction of what follows.
    isWhitespace() || isISOControl() || (category == CharCategory.FORMAT && this !in JOINERS) || this in AROUND_LINKS

/**
 * Not within a longer scheme (`xhttp://`, `git+https://`), though right after a sentence or a dash, and only with the
 * start of a host after it.
 */
private val LINK_START = Regex("""(?<![a-z0-9+])https?://(?=[\p{L}\p{N}\p{So}\[])""", RegexOption.IGNORE_CASE)

private const val OPENING = "([{（"
private const val CLOSING = ")]}）"

/** Never in an address as such. Chinese and Japanese put no space between a link and their punctuation. */
private const val AROUND_LINKS = "<>\"`“”„«»，。、；：！？「」『』【】《》"

/** Invisible too, but part of words in Persian and Indic scripts, and of emoji. */
private const val JOINERS = "\u200C\u200D"

private const val EMPHASIS = "*_~"

private const val SENTENCE_END = ".,;:!?'‘’…"
