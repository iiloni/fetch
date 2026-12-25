package org.iloni.fetch.core.engine.gecko

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The [later] of two sessions' states with the history of the [earlier] one before its own, up to the page that one
 * was at: a session restored from it is where [later] was, and goes Back from its first page to that page. Null when
 * either has no history to join.
 *
 * GeckoView only gives and takes a state whole and serialized. Gecko makes every entry anew as it restores one
 * (`SessionHistory.sys.mjs`), so entries may come from two sessions, as long as none passes for one of the other's:
 * it takes entries with the same `docIdentifier` for one document, and ones with the same `ID` for one frame.
 */
internal fun joinHistories(
    earlier: String,
    later: String,
): String? =
    try {
        val before = JSONObject(earlier)
        val joined = JSONObject(later)
        val first = before.entriesToCurrent()
        val history = joined.optJSONObject(HISTORY)
        val last = history?.optJSONArray(ENTRIES)
        if (first.isEmpty() || last == null || last.length() == 0) {
            null
        } else {
            keepScroll(first.last(), before.optJSONObject(SCROLL_DATA))
            for (name in listOf(DOCUMENT, FRAME)) {
                last.objects().renumber(name, from = first.maxOf { it.highest(name) } + 1)
            }
            history.put(ENTRIES, JSONArray(first + last.objects()))
            // Counted from 1.
            history.put(INDEX, first.size + history.optInt(INDEX, last.length()))
            joined.toString()
        }
    } catch (_: JSONException) {
        null
    }

private fun JSONObject.entriesToCurrent(): List<JSONObject> {
    val history = optJSONObject(HISTORY) ?: return emptyList()
    val entries = history.optJSONArray(ENTRIES)?.objects().orEmpty()
    return entries.take(history.optInt(INDEX, entries.size))
}

/** Where the page a session is at is scrolled to is kept apart from its entry, which has that only once it is left. */
private fun keepScroll(
    entry: JSONObject,
    scrollData: JSONObject?,
) {
    val scroll = scrollData?.optString(SCROLL).orEmpty()
    if (scroll.isNotEmpty() && !entry.optBoolean("scrollRestorationIsManual")) entry.put(SCROLL, scroll)
}

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)

private fun JSONObject.children(): List<JSONObject> = optJSONArray("children")?.objects().orEmpty()

private fun JSONObject.highest(name: String): Long =
    maxOf(optLong(name), children().maxOfOrNull { it.highest(name) } ?: 0L)

/** Gives every value of [name] another one, [from] there on, the same ones the same. */
private fun List<JSONObject>.renumber(
    name: String,
    from: Long,
    numbers: MutableMap<Long, Long> = mutableMapOf(),
) {
    for (entry in this) {
        if (entry.has(name)) entry.put(name, numbers.getOrPut(entry.getLong(name)) { from + numbers.size })
        entry.children().renumber(name, from, numbers)
    }
}

private const val HISTORY = "history"
private const val ENTRIES = "entries"
private const val INDEX = "index"
private const val SCROLL_DATA = "scrolldata"
private const val SCROLL = "scroll"
private const val DOCUMENT = "docIdentifier"
private const val FRAME = "ID"
