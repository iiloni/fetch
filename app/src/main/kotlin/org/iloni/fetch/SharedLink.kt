package org.iloni.fetch

/**
 * The first `http(s)` address in [text] that another app shared, or null. Apps put words around a link, so it ends
 * where the text around it goes on: at a space, a quote or a bracket that was opened before it, and without the
 * punctuation of the sentence. Any app can send any text, so this reads each character once, however long it is.
 */
internal fun firstWebLink(text: CharSequence): String? {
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
    return text.substring(start, end).trimEnd { it in SENTENCE_END }
}

private fun Char.endsLink(): Boolean =
    // Format characters are invisible, and some turn the direction of what follows.
    isWhitespace() || isISOControl() || category == CharCategory.FORMAT || this in AROUND_LINKS

/** Not within a longer scheme (`xhttp://`), and only with the start of a host after it. */
private val LINK_START = Regex("""(?<![a-z0-9+.\-])https?://(?=[\p{L}\p{N}\p{So}\[])""", RegexOption.IGNORE_CASE)

private const val OPENING = "([{（"
private const val CLOSING = ")]}）"

/** Never in an address as such. Chinese and Japanese put no space between a link and their punctuation. */
private const val AROUND_LINKS = "<>\"`“”„«»，。、；：！？「」『』【】《》"

private const val SENTENCE_END = ".,;:!?'‘’…"
