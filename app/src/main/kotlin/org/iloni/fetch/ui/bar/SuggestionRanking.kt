package org.iloni.fetch.ui.bar

import androidx.compose.runtime.Immutable
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.data.shortcuts.PinnedShortcut
import kotlin.math.ln
import kotlin.time.Duration.Companion.days

/** Where a suggestion comes from; a page in several places is named by the first of these. */
enum class SuggestionSource { Shortcut, Bookmark, History }

/** A page the address field offers while typing. */
@Immutable
data class Suggestion(
    val url: String,
    /** The page's title, or its [address] when it has none. */
    val title: String,
    /** [url] as people read it: its host first, never the credentials a link can hide behind. */
    val address: String,
    val source: SuggestionSource,
)

/**
 * What was typed, ready to match: lower case, without the scheme and `www.` that addresses are
 * compared without. [words] all have to match, in any order.
 */
internal class SuggestionQuery private constructor(
    val text: String,
    val words: List<String>,
) {
    /**
     * The word to look up in the repositories, which match one run of characters. Without its
     * closing slash, which a saved address may lack.
     */
    val lookup: String = words.maxBy { it.length }.let { it.removeSuffix("/").ifEmpty { it } }

    companion object {
        /** Null when there is nothing to look for: blank, or only the start of any address. */
        fun of(input: String): SuggestionQuery? {
            val text =
                input
                    .trim()
                    .lowercase()
                    .withoutScheme()
                    .removePrefix("www.")
            val words = text.split(WHITESPACE).filter { it.isNotEmpty() }
            return if (words.isEmpty()) null else SuggestionQuery(words.joinToString(" "), words)
        }
    }
}

/** How well a page matches, worst first: the order matters. */
private enum class Match { Inside, WordStart, Prefix, Exact }

/**
 * The pages that best match [query], best first, at most [limit] of them (spec: The bar).
 *
 * How a page matches decides first: its whole address or title, then the start of either, then
 * the start of a word in its title or host, then anywhere. Among equals, a pinned or bookmarked
 * page starts ahead, and visits count, recent ones most, so a site used every day still passes
 * a bookmark never opened.
 *
 * A page appears once however many sources hold it, whatever its scheme, `www.` or closing
 * slash. No site takes more than [MAX_PER_SITE] places while other sites' pages match too.
 */
internal fun rankSuggestions(
    query: SuggestionQuery,
    shortcuts: List<PinnedShortcut>,
    bookmarks: List<Bookmark>,
    history: List<HistoryEntry>,
    nowEpochMs: Long,
    limit: Int = MAX_SUGGESTIONS,
): List<Suggestion> {
    val candidates = LinkedHashMap<String, Candidate>()

    fun add(
        url: String,
        title: String,
        source: SuggestionSource,
        visits: Double = 0.0,
    ) {
        val page = PageAddress.of(url) ?: return
        val known = candidates.getOrPut(page.key) { Candidate(url, page, source) }
        if (known.title.isEmpty()) known.title = title.trim()
        known.visits = maxOf(known.visits, visits)
    }
    shortcuts.forEach { add(it.url, it.title, SuggestionSource.Shortcut) }
    bookmarks.forEach { add(it.url, it.title, SuggestionSource.Bookmark) }
    history.forEach { add(it.url, it.title, SuggestionSource.History, visits = it.weight(nowEpochMs)) }

    val ranked =
        candidates.values
            .mapNotNull { candidate -> candidate.match(query)?.let { candidate to it } }
            .sortedWith(
                compareByDescending<Pair<Candidate, Match>> { (_, match) -> match }
                    .thenByDescending { (candidate, _) -> candidate.score }
                    .thenBy { (candidate, _) -> candidate.page.text.length }
                    .thenBy { (candidate, _) -> candidate.page.text },
            ).map { (candidate, _) -> candidate }
    return ranked.spreadOverSites(limit).map { it.toSuggestion() }
}

/** The first [limit], holding back a site's further pages unless there is room for them. */
private fun List<Candidate>.spreadOverSites(limit: Int): List<Candidate> {
    if (size <= limit) return this
    val perSite = HashMap<String, Int>()
    val (kept, heldBack) = partition { perSite.merge(it.page.host, 1, Int::plus)!! <= MAX_PER_SITE }
    val chosen = (kept.take(limit) + heldBack.take((limit - kept.size).coerceAtLeast(0))).toSet()
    return filter { it in chosen }
}

private class Candidate(
    val url: String,
    val page: PageAddress,
    val source: SuggestionSource,
) {
    var title: String = ""
    var visits: Double = 0.0

    val score: Double
        get() =
            visits +
                when (source) {
                    SuggestionSource.Shortcut -> SHORTCUT_HEAD_START
                    SuggestionSource.Bookmark -> BOOKMARK_HEAD_START
                    SuggestionSource.History -> 0.0
                }

    fun match(query: SuggestionQuery): Match? {
        val address = page.text.lowercase()
        val title = title.lowercase()
        if (address == query.text.removeSuffix("/") || title == query.text) return Match.Exact
        if (address.startsWith(query.text) || title.startsWith(query.text)) return Match.Prefix
        // Words apart are weaker than the start of the whole, however well each one matches.
        return query.words
            .map { word ->
                when {
                    title.hasWordStarting(word) || page.host.hasWordStarting(word) -> Match.WordStart
                    title.contains(word) || address.contains(word) -> Match.Inside
                    else -> return null
                }
            }.min()
    }

    fun toSuggestion() = Suggestion(url, title.ifEmpty { page.text }, page.text, source)
}

/** A web page's address split for matching and showing. */
private class PageAddress(
    /** The host without `www.`, in lower case, and its port. */
    val host: String,
    /** [host] and the rest of the address, without a closing slash. */
    val text: String,
) {
    /** The same for a page however its address is written; paths keep their case. */
    val key: String get() = text

    companion object {
        /** Null for anything that is not on the web, which the address bar does not suggest. */
        fun of(url: String): PageAddress? {
            val trimmed = url.trim()
            val name = webHost(trimmed)?.removePrefix("www.") ?: return null
            val afterScheme = trimmed.withoutScheme()
            val end = afterScheme.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) afterScheme.length else it }
            val port =
                afterScheme
                    .substring(0, end)
                    .substringAfterLast('@')
                    .substringAfterLast(']')
                    .substringAfter(':', missingDelimiterValue = "")
            val host = if (port.isEmpty()) name else "$name:$port"
            return PageAddress(host, host + afterScheme.substring(end).removeSuffix("/"))
        }
    }
}

/** Visits counted on a log scale, so the first few matter most, and fading as they age. */
private fun HistoryEntry.weight(nowEpochMs: Long): Double {
    val age = nowEpochMs - visitedAtEpochMs
    val recency =
        when {
            age <= 1.days.inWholeMilliseconds -> 1.0
            age <= 7.days.inWholeMilliseconds -> 0.8
            age <= 30.days.inWholeMilliseconds -> 0.5
            else -> 0.25
        }
    return ln(1.0 + visitCount.coerceAtLeast(0)) * recency
}

private fun String.hasWordStarting(word: String): Boolean {
    var at = indexOf(word)
    while (at >= 0) {
        if (at == 0 || !this[at - 1].isLetterOrDigit()) return true
        at = indexOf(word, at + 1)
    }
    return false
}

private fun String.withoutScheme(): String = replaceFirst(WEB_SCHEME, "")

private val WHITESPACE = Regex("\\s+")
private val WEB_SCHEME = Regex("^https?://", RegexOption.IGNORE_CASE)

/** Few enough to take in at a glance and to leave the page in view above the keyboard. */
internal const val MAX_SUGGESTIONS = 5
internal const val MAX_PER_SITE = 2

/** About 20 visits today, and about 6: what it takes for a page not saved to come first. */
private const val SHORTCUT_HEAD_START = 3.0
private const val BOOKMARK_HEAD_START = 2.0
