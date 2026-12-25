package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.ConsoleAction
import org.iloni.fetch.core.engine.ConsoleEntry
import org.iloni.fetch.core.engine.ConsoleLevel
import org.iloni.fetch.core.engine.ConsoleValue
import org.iloni.fetch.core.engine.DevConsoleEvent
import org.iloni.fetch.core.engine.EvalResult
import org.iloni.fetch.core.engine.HttpHeader
import org.iloni.fetch.core.engine.NetworkEntry
import org.iloni.fetch.core.engine.NetworkStatus
import org.iloni.fetch.core.engine.ResourceType
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads what `assets/extensions/devconsole` sends. Most of it is a page's word, and a page's process could
 * say anything, so the limits its scripts keep to are applied here again, and what makes no sense is left out.
 */
internal object DevConsoleMessages {
    const val MAX_BATCH = 100
    const val MAX_ENTRY_TEXT = 4096
    const val MAX_PROPERTIES = 50
    const val MAX_DEPTH = 4
    const val MAX_PAYLOAD = 16 * 1024
    const val MAX_BODY = 64 * 1024
    const val MAX_URL = 8 * 1024
    const val MAX_HEADERS = 100
    const val MAX_HEADER = 8 * 1024
    private const val MAX_NAME = 256

    /** What every value counts towards [MAX_ENTRY_TEXT] beside its text, as in describe.js. */
    private const val VALUE_COST = 8

    fun logged(message: JSONObject): DevConsoleEvent.Logged {
        val entries = message.objects("entries", MAX_BATCH).mapNotNull(::consoleEntry)
        return DevConsoleEvent.Logged(entries, message.optInt("dropped").coerceAtLeast(0))
    }

    fun requested(message: JSONObject): DevConsoleEvent.Requested =
        DevConsoleEvent.Requested(message.objects("requests", MAX_BATCH).mapNotNull(::networkEntry))

    fun navigated(message: JSONObject): DevConsoleEvent.Navigated? =
        message.text("url", MAX_URL)?.let { DevConsoleEvent.Navigated(it, message.text("request", MAX_NAME)) }

    fun evaluated(answer: JSONObject?): EvalResult {
        val value = answer?.optJSONObject("value")?.let { Values().read(it) } ?: return EvalResult.Unavailable
        return if (answer.optBoolean("isError")) EvalResult.Thrown(value) else EvalResult.Value(value)
    }

    fun body(answer: JSONObject?): CapturedText? = answer?.let { captured(it, MAX_BODY) }

    private fun consoleEntry(entry: JSONObject): ConsoleEntry? {
        val level =
            when (entry.optString("level")) {
                "debug" -> ConsoleLevel.Debug
                "log" -> ConsoleLevel.Log
                "info" -> ConsoleLevel.Info
                "warning" -> ConsoleLevel.Warning
                "error" -> ConsoleLevel.Error
                else -> return null
            }
        val values = Values()
        return ConsoleEntry(
            level = level,
            time = entry.optLong("time"),
            values = entry.objects("values", MAX_PROPERTIES).mapNotNull { values.read(it) },
            action =
                when (entry.optString("action")) {
                    "group" -> ConsoleAction.Group
                    "groupEnd" -> ConsoleAction.GroupEnd
                    "clear" -> ConsoleAction.Clear
                    else -> ConsoleAction.Message
                },
            source = entry.text("source", MAX_URL),
            frame = entry.text("frame", MAX_URL),
        )
    }

    /** The values of one entry, which share its limit. */
    private class Values {
        private var left = MAX_ENTRY_TEXT

        fun read(
            value: JSONObject,
            depth: Int = 0,
        ): ConsoleValue? {
            if (left <= 0) return null
            left -= VALUE_COST
            val kind = KINDS[value.optString("kind")] ?: return null
            val text = take(value.optString("text"))
            val listed = value.optJSONArray("properties")
            val properties =
                if (depth >= MAX_DEPTH) {
                    emptyList()
                } else {
                    listed.objects(MAX_PROPERTIES).mapNotNull { property ->
                        val name = take(property.optString("name"))
                        property
                            .optJSONObject(
                                "value",
                            )?.let { read(it, depth + 1) }
                            ?.let { ConsoleValue.Property(name, it) }
                    }
                }
            val lost = (listed?.length() ?: 0) - properties.size
            return ConsoleValue(
                kind,
                text,
                properties,
                value.optInt("omitted").coerceIn(0, Int.MAX_VALUE - lost) + lost,
            )
        }

        /** The scripts mark a text they cut with one character more. */
        private fun take(text: String): String = text.take(left.coerceAtLeast(0) + 1).also { left -= it.length }
    }

    private fun networkEntry(request: JSONObject): NetworkEntry? {
        return NetworkEntry(
            id = request.text("id", MAX_NAME) ?: return null,
            url = request.text("url", MAX_URL) ?: return null,
            method = request.text("method", MAX_NAME) ?: return null,
            type = TYPES[request.optString("type")] ?: ResourceType.Other,
            startedAt = request.optDouble("time", 0.0).toLong(),
            status = status(request),
            statusCode = request.optInt("status").takeIf { it > 0 },
            statusLine = request.text("statusLine", MAX_NAME),
            isFromFrame = request.optBoolean("isFrame"),
            isFromCache = request.optBoolean("isFromCache"),
            mimeType =
                request
                    .text("mimeType", MAX_NAME)
                    ?.substringBefore(';')
                    ?.trim()
                    ?.ifEmpty { null },
            requestHeaders = headers(request, "requestHeaders"),
            responseHeaders = headers(request, "responseHeaders"),
            payload = request.optJSONObject("payload")?.let { captured(it, MAX_PAYLOAD) },
            requestSize = request.count("requestSize"),
            responseSize = request.count("responseSize"),
            waitedMs = request.count("waited"),
            durationMs = request.count("duration"),
            hasResponseBody = request.optBoolean("hasBody"),
        )
    }

    private fun status(request: JSONObject): NetworkStatus =
        when (request.optString("state")) {
            "done" -> NetworkStatus.Done
            "redirected" -> NetworkStatus.Redirected(request.text("redirectUrl", MAX_URL).orEmpty())
            "failed" -> failure(request.text("error", MAX_NAME).orEmpty())
            else -> NetworkStatus.Pending
        }

    private fun failure(error: String): NetworkStatus =
        when (error) {
            in TRACKER_ERRORS -> NetworkStatus.BlockedAsTracker
            "NS_ERROR_ABORT", "NS_BINDING_ABORTED" -> NetworkStatus.Cancelled
            else -> NetworkStatus.Failed(error)
        }

    private fun headers(
        request: JSONObject,
        name: String,
    ): List<HttpHeader> =
        request.objects(name, MAX_HEADERS).mapNotNull { header ->
            header.text("name", MAX_NAME)?.let { HttpHeader(it, header.optString("value").take(MAX_HEADER)) }
        }

    private fun captured(
        captured: JSONObject,
        limit: Int,
    ): CapturedText {
        val text = captured.optString("text")
        return CapturedText(text.take(limit), captured.optBoolean("isCut") || text.length > limit)
    }

    private fun JSONObject.objects(
        name: String,
        limit: Int,
    ): List<JSONObject> = optJSONArray(name).objects(limit)

    private fun JSONArray?.objects(limit: Int): List<JSONObject> =
        if (this == null) emptyList() else (0 until minOf(length(), limit)).mapNotNull(::optJSONObject)

    private fun JSONObject.text(
        name: String,
        limit: Int,
    ): String? = (opt(name) as? String)?.take(limit)?.ifEmpty { null }

    /** A size or a time, which the engine may tell in fractions. */
    private fun JSONObject.count(name: String): Long? = optDouble(name).takeIf { it.isFinite() && it >= 0 }?.toLong()

    private val KINDS =
        ConsoleValue.Kind.entries.associateBy { it.name.lowercase() }

    private val TYPES =
        mapOf(
            "main_frame" to ResourceType.Document,
            "sub_frame" to ResourceType.Frame,
            "script" to ResourceType.Script,
            "stylesheet" to ResourceType.Stylesheet,
            "xmlhttprequest" to ResourceType.Fetch,
            "image" to ResourceType.Image,
            "imageset" to ResourceType.Image,
            "media" to ResourceType.Media,
            "font" to ResourceType.Font,
            "websocket" to ResourceType.WebSocket,
            "beacon" to ResourceType.Ping,
            "ping" to ResourceType.Ping,
        )

    private val TRACKER_ERRORS =
        setOf(
            "NS_ERROR_TRACKING_URI",
            "NS_ERROR_SOCIALTRACKING_URI",
            "NS_ERROR_EMAILTRACKING_URI",
            "NS_ERROR_FINGERPRINTING_URI",
            "NS_ERROR_CRYPTOMINING_URI",
        )
}
