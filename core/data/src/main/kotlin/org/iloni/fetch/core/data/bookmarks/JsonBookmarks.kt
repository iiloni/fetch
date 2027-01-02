package org.iloni.fetch.core.data.bookmarks

import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import java.io.FilterReader
import java.io.Reader
import java.io.Writer
import java.time.Instant

// docs/bookmark-files.md describes the format. Raise VERSION only for a change older versions of Fetch
// would read wrongly: they pass over keys they do not know.

private const val FORMAT = "fetch-bookmarks"
private const val VERSION = 1

/** Writes [tree] in Fetch's own format, whose order is that of its entries. */
internal fun writeJsonBookmarks(
    tree: BookmarkTree,
    writer: Writer,
    nowEpochMs: Long,
) {
    val json = JsonWriter(writer).apply { setIndent("  ") }

    fun dates(
        createdAtEpochMs: Long,
        updatedAtEpochMs: Long,
    ) {
        json.name("createdAt").value(createdAtEpochMs)
        json.name("updatedAt").value(updatedAtEpochMs)
    }
    json.beginObject()
    json.name("format").value(FORMAT)
    json.name("version").value(VERSION.toLong())
    json.name("exportedAt").value(Instant.ofEpochMilli(nowEpochMs).toString())
    json.name("children").beginArray()
    tree.walk(
        onFolder = { folder, _ ->
            json.beginObject()
            json.name("name").value(folder.name)
            dates(folder.createdAtEpochMs, folder.updatedAtEpochMs)
            json.name("children").beginArray()
        },
        onBookmark = { bookmark, _ ->
            json.beginObject()
            json.name("title").value(bookmark.title)
            json.name("url").value(bookmark.url)
            dates(bookmark.createdAtEpochMs, bookmark.updatedAtEpochMs)
            json.endObject()
        },
        onFolderEnd = { _, _ -> json.endArray().endObject() },
    )
    json.endArray().endObject()
    json.flush()
}

/**
 * Reads a file in Fetch's own format into [into]. Unlike HTML, one that breaks off or makes no sense is
 * refused as a whole, as it is no longer the backup it was.
 */
internal fun readJsonBookmarks(
    reader: Reader,
    into: ImportCollector,
) {
    val file = JsonBookmarks(JsonReader(JsonGuard(reader)), into)
    try {
        file.read()
    } catch (error: IllegalStateException) {
        // A value of another kind than its key stands for.
        throw BookmarkFileException(file.reasonForBadValue(), error)
    } catch (error: NumberFormatException) {
        throw BookmarkFileException(file.reasonForBadValue(), error)
    }
}

private class JsonBookmarks(
    private val json: JsonReader,
    private val into: ImportCollector,
) {
    /** An object being read: a folder once it turns out to have children, else a bookmark if it has an address. */
    private class Node(
        val parent: Int,
        /** Its place among the folders, once it is one. */
        var folder: Int? = null,
    ) {
        var isInChildren = false
        var name: String? = null
        var title: String? = null
        var url: String? = null
        var createdAt: Long? = null
        var updatedAt: Long? = null
    }

    private var format: String? = null
    private var version: Int? = null

    /** Damaged if it is Fetch's; another program's file may well have other values under the same keys. */
    fun reasonForBadValue() =
        if (format == FORMAT) BookmarkFileException.Reason.Unreadable else BookmarkFileException.Reason.Unrecognized

    fun read() {
        val file = Node(parent = ImportedBookmarks.TOP, folder = ImportedBookmarks.TOP)
        val open = arrayListOf(file)
        json.beginObject()
        while (open.isNotEmpty()) {
            val node = open.last()
            when {
                node.isInChildren && !json.hasNext() -> {
                    json.endArray()
                    node.isInChildren = false
                }

                node.isInChildren && json.peek() == JsonToken.BEGIN_OBJECT -> {
                    json.beginObject()
                    open += Node(parent = node.folder!!)
                }

                node.isInChildren -> {
                    json.skipValue()
                }

                !json.hasNext() -> {
                    json.endObject()
                    if (node !== file) finish(node)
                    open.removeAt(open.lastIndex)
                }

                else -> {
                    val key = json.nextName()
                    when {
                        node === file && key == "format" -> {
                            format = text()
                            checkVersion()
                        }

                        node === file && key == "version" -> {
                            version = number()?.toInt()
                            checkVersion()
                        }

                        else -> {
                            readValue(node, key)
                        }
                    }
                }
            }
        }
        if (format != FORMAT || version == null) {
            throw BookmarkFileException(BookmarkFileException.Reason.Unrecognized)
        }
        // Anything after the end makes this throw.
        json.peek()
    }

    /** As soon as both are known, before what a newer version may have changed; other programs have versions too. */
    private fun checkVersion() {
        val version = version ?: return
        if (format != FORMAT) return
        if (version > VERSION) throw BookmarkFileException(BookmarkFileException.Reason.NewerVersion)
        if (version < 1) throw BookmarkFileException(BookmarkFileException.Reason.Unrecognized)
    }

    private fun readValue(
        node: Node,
        key: String,
    ) {
        when (key) {
            "children" -> {
                json.beginArray()
                node.isInChildren = true
                if (node.folder == null) node.folder = into.addFolder(node.parent)
            }

            "name" -> {
                node.name = text()
            }

            "title" -> {
                node.title = text()
            }

            "url" -> {
                node.url = text()
            }

            "createdAt" -> {
                node.createdAt = number()
            }

            "updatedAt" -> {
                node.updatedAt = number()
            }

            else -> {
                json.skipValue()
            }
        }
    }

    private fun finish(node: Node) {
        val folder = node.folder
        when {
            folder == null -> {
                into.addBookmark(node.parent, node.title.orEmpty(), node.url, node.createdAt, node.updatedAt)
            }

            // Too deep to be a folder of its own, it is the one around it.
            folder != node.parent -> {
                into.nameFolder(folder, node.name.orEmpty(), node.createdAt, node.updatedAt)
            }
        }
    }

    private fun text(): String? =
        if (json.peek() == JsonToken.NULL) {
            json.nextNull()
            null
        } else {
            json.nextString()
        }

    private fun number(): Long? =
        if (json.peek() == JsonToken.NULL) {
            json.nextNull()
            null
        } else {
            json.nextDouble().toLong()
        }
}

/**
 * Stops at what [JsonReader] would fill the memory with: it keeps a record of every level it is in, and
 * the whole of the string it reads.
 */
private class JsonGuard(
    reader: Reader,
) : FilterReader(reader) {
    private var depth = 0
    private var tokenLength = 0
    private var isInString = false
    private var isEscaped = false

    override fun read(
        buffer: CharArray,
        offset: Int,
        length: Int,
    ): Int {
        val read = super.read(buffer, offset, length)
        for (index in offset until offset + read) check(buffer[index])
        return read
    }

    private fun check(char: Char) {
        tokenLength++
        when {
            isEscaped -> {
                isEscaped = false
            }

            isInString -> {
                if (char == '\\') isEscaped = true
                if (char == '"') isInString = false
            }

            char == '"' -> {
                isInString = true
                tokenLength = 0
            }

            char == '{' || char == '[' -> {
                depth++
                tokenLength = 0
            }

            char == '}' || char == ']' -> {
                depth--
                tokenLength = 0
            }

            char == ',' || char == ':' -> {
                tokenLength = 0
            }
        }
        if (depth > MAX_DEPTH || tokenLength > MAX_TOKEN) {
            throw BookmarkFileException(BookmarkFileException.Reason.TooLarge)
        }
    }

    private companion object {
        /** Each folder takes two. Those past [ImportCollector.MAX_DEPTH] are read, but not kept apart. */
        const val MAX_DEPTH = 10_000

        /** Longer than any text SQLite would have given back for an export. */
        const val MAX_TOKEN = 4 * 1024 * 1024
    }
}
