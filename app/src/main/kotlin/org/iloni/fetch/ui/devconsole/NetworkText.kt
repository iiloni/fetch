package org.iloni.fetch.ui.devconsole

import org.iloni.fetch.core.engine.HttpHeader
import org.iloni.fetch.core.engine.NetworkEntry
import java.net.URLDecoder

/** A request's address in the two parts that a row has of it, as they may be shown. */
internal data class RequestAddress(
    val host: String,
    /** With what is asked for after it. */
    val path: String,
)

internal fun requestAddress(url: String): RequestAddress {
    val rest = url.substringAfter("://")
    val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }
    return RequestAddress(
        host = visibleText(authority.substringAfterLast('@')),
        path = visibleText(rest.drop(authority.length).substringBefore('#').ifEmpty { "/" }),
    )
}

internal fun List<HttpHeader>.valueOf(name: String): String? =
    firstOrNull { it.name.equals(name, ignoreCase = true) }?.value

/** The type of what was sent. */
internal val NetworkEntry.payloadType: String get() = requestHeaders.valueOf("content-type").orEmpty()

/**
 * JSON with each value on a line of its own, or null for what is none. Only the space between its parts changes, so numbers
 * and names stay as they were sent, and text that was cut short does no harm.
 */
internal fun prettyJson(json: String): String? {
    val text = json.trim()
    if (!text.startsWith('{') && !text.startsWith('[')) return null
    val pretty = StringBuilder(text.length * 2)
    var depth = 0

    fun newLine() {
        pretty.append('\n')
        // Nesting without end would make far more of it than was sent.
        repeat(depth.coerceAtMost(MAX_INDENT)) { pretty.append("  ") }
    }
    var at = 0
    while (at < text.length) {
        val char = text[at]
        when {
            char == '"' -> {
                val end = endOfString(text, at)
                pretty.append(text, at, end)
                at = end - 1
            }

            char == '{' || char == '[' -> {
                // One after the other, as some servers send them.
                if (depth == 0 && pretty.isNotEmpty()) newLine()
                val next = (at + 1 until text.length).firstOrNull { !text[it].isWhitespace() }
                pretty.append(char)
                if (next != null && (text[next] == '}' || text[next] == ']')) {
                    pretty.append(text[next])
                    at = next
                } else {
                    depth++
                    newLine()
                }
            }

            char == '}' || char == ']' -> {
                depth = (depth - 1).coerceAtLeast(0)
                newLine()
                pretty.append(char)
            }

            char == ',' -> {
                pretty.append(char)
                newLine()
            }

            char == ':' -> {
                pretty.append(": ")
            }

            !char.isWhitespace() -> {
                val end =
                    (at until text.length).firstOrNull { !text[it].isLetterOrDigit() && text[it] !in "+-." }
                        ?: text.length
                val word = text.substring(at, end)
                // The last may have been cut short. Anything else is not JSON, and its spaces may matter.
                if (end < text.length && !JSON_WORD.matches(word)) return null
                pretty.append(word)
                at = maxOf(end, at + 1) - 1
            }
        }
        at++
    }
    return pretty.toString()
}

private fun endOfString(
    text: String,
    start: Int,
): Int {
    var at = start + 1
    while (at < text.length && text[at] != '"') at += if (text[at] == '\\') 2 else 1
    return (at + 1).coerceAtMost(text.length)
}

/** [text] as it may be shown, in pieces small enough to be laid out one by one: its lines, the longest of them in several. */
internal fun textLines(text: String): List<String> =
    visibleText(text).lines().flatMap { line ->
        if (line.length <= MAX_LINE) return@flatMap listOf(line)
        buildList {
            var start = 0
            while (start < line.length) {
                var end = (start + MAX_LINE).coerceAtMost(line.length)
                if (end < line.length && line[end - 1].isHighSurrogate()) end--
                add(line.substring(start, end))
                start = end
            }
        }
    }

/**
 * A command that sends the same request again from a computer's shell, for bash or zsh. Everything in it comes from the page, so all
 * of it is quoted, and nothing in it is hidden. It has the request's cookies and sign-in headers, as they make it the same.
 */
internal fun curlCommand(entry: NetworkEntry): String {
    val payload = entry.payload?.text?.takeIf { it.isNotEmpty() }
    val isForm = payload != null && entry.payloadType.startsWith("multipart/form-data", ignoreCase = true)
    val parts = mutableListOf("curl ${shellQuoted(entry.url)}")
    // To curl these stand for several addresses.
    if (entry.url.any { it in "[]{}" }) parts += "--globoff"
    when {
        entry.method.equals("HEAD", ignoreCase = true) -> parts += "--head"
        entry.method != (if (payload == null) "GET" else "POST") -> parts += "-X ${shellQuoted(entry.method)}"
    }
    var room = ConsoleLog.MAX_COPIED - parts.sumOf { it.length }

    fun add(part: String) {
        if (part.length > room) return
        room -= part.length
        parts += part
    }
    if (isForm) {
        // What the engine tells of a form is its fields, not the way they were packed.
        for (field in payload.split('&')) add("--form-string ${shellQuoted(formDecoded(field))}")
    } else if (payload != null) {
        add("--data-raw ${shellQuoted(payload)}")
    }
    for ((name, value) in entry.requestHeaders) {
        val isCurls = name.lowercase() in CURLS_OWN || (isForm && name.equals("content-type", ignoreCase = true))
        if (isCurls || !HEADER_NAME.matches(name)) continue
        add("-H ${shellQuoted(if (value.isEmpty()) "$name;" else "$name: $value")}")
    }
    if (payload != null && !isForm && entry.payloadType.isEmpty()) add("-H 'Content-Type:'")
    if (entry.requestHeaders.valueOf("accept-encoding") != null) add("--compressed")
    return parts.joinToString(" \\\n  ")
}

private fun formDecoded(field: String): String =
    try {
        URLDecoder.decode(field, "UTF-8")
    } catch (_: IllegalArgumentException) {
        // Cut short in the middle of a character.
        field
    }

/** [text] as one word that a shell does nothing with. What could not be seen, or could end the quotes, is written as its bytes. */
private fun shellQuoted(text: String): String {
    if (text.none { it == '\'' || it == '!' || it == '\n' || it == '\t' || isHidden(it) }) return "'$text'"
    return buildString {
        append("$'")
        for (char in text) {
            when {
                char == '\\' -> {
                    append("\\\\")
                }

                char == '\n' -> {
                    append("\\n")
                }

                char == '\t' -> {
                    append("\\t")
                }

                char == '\'' || char == '!' || isHidden(char) -> {
                    for (byte in char.toString().toByteArray()) append("\\x%02x".format(byte.toInt() and BYTE))
                }

                else -> {
                    append(char)
                }
            }
        }
        append('\'')
    }
}

/** What curl works out by itself, and would get wrong from here. */
private val CURLS_OWN = setOf("host", "content-length", "accept-encoding")
private val HEADER_NAME = Regex("[A-Za-z0-9!#$%&'*+.^_`|~-]+")
private val JSON_WORD = Regex("true|false|null|-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?")
private const val MAX_INDENT = 20
private const val MAX_LINE = 2_000
private const val BYTE = 0xFF
