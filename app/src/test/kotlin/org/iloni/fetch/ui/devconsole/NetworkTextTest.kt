package org.iloni.fetch.ui.devconsole

import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.HttpHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkTextTest {
    @Test
    fun anAddressIsItsHostAndItsPath() {
        assertEquals(RequestAddress("a.example:8080", "/x?y=/z"), requestAddress("https://a.example:8080/x?y=/z#top"))
        assertEquals(RequestAddress("a.example", "/"), requestAddress("https://user:word@a.example"))
        assertEquals(RequestAddress("a.example", "?q=b@c"), requestAddress("https://a.example?q=b@c"))
        assertEquals("/<U+202E>x", requestAddress("https://a.example/\u202Ex").path)
    }

    @Test
    fun jsonIsLaidOutWithNothingElseChanged() {
        assertEquals(
            """
            {
              "id": 12345678901234567890,
              "of": [
                1.0,
                "a, {b}: \"c\""
              ],
              "none": {},
              "no": []
            }
            """.trimIndent(),
            prettyJson("""{"id":12345678901234567890,"of":[1.0, "a, {b}: \"c\""],"none":{ },"no":[]}"""),
        )
        assertEquals("{\n  \"a\": 1\n}\n{\n  \"a\": 2\n}", prettyJson("{\"a\":1}\n{\"a\":2}\n"))
    }

    @Test
    fun jsonThatWasCutShortIsLaidOutToo() {
        assertEquals("{\n  \"a\": \"b", prettyJson("""{"a":"b"""))
        assertEquals("{\n  \"a\": tr", prettyJson("""{"a":tr"""))
        assertEquals("[\n  \"a\\", prettyJson("[\"a\\"))
    }

    @Test
    fun whatIsNotJsonIsLeftAlone() {
        for (text in listOf("", "a=1", "\"text\"", "{hello world}", "[data-x] { color: red }", "{ 'a': 1 }")) {
            assertNull(text, prettyJson(text))
        }
    }

    @Test
    fun nestingWithoutEndStaysSmall() {
        assertTrue(prettyJson("[".repeat(10_000))!!.length < 500_000)
    }

    @Test
    fun longLinesComeInPiecesWithNothingLost() {
        val line = "a".repeat(1_999) + "\uD83D\uDE00" + "b".repeat(3_000)
        val lines = textLines("first\r\n$line")
        assertEquals("first", lines.first())
        assertEquals(line, lines.drop(1).joinToString(""))
        assertTrue(lines.none { it.last().isHighSurrogate() })
    }

    @Test
    fun aPlainRequestIsAPlainCommand() {
        assertEquals("curl 'https://example.com/a'", curlCommand(request("a")))
        assertEquals(
            "curl 'https://example.com/a[1]' \\\n  --globoff \\\n  --head",
            curlCommand(request("a", "https://example.com/a[1]").copy(method = "HEAD")),
        )
    }

    @Test
    fun aCommandSendsWhatThePageSent() {
        val entry =
            request("a").copy(
                method = "PUT",
                payload = CapturedText("""{"it's":1}"""),
                requestHeaders =
                    listOf(
                        HttpHeader("Host", "example.com"),
                        HttpHeader("Content-Type", "application/json"),
                        HttpHeader("Accept-Encoding", "gzip"),
                        HttpHeader("Cookie", "s=1"),
                        HttpHeader("X-Empty", ""),
                    ),
            )
        assertEquals(
            listOf(
                "curl 'https://example.com/a'",
                "-X 'PUT'",
                "--data-raw $'{\"it\\x27s\":1}'",
                "-H 'Content-Type: application/json'",
                "-H 'Cookie: s=1'",
                "-H 'X-Empty;'",
                "--compressed",
            ),
            curlCommand(entry).split(" \\\n  "),
        )
    }

    @Test
    fun aFormWithPartsIsSentAsOne() {
        val entry =
            request("a").copy(
                method = "POST",
                payload = CapturedText("name=a+b%26c&file=@x"),
                requestHeaders = listOf(HttpHeader("content-type", "multipart/form-data; boundary=1")),
            )
        assertEquals(
            "curl 'https://example.com/a' \\\n  --form-string 'name=a b&c' \\\n  --form-string 'file=@x'",
            curlCommand(entry),
        )
    }

    /** What a page sends is nothing that a shell acts on, and nothing the user cannot see. */
    @Test
    fun nothingGetsOutOfTheQuotes() {
        val hostile = "'; rm -rf ~; '\n\\' $(id) `id` !! \u202E\r\u001B[2J"
        val command =
            curlCommand(
                request("a", "https://example.com/$hostile").copy(
                    method = hostile,
                    payload = CapturedText(hostile),
                    requestHeaders = listOf(HttpHeader("X-A", hostile), HttpHeader("X\n$hostile", "b")),
                ),
            )
        assertFalse(command.any { it != '\n' && isHidden(it) })
        assertFalse("X\n" in command)
        val quoted = """$'\x27; rm -rf ~; \x27\n\\\x27 $(id) `id` \x21\x21 \xe2\x80\xae\x0d\x1b[2J'"""
        assertTrue(command, "--data-raw $quoted" in command)
        assertEquals("a line for each part", command.split(" \\\n  ").size, command.lines().size)
    }

    @Test
    fun aCommandFitsTheClipboard() {
        val headers = List(100) { HttpHeader("X-$it", "x".repeat(8_000)) }
        assertTrue(curlCommand(request("a").copy(requestHeaders = headers)).length <= ConsoleLog.MAX_COPIED + 1_000)
    }
}
