package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.ConsoleAction
import org.iloni.fetch.core.engine.ConsoleLevel
import org.iloni.fetch.core.engine.ConsoleValue
import org.iloni.fetch.core.engine.DevConsoleEvent
import org.iloni.fetch.core.engine.EvalResult
import org.iloni.fetch.core.engine.HttpHeader
import org.iloni.fetch.core.engine.NetworkStatus
import org.iloni.fetch.core.engine.ResourceType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DevConsoleMessagesTest {
    private fun entry(vararg values: JSONObject) =
        JSONObject().put("level", "log").put("time", 1_000).put("values", JSONArray(values.toList()))

    private fun value(
        kind: String,
        text: Any,
    ) = JSONObject().put("kind", kind).put("text", text)

    private fun logged(vararg entries: Any) =
        DevConsoleMessages.logged(JSONObject().put("entries", JSONArray(entries.toList())))

    private fun requested(request: JSONObject) =
        DevConsoleMessages.requested(JSONObject().put("requests", JSONArray().put(request))).entries

    private fun request() =
        JSONObject()
            .put("id", "7.0")
            .put("url", "https://example.com/api")
            .put("method", "GET")
            .put("type", "xmlhttprequest")
            .put("time", 1_000.75)
            .put("state", "pending")

    @Test
    fun anEntryIsReadWithItsTree() {
        val user =
            value("object", "Object").put("omitted", 2).put(
                "properties",
                JSONArray().put(JSONObject().put("name", "name").put("value", value("string", "ada"))),
            )
        val read =
            logged(
                entry(value("string", "hi"), user)
                    .put("level", "warning")
                    .put("action", "group")
                    .put("source", "https://example.com/app.js:3:9")
                    .put("frame", "https://ads.example"),
            ).entries.single()
        assertEquals(ConsoleLevel.Warning, read.level)
        assertEquals(ConsoleAction.Group, read.action)
        assertEquals(1_000L, read.time)
        assertEquals("https://example.com/app.js:3:9", read.source)
        assertEquals("https://ads.example", read.frame)
        assertEquals(
            listOf(
                ConsoleValue(ConsoleValue.Kind.String, "hi"),
                ConsoleValue(
                    ConsoleValue.Kind.Object,
                    "Object",
                    listOf(ConsoleValue.Property("name", ConsoleValue(ConsoleValue.Kind.String, "ada"))),
                    omitted = 2,
                ),
            ),
            read.values,
        )
    }

    @Test
    fun whatMakesNoSenseIsLeftOut() {
        val read =
            logged(
                "text",
                5,
                JSONObject(),
                entry().put("level", "shout"),
                entry(value("bomb", "x"), value("null", "null")),
            )
        assertEquals(listOf(ConsoleValue(ConsoleValue.Kind.Null, "null")), read.entries.single().values)
        assertEquals(
            DevConsoleEvent.Logged(emptyList()),
            DevConsoleMessages.logged(JSONObject().put("entries", "x").put("dropped", -4)),
        )
        assertEquals(emptyList<Any>(), requested(JSONObject().put("id", "1")))
        assertNull(DevConsoleMessages.navigated(JSONObject().put("url", 5)))
    }

    @Test
    fun aPageThatSendsTooMuchIsCutShort() {
        assertEquals(DevConsoleMessages.MAX_BATCH, logged(*Array(500) { entry() }).entries.size)

        val long =
            logged(
                entry(value("string", "a".repeat(100_000)), value("string", "b".repeat(100_000))),
            ).entries.single()
        assertTrue(long.values.sumOf { it.text.length } <= DevConsoleMessages.MAX_ENTRY_TEXT + 2)

        fun nested(depth: Int): JSONObject =
            value("object", "Object").apply {
                if (depth >
                    0
                ) {
                    put(
                        "properties",
                        JSONArray().put(JSONObject().put("name", "in").put("value", nested(depth - 1))),
                    )
                }
            }
        var levels = 0
        var at =
            logged(entry(nested(60)))
                .entries
                .single()
                .values
                .firstOrNull()
        while (at != null) {
            levels++
            at = at.properties.firstOrNull()?.value
        }
        assertEquals(DevConsoleMessages.MAX_DEPTH + 1, levels)

        val wide = JSONArray()
        repeat(5_000) { wide.put(JSONObject().put("name", "").put("value", value("null", ""))) }
        val read =
            logged(entry(value("array", "Array").put("properties", wide)))
                .entries
                .single()
                .values
                .single()
        assertEquals(DevConsoleMessages.MAX_PROPERTIES, read.properties.size)
        assertEquals(5_000 - DevConsoleMessages.MAX_PROPERTIES, read.omitted)
    }

    @Test
    fun aRequestIsReadAsFarAsItHasCome() {
        val early = requested(request()).single()
        assertEquals("7.0", early.id)
        assertEquals(ResourceType.Fetch, early.type)
        assertEquals(1_000L, early.startedAt)
        assertEquals(NetworkStatus.Pending, early.status)
        assertNull(early.statusCode)
        assertNull(early.responseSize)

        val late =
            requested(
                request()
                    .put("state", "done")
                    .put("status", 404)
                    .put("statusLine", "HTTP/2 404 Not Found")
                    .put("isFromCache", true)
                    .put("mimeType", "application/json; charset=utf-8")
                    .put("requestHeaders", JSONArray().put(JSONObject().put("name", "Accept").put("value", "*/*")))
                    .put("payload", JSONObject().put("text", "a=1").put("isCut", false))
                    .put("responseSize", 14_200)
                    .put("waited", 61.4)
                    .put("duration", 84.9)
                    .put("hasBody", true),
            ).single()
        assertEquals(NetworkStatus.Done, late.status)
        assertEquals(404, late.statusCode)
        assertEquals("application/json", late.mimeType)
        assertEquals(listOf(HttpHeader("Accept", "*/*")), late.requestHeaders)
        assertEquals(CapturedText("a=1"), late.payload)
        assertEquals(14_200L, late.responseSize)
        assertEquals(61L, late.waitedMs)
        assertEquals(84L, late.durationMs)
        assertTrue(late.hasResponseBody && late.isFromCache)
    }

    @Test
    fun theEnginesErrorsSayWhyARequestFailed() {
        fun failed(error: String) = requested(request().put("state", "failed").put("error", error)).single().status
        assertEquals(NetworkStatus.BlockedAsTracker, failed("NS_ERROR_TRACKING_URI"))
        assertEquals(NetworkStatus.Cancelled, failed("NS_ERROR_ABORT"))
        assertEquals(NetworkStatus.Cancelled, failed("NS_BINDING_ABORTED"))
        assertEquals(NetworkStatus.Failed("NS_ERROR_CONNECTION_REFUSED"), failed("NS_ERROR_CONNECTION_REFUSED"))
        val moved = request().put("state", "redirected").put("redirectUrl", "https://example.com/new")
        assertEquals(NetworkStatus.Redirected("https://example.com/new"), requested(moved).single().status)
    }

    @Test
    fun textsOfARequestAreCutShort() {
        val headers = JSONArray()
        repeat(500) { headers.put(JSONObject().put("name", "n".repeat(1_000)).put("value", "v".repeat(100_000))) }
        val read =
            requested(
                request()
                    .put("url", "https://example.com/" + "a".repeat(100_000))
                    .put("responseHeaders", headers)
                    .put("payload", JSONObject().put("text", "p".repeat(100_000))),
            ).single()
        assertEquals(DevConsoleMessages.MAX_URL, read.url.length)
        assertEquals(DevConsoleMessages.MAX_HEADERS, read.responseHeaders.size)
        assertEquals(
            DevConsoleMessages.MAX_HEADER,
            read.responseHeaders
                .first()
                .value.length,
        )
        assertEquals(CapturedText("p".repeat(DevConsoleMessages.MAX_PAYLOAD), isCut = true), read.payload)
        val body = DevConsoleMessages.body(JSONObject().put("text", "b".repeat(100_000)))
        assertEquals(CapturedText("b".repeat(DevConsoleMessages.MAX_BODY), isCut = true), body)
        assertNull(DevConsoleMessages.body(null))
    }

    @Test
    fun codeGivesAValueOrWhatItThrew() {
        val two = value("number", "2")
        val read = ConsoleValue(ConsoleValue.Kind.Number, "2")
        assertEquals(EvalResult.Value(read), DevConsoleMessages.evaluated(JSONObject().put("value", two)))
        assertEquals(
            EvalResult.Thrown(read),
            DevConsoleMessages.evaluated(JSONObject().put("value", two).put("isError", true)),
        )
        assertEquals(EvalResult.Unavailable, DevConsoleMessages.evaluated(null))
    }
}
