package org.iloni.fetch.core.data.bookmarks

import java.io.Reader
import java.io.Writer

/**
 * Writes [tree] as a Netscape bookmark file. Chrome reads these a line at a time and only knows the exact
 * tags below, in capitals, so each entry keeps to one line.
 */
internal fun writeNetscapeBookmarks(
    tree: BookmarkTree,
    writer: Writer,
) {
    fun line(
        depth: Int,
        text: String,
    ) {
        repeat(minOf(depth, MAX_INDENT)) { writer.write("    ") }
        writer.write(text)
        writer.write("\n")
    }

    fun dates(
        createdAtEpochMs: Long,
        updatedAtEpochMs: Long,
    ) = "ADD_DATE=\"${createdAtEpochMs / 1000}\" LAST_MODIFIED=\"${updatedAtEpochMs / 1000}\""
    writer.write(HEADER)
    line(0, "<DL><p>")
    tree.walk(
        onFolder = { folder, depth ->
            val dates = dates(folder.createdAtEpochMs, folder.updatedAtEpochMs)
            line(depth + 1, "<DT><H3 $dates>${escapeHtml(folder.name)}</H3>")
            line(depth + 1, "<DL><p>")
        },
        onBookmark = { bookmark, depth ->
            val dates = dates(bookmark.createdAtEpochMs, bookmark.updatedAtEpochMs)
            line(
                depth + 1,
                "<DT><A HREF=\"${escapeHtml(bookmark.url)}\" $dates>${escapeHtml(bookmark.title)}</A>",
            )
        },
        onFolderEnd = { _, depth -> line(depth + 1, "</DL><p>") },
    )
    line(0, "</DL><p>")
}

private const val HEADER = """<!DOCTYPE NETSCAPE-Bookmark-file-1>
<!-- This is an automatically generated file.
     It will be read and overwritten.
     DO NOT EDIT! -->
<META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
<TITLE>Bookmarks</TITLE>
<H1>Bookmarks</H1>
"""

/** Deeper levels line up with these, so the indents of a deep tree do not outgrow what is in it. */
private const val MAX_INDENT = 16

private fun escapeHtml(text: String): String =
    buildString(text.length) {
        for (char in text) {
            when {
                char == '&' -> append("&amp;")
                char == '<' -> append("&lt;")
                char == '>' -> append("&gt;")
                char == '"' -> append("&quot;")
                char == '\'' -> append("&#39;")
                char.isISOControl() -> append(' ')
                else -> append(char)
            }
        }
    }

/**
 * Reads a Netscape bookmark file into [into], as browsers write them: `<DT>` and `<p>` are never closed,
 * lists open and close folders, and everything that is neither a link nor a folder's heading (separators,
 * descriptions, icons, the page's own title) is passed over. Never fails on bad HTML, as no browser does,
 * but refuses a web page saved from somewhere, whose links are no one's bookmarks.
 *
 * @throws BookmarkFileException if nothing in it says that it is a bookmark file.
 */
internal fun readNetscapeBookmarks(
    reader: Reader,
    into: ImportCollector,
) = NetscapeReader(reader, into).read()

private class NetscapeReader(
    private val reader: Reader,
    private val into: ImportCollector,
) {
    private val buffer = CharArray(BUFFER_SIZE)
    private var length = 0
    private var position = 0

    /** The folders the lists around this place stand for, innermost last. */
    private val open = ArrayList<Int>().apply { add(ImportedBookmarks.TOP) }

    /** Lists open past what [open] keeps, all standing for its last. */
    private var unkept = 0

    /** The folder whose heading was read last, until its list opens. */
    private var heading: Int? = null

    /** The link or heading being read, whose text goes into [text]. */
    private var entry: Entry? = null
    private val text = StringBuilder()

    /** What tells a bookmark file: its own document type, or else a list outside any web page. */
    private var hasDoctype = false
    private var hasList = false
    private var isWebPage = false

    private class Entry(
        val isFolder: Boolean,
        val url: String?,
        val createdAtEpochMs: Long?,
        val updatedAtEpochMs: Long?,
    )

    fun read() {
        while (true) {
            val next = next()
            when {
                next < 0 -> break
                next == '<'.code -> readTag()
                else -> addText(next.toChar())
            }
        }
        endEntry()
        if (!hasDoctype &&
            (!hasList || isWebPage)
        ) {
            throw BookmarkFileException(BookmarkFileException.Reason.Unrecognized)
        }
    }

    private fun peek(): Int {
        if (position == length) {
            length = reader.read(buffer).coerceAtLeast(0)
            position = 0
            if (length == 0) return -1
        }
        return buffer[position].code
    }

    private fun next(): Int = peek().also { if (it >= 0) position++ }

    private fun addText(char: Char) {
        if (entry != null && text.length < MAX_RAW_TEXT) text.append(char)
    }

    private fun readTag() {
        val first = peek()
        when {
            first == '!'.code -> {
                next()
                readDeclaration()
            }

            first == '/'.code -> {
                next()
                val name = readName()
                skipPast('>')
                close(name)
            }

            first >= 0 && first.toChar().isAsciiLetter() -> {
                val name = readName()
                open(name, readAttributes())
            }

            // A lone `<` in a title.
            else -> {
                addText('<')
            }
        }
    }

    /** `<!DOCTYPE …>` or a comment, which may have tags in it. */
    private fun readDeclaration() {
        val start = StringBuilder()
        while (true) {
            val next = next()
            if (next < 0) return
            if (start.length < DOCTYPE.length) start.append(next.toChar())
            if (start.length == 2 && start.startsWith("--")) return skipComment()
            if (next == '>'.code) break
        }
        when {
            start.startsWith(DOCTYPE, ignoreCase = true) -> hasDoctype = true
            start.startsWith("DOCTYPE", ignoreCase = true) -> isWebPage = true
        }
    }

    private fun skipComment() {
        var dashes = 0
        while (true) {
            val next = next()
            when {
                next < 0 -> return
                next == '-'.code -> dashes++
                next == '>'.code && dashes >= 2 -> return
                else -> dashes = 0
            }
        }
    }

    private fun skipPast(char: Char) {
        while (true) {
            val next = next()
            if (next < 0 || next == char.code) return
        }
    }

    /** A tag's or attribute's name in lower case, up to whatever ends it. */
    private fun readName(): String {
        val name = StringBuilder()
        while (true) {
            val next = peek()
            if (next < 0 || next.toChar().isWhitespace() || next.toChar() in "=>/") return name.toString()
            next()
            if (name.length < MAX_NAME) name.append(next.toChar().lowercaseChar())
        }
    }

    /** What is up to the end of the tag, of the attributes in [KEPT]: the others may be pictures. */
    private fun readAttributes(): Map<String, String> {
        val attributes = HashMap<String, String>()
        while (true) {
            val next = peek()
            when {
                next < 0 -> {
                    return attributes
                }

                next == '>'.code -> {
                    next()
                    return attributes
                }

                next.toChar().isWhitespace() || next == '/'.code -> {
                    next()
                }

                else -> {
                    val name = readName()
                    skipSpaces()
                    if (peek() == '='.code) {
                        next()
                        skipSpaces()
                        val value = readValue(limit = KEPT[name] ?: 0)
                        // The first of two with one name counts, as in HTML.
                        if (value != null) attributes.putIfAbsent(name, value)
                    }
                }
            }
        }
    }

    private fun skipSpaces() {
        while (peek().let { it >= 0 && it.toChar().isWhitespace() }) next()
    }

    /** An attribute's value, or null for one longer than [limit]. */
    private fun readValue(limit: Int): String? {
        val quote = peek().takeIf { it == '"'.code || it == '\''.code }
        if (quote != null) next()
        val value = StringBuilder()
        var fits = limit > 0
        while (true) {
            val next = peek()
            if (next < 0) break
            if (quote == null && (next == '>'.code || next.toChar().isWhitespace())) break
            next()
            if (next == quote) break
            if (value.length < limit) value.append(next.toChar()) else fits = false
        }
        return if (fits) value.toString() else null
    }

    private fun open(
        tag: String,
        attributes: Map<String, String>,
    ) {
        when (tag) {
            "a", "h3" -> {
                endEntry()
                heading = null
                entry =
                    Entry(
                        isFolder = tag == "h3",
                        url = attributes["href"]?.let(::unescapeHtml),
                        createdAtEpochMs = epochMs(attributes["add_date"]),
                        updatedAtEpochMs = epochMs(attributes["last_modified"]),
                    )
            }

            "dl" -> {
                endEntry()
                hasList = true
                val folder = heading ?: open.last()
                if (open.size < MAX_LISTS) open += folder else unkept++
                heading = null
            }

            "dt", "dd", "hr" -> {
                endEntry()
            }

            // Safari's export has these too, after the document type.
            "html", "head", "body" -> {
                isWebPage = true
            }
        }
    }

    private fun close(tag: String) {
        when (tag) {
            "a", "h3", "dt" -> {
                endEntry()
            }

            "dl" -> {
                endEntry()
                heading = null
                when {
                    unkept > 0 -> unkept--
                    open.size > 1 -> open.removeAt(open.lastIndex)
                }
            }
        }
    }

    private fun endEntry() {
        val ended = entry ?: return
        val title = collapseSpaces(unescapeHtml(text.toString()))
        entry = null
        text.clear()
        val folder = open.last()
        if (ended.isFolder) {
            heading = into.addFolder(folder, title, ended.createdAtEpochMs, ended.updatedAtEpochMs)
        } else {
            into.addBookmark(folder, title, ended.url, ended.createdAtEpochMs, ended.updatedAtEpochMs)
        }
    }

    /** Seconds since 1970, though some programs write milli- or microseconds. */
    private fun epochMs(date: String?): Long? {
        val value = date?.trim()?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        return when {
            value < 100_000_000_000L -> value * 1000
            value < 100_000_000_000_000L -> value
            else -> value / 1000
        }
    }

    private companion object {
        const val DOCTYPE = "DOCTYPE NETSCAPE-Bookmark-file"
        const val BUFFER_SIZE = 16 * 1024
        const val MAX_NAME = 32

        /** More than the text it stands for once entities are resolved. */
        const val MAX_RAW_TEXT = ImportCollector.MAX_TEXT * 8
        const val MAX_LISTS = 1_000

        /** The attributes that count, and how long they may be. */
        val KEPT = mapOf("href" to ImportCollector.MAX_URL * 2, "add_date" to 32, "last_modified" to 32)
    }
}

/** [text] as HTML shows it, and so as it comes back from an HTML file: runs of spaces are one, and none are around it. */
internal fun collapseSpaces(text: String): String = text.replace(SPACES, " ").trim()

private val SPACES = Regex("[\\s\\u0000-\\u001F\\u007F-\\u009F]+")

private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

/**
 * [text] with its character references resolved: numbers, and the names bookmark files use. Any other,
 * and an `&` in an address that was never escaped, stays as it is.
 */
internal fun unescapeHtml(text: String): String {
    if ('&' !in text) return text
    return ENTITY.replace(text) { match ->
        val name = match.groupValues[1]
        val resolved =
            if (name.startsWith('#')) {
                val isHex = name.startsWith("#x", ignoreCase = true)
                val code = if (isHex) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
                code
                    ?.takeIf { it in 1..Character.MAX_CODE_POINT && it !in SURROGATES }
                    ?.let { String(Character.toChars(it)) }
            } else {
                NAMED[name]
            }
        resolved ?: match.value
    }
}

private val ENTITY = Regex("&(#[0-9]{1,8}|#[xX][0-9a-fA-F]{1,8}|[a-zA-Z]{2,8});")
private val SURROGATES = 0xD800..0xDFFF
private val NAMED =
    mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to "\u00A0",
        "copy" to "©",
        "reg" to "®",
        "trade" to "™",
        "middot" to "·",
        "bull" to "•",
        "hellip" to "…",
        "ndash" to "–",
        "mdash" to "—",
        "lsquo" to "‘",
        "rsquo" to "’",
        "ldquo" to "“",
        "rdquo" to "”",
        "laquo" to "«",
        "raquo" to "»",
    )
