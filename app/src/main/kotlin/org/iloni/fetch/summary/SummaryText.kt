package org.iloni.fetch.summary

import java.text.BreakIterator
import java.util.Locale

/** The part of a page a model reads. */
data class FittedText(
    val text: String,
    val isCut: Boolean,
)

/**
 * About how many tokens a model makes of [text]: four letters to one, as in English, or one for each
 * Chinese, Japanese or Korean character. The models' own counts are only known by asking them.
 */
fun estimateTokens(text: String): Int {
    var quarters = 0
    for (char in text) quarters += quarterTokens(char)
    return (quarters + QUARTERS - 1) / QUARTERS
}

/**
 * [text] up to [maxTokens], ending after a paragraph or a sentence where one ends near the limit, or
 * after a word.
 */
fun fitToModel(
    text: String,
    maxTokens: Int,
): FittedText {
    var room = maxTokens * QUARTERS
    val limit =
        text.indices.firstOrNull {
            room -= quarterTokens(text[it])
            room < 0
        } ?: return FittedText(text, isCut = false)
    val head = text.substring(0, limit)
    val near = limit * 4 / 5
    val end =
        head.lastIndexOf('\n').takeIf { it >= near }
            ?: head.indexOfLast { it in SENTENCE_ENDS }.takeIf { it >= near }?.plus(1)
            ?: head.indexOfLast(Char::isWhitespace).takeIf { it >= near }
            ?: if (head.lastOrNull()?.isHighSurrogate() == true) limit - 1 else limit
    return FittedText(head.substring(0, end).trimEnd(), isCut = true)
}

/** The words in [text], also in languages that put no spaces between them. */
fun countWords(
    text: String,
    language: String?,
): Int {
    val words = BreakIterator.getWordInstance(language?.let(Locale::forLanguageTag) ?: Locale.ROOT)
    words.setText(text)
    var count = 0
    var start = words.first()
    var end = words.next()
    while (end != BreakIterator.DONE) {
        if ((start until end).any { text[it].isLetterOrDigit() }) count++
        start = end
        end = words.next()
    }
    return count
}

/**
 * What a model [raw]ly wrote as the lines of its summary, without their bullets. It was made from a
 * page, so it is as untrusted as one: characters that hide or reorder text go, and so does whatever
 * is longer than any summary asked for.
 */
fun summaryLines(raw: String): List<String> =
    raw
        .take(MAX_SUMMARY_CHARS)
        .lines()
        .map { line -> line.filterNot(::isHidden).trim().replace(BULLET, "") }
        .filter { it.isNotEmpty() }
        .take(MAX_SUMMARY_LINES)

private fun isHidden(char: Char): Boolean =
    when (char.category) {
        CharCategory.CONTROL, CharCategory.FORMAT, CharCategory.PRIVATE_USE, CharCategory.UNASSIGNED -> char != '\t'
        else -> false
    }

private fun quarterTokens(char: Char): Int =
    when (Character.UnicodeScript.of(char.code)) {
        Character.UnicodeScript.HAN,
        Character.UnicodeScript.HIRAGANA,
        Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL,
        -> QUARTERS

        else -> 1
    }

private const val QUARTERS = 4
private const val SENTENCE_ENDS = ".!?。！？"
private const val MAX_SUMMARY_CHARS = 4_000
private const val MAX_SUMMARY_LINES = 12
private val BULLET = Regex("^[*•\\-–]+\\s+")
