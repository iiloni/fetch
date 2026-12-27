package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.SameSite
import org.iloni.fetch.core.engine.StorageArea
import org.iloni.fetch.core.engine.StorageChange
import org.iloni.fetch.core.engine.StorageOutcome
import org.iloni.fetch.core.engine.StorageRead
import org.iloni.fetch.core.engine.StoredCookie
import org.iloni.fetch.core.engine.StoredEntry
import org.iloni.fetch.core.engine.StoredItem
import org.iloni.fetch.core.engine.StoredValueRead
import org.json.JSONObject

/**
 * What `assets/extensions/devconsole/storage.js` is asked, and reads what it answers. As in [DevConsoleMessages], names and
 * values are the page's word, and the script's limits are applied here again. A name is never cut: it would be another one's.
 */
internal object StorageMessages {
    const val MAX_ENTRIES = 500
    const val MAX_NAME = 1024
    const val MAX_LISTED = 1024
    const val MAX_VALUE = 64 * 1024

    /** Of a cookie's name and value, and of its domain or path. The engine keeps none with more than 4 KB. */
    private const val MAX_COOKIE = 8 * 1024
    private const val MAX_ID = 256

    val StorageArea.word: String get() = name.lowercase()

    fun read(
        area: StorageArea,
        answer: JSONObject?,
    ): StorageRead {
        if (answer == null) return StorageRead.Unavailable
        if (answer.optBoolean("isBlocked")) return StorageRead.Blocked
        val listed = answer.optJSONArray("entries") ?: return StorageRead.Unavailable
        val entries =
            (0 until minOf(listed.length(), MAX_ENTRIES)).mapNotNull { index ->
                listed.optJSONObject(index)?.let { if (area == StorageArea.Cookies) cookie(it) else item(it) }
            }
        return StorageRead.Kept(
            document = answer.text("document", MAX_ID)?.ifEmpty { null } ?: return StorageRead.Unavailable,
            host = answer.text("host", MAX_NAME) ?: return StorageRead.Unavailable,
            entries = entries,
            omitted =
                answer.optInt("omitted").coerceIn(0, Int.MAX_VALUE - listed.length()) + listed.length() - entries.size,
        )
    }

    fun value(answer: JSONObject?): StoredValueRead {
        if (answer == null) return StoredValueRead.Gone
        val text = answer.opt("text") as? String ?: return StoredValueRead.Deleted
        return StoredValueRead.Found(
            CapturedText(text.take(MAX_VALUE), answer.optBoolean("isCut") || text.length > MAX_VALUE),
        )
    }

    fun outcome(answer: JSONObject?): StorageOutcome =
        when (answer?.optString("outcome")) {
            "done" -> StorageOutcome.Done
            "exists" -> StorageOutcome.Exists
            "refused" -> StorageOutcome.Refused
            "full" -> StorageOutcome.Full
            "gone" -> StorageOutcome.Gone
            "late" -> StorageOutcome.TooBusy
            else -> StorageOutcome.Unknown
        }

    fun change(change: StorageChange): JSONObject =
        when (change) {
            is StorageChange.Put -> {
                JSONObject()
                    .put("change", "put")
                    .put("entry", json(change.entry))
                    .put("replaced", change.replaces?.let(::json) ?: JSONObject.NULL)
            }

            is StorageChange.Delete -> {
                JSONObject().put("change", "delete").put("entry", json(change.entry))
            }

            is StorageChange.Clear -> {
                JSONObject().put("change", "clear")
            }
        }

    private fun item(item: JSONObject): StoredItem? {
        val value = item.opt("value") as? String ?: return null
        return StoredItem(
            name = item.text("name", MAX_NAME) ?: return null,
            value = value.take(MAX_LISTED),
            isCut = item.optBoolean("isCut") || value.length > MAX_LISTED,
        )
    }

    /** None is told of in part: it would be written back like that. */
    private fun cookie(cookie: JSONObject): StoredCookie? =
        StoredCookie(
            name = cookie.text("name", MAX_COOKIE) ?: return null,
            value = cookie.text("value", MAX_COOKIE) ?: return null,
            domain = cookie.text("domain", MAX_COOKIE) ?: return null,
            isHostOnly = cookie.opt("isHostOnly") as? Boolean ?: return null,
            path = cookie.text("path", MAX_COOKIE) ?: return null,
            isSecure = cookie.opt("isSecure") as? Boolean ?: return null,
            isHttpOnly = cookie.opt("isHttpOnly") as? Boolean ?: return null,
            sameSite = SAME_SITE.entries.firstOrNull { it.value == cookie.opt("sameSite") }?.key ?: return null,
            expiresAt =
                if (cookie.isNull(
                        "expires",
                    )
                ) {
                    null
                } else {
                    (cookie.opt("expires") as? Number ?: return null).toLong()
                },
            isPartitioned = cookie.opt("isPartitioned") as? Boolean ?: return null,
        )

    private fun json(entry: StoredEntry): JSONObject {
        val json = JSONObject().put("name", entry.name).put("value", entry.value)
        if (entry is StoredCookie) {
            json
                .put("domain", entry.domain)
                .put("isHostOnly", entry.isHostOnly)
                .put("path", entry.path)
                .put("isSecure", entry.isSecure)
                .put("isHttpOnly", entry.isHttpOnly)
                .put("sameSite", SAME_SITE.getValue(entry.sameSite))
                .put("expires", entry.expiresAt ?: JSONObject.NULL)
                .put("isPartitioned", entry.isPartitioned)
        }
        return json
    }

    /** Null as well when it is too long. */
    private fun JSONObject.text(
        name: String,
        limit: Int,
    ): String? = (opt(name) as? String)?.takeIf { it.length <= limit }

    private val SAME_SITE =
        mapOf(
            SameSite.Unset to "unspecified",
            SameSite.None to "no_restriction",
            SameSite.Lax to "lax",
            SameSite.Strict to "strict",
        )
}
