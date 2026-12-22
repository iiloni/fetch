package org.iloni.fetch.core.data.bookmarks

import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PushbackInputStream
import java.io.PushbackReader
import java.io.Reader
import java.io.Writer
import java.nio.charset.Charset

/** The files bookmarks are exported to; both can be imported again (docs/bookmark-files.md). */
enum class BookmarkFileFormat(
    val mimeType: String,
    val extension: String,
) {
    /** The Netscape bookmark file every browser reads and writes. */
    Html("text/html", "html"),

    /** Fetch's own format, which keeps everything Fetch knows. */
    Json("application/json", "json"),
}

/** Why a file cannot be imported. Nothing of it has been then. */
class BookmarkFileException(
    val reason: Reason,
    cause: Throwable? = null,
) : IOException("Cannot import bookmarks: $reason", cause) {
    enum class Reason {
        /** Not a bookmark file, or one in a format Fetch does not know. */
        Unrecognized,

        /** Cut short or damaged, or it could not be read to its end. */
        Unreadable,
        TooLarge,

        /** Written by a version of Fetch newer than this one. */
        NewerVersion,
    }
}

/** What a file holds, to be added by [BookmarkRepository.import]. Only [BookmarkFiles.read] makes one. */
class ImportedBookmarks internal constructor(
    /** Each after the folder it is in. */
    internal val folders: List<Folder>,
    internal val bookmarks: List<Page>,
    /** How many entries were left out for having no address, or one Fetch does not bookmark. */
    val unsupported: Int,
) {
    /** [parent] is a place in [folders], or [TOP]. Dates are as the file has them, so perhaps absurd. */
    internal class Folder(
        val name: String,
        val parent: Int,
        val createdAtEpochMs: Long?,
        val updatedAtEpochMs: Long?,
    )

    internal class Page(
        val title: String,
        val url: String,
        val folder: Int,
        val createdAtEpochMs: Long?,
        val updatedAtEpochMs: Long?,
    )

    internal companion object {
        const val TOP = -1
    }
}

/** What an import did. */
data class BookmarkImportSummary(
    val added: Int,
    val foldersAdded: Int,
    /** Left out, as their folder has the same address already. */
    val alreadySaved: Int,
    /** Left out for having no address, or one Fetch does not bookmark. */
    val unsupported: Int,
)

/**
 * Reads and writes bookmark files. A file may come from anywhere, so reading trusts nothing in it: it
 * goes through the file once, without recursing, keeps only what it needs of it and gives up on one that
 * is out of all proportion. Both block; interrupting the thread ends a read.
 */
object BookmarkFiles {
    /**
     * Everything in the file [input], whichever format it is in. Of the bookmarks, only those whose
     * address [accepts] takes.
     *
     * @throws BookmarkFileException if the file cannot be imported.
     */
    fun read(
        input: InputStream,
        accepts: (url: String) -> Boolean,
    ): ImportedBookmarks {
        val collector = ImportCollector(accepts)
        try {
            val reader = PushbackReader(decode(LimitedInput(input, MAX_BYTES)))
            when (reader.firstCharacter()) {
                '<' -> readNetscapeBookmarks(reader, collector)
                '{' -> readJsonBookmarks(reader, collector)
                else -> throw BookmarkFileException(BookmarkFileException.Reason.Unrecognized)
            }
        } catch (error: BookmarkFileException) {
            throw error
        } catch (error: IOException) {
            throw BookmarkFileException(BookmarkFileException.Reason.Unreadable, error)
        }
        return collector.finish()
    }

    /** Writes all of [tree] to [output], which stays open. */
    fun write(
        tree: BookmarkTree,
        format: BookmarkFileFormat,
        output: OutputStream,
        nowEpochMs: Long = System.currentTimeMillis(),
    ) {
        val writer: Writer = BufferedWriter(output.writer(Charsets.UTF_8))
        when (format) {
            BookmarkFileFormat.Html -> writeNetscapeBookmarks(tree, writer)
            BookmarkFileFormat.Json -> writeJsonBookmarks(tree, writer, nowEpochMs)
        }
        writer.flush()
    }

    /** As text in the encoding its byte order mark says, else UTF-8, as every browser writes it. */
    private fun decode(input: InputStream): Reader {
        val bytes = PushbackInputStream(input, BOM_LENGTH)
        val start = ByteArray(BOM_LENGTH)
        var read = 0
        while (read < BOM_LENGTH) {
            val count = bytes.read(start, read, BOM_LENGTH - read)
            if (count < 0) break
            read += count
        }

        fun startsWith(vararg mark: Int) = read >= mark.size && mark.indices.all { start[it] == mark[it].toByte() }
        val (charset: Charset, mark: Int) =
            when {
                startsWith(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to 3
                startsWith(0xFE, 0xFF) -> Charsets.UTF_16BE to 2
                startsWith(0xFF, 0xFE) -> Charsets.UTF_16LE to 2
                else -> Charsets.UTF_8 to 0
            }
        bytes.unread(start, mark, read - mark)
        return InputStreamReader(bytes, charset)
    }

    /** The first character that is not a space, left to be read again; null at the end. */
    private fun PushbackReader.firstCharacter(): Char? {
        while (true) {
            val next = read()
            if (next < 0) return null
            if (!next.toChar().isWhitespace()) return next.toChar().also { unread(next) }
        }
    }

    private const val BOM_LENGTH = 3

    /** Far past any real file, though Firefox puts every site's icon in its own. */
    private const val MAX_BYTES = 64L * 1024 * 1024
}

/** Ends a file that goes on past [limit] bytes, and a read whose thread is interrupted. */
private class LimitedInput(
    private val input: InputStream,
    private val limit: Long,
) : InputStream() {
    private var count = 0L

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (Thread.interrupted()) throw InterruptedException()
        val read = input.read(buffer, offset, length)
        if (read > 0) count += read
        if (count > limit) throw BookmarkFileException(BookmarkFileException.Reason.TooLarge)
        return read
    }
}

/** Gathers what a reader finds, within bounds: the readers only say what the file says. */
internal class ImportCollector(
    private val accepts: (url: String) -> Boolean,
) {
    private val folders = ArrayList<ImportedBookmarks.Folder>()
    private val depths = ArrayList<Int>()
    private val bookmarks = ArrayList<ImportedBookmarks.Page>()
    private var unsupported = 0

    /**
     * Opens a folder in [parent] and returns its place. Past [MAX_DEPTH] there are no more: that is
     * [parent] itself, which takes in what the folder holds.
     */
    fun addFolder(
        parent: Int,
        name: String = "",
        createdAtEpochMs: Long? = null,
        updatedAtEpochMs: Long? = null,
    ): Int {
        val depth = if (parent == ImportedBookmarks.TOP) 1 else depths[parent] + 1
        if (depth > MAX_DEPTH) return parent
        folders += ImportedBookmarks.Folder(name.take(MAX_TEXT), parent, createdAtEpochMs, updatedAtEpochMs)
        depths += depth
        checkSize()
        return folders.lastIndex
    }

    /** Fills in a folder opened before its name was known. */
    fun nameFolder(
        place: Int,
        name: String,
        createdAtEpochMs: Long?,
        updatedAtEpochMs: Long?,
    ) {
        folders[place] =
            ImportedBookmarks.Folder(name.take(MAX_TEXT), folders[place].parent, createdAtEpochMs, updatedAtEpochMs)
    }

    fun addBookmark(
        folder: Int,
        title: String,
        url: String?,
        createdAtEpochMs: Long?,
        updatedAtEpochMs: Long?,
    ) {
        // Browsers drop these from an address, so `java\nscript:` is told by what is left.
        val address = url?.filterNot { it == '\n' || it == '\r' || it == '\t' }?.trim()
        if (address.isNullOrEmpty() || address.length > MAX_URL || !accepts(address)) {
            unsupported++
            return
        }
        bookmarks +=
            ImportedBookmarks.Page(
                title = title.trim().take(MAX_TEXT).ifEmpty { address.take(MAX_TEXT) },
                url = address,
                folder = folder,
                createdAtEpochMs = createdAtEpochMs,
                updatedAtEpochMs = updatedAtEpochMs,
            )
        checkSize()
    }

    fun finish() = ImportedBookmarks(folders, bookmarks, unsupported)

    private fun checkSize() {
        if (folders.size + bookmarks.size > MAX_ENTRIES) {
            throw BookmarkFileException(BookmarkFileException.Reason.TooLarge)
        }
    }

    companion object {
        const val MAX_ENTRIES = 100_000
        const val MAX_DEPTH = 64

        /** In characters. SQLite's rows can only be read back up to 2 MB. */
        const val MAX_URL = 65_536
        const val MAX_TEXT = 4_096
    }
}
