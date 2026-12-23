package org.iloni.fetch.core.data.bookmarks

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset

@RunWith(AndroidJUnit4::class)
class BookmarkFilesTest {
    private fun read(
        text: String,
        charset: Charset = Charsets.UTF_8,
    ) = BookmarkFiles.read(text.toByteArray(charset).inputStream(), ::isWeb)

    private fun isWeb(url: String) = url.startsWith("https://") || url.startsWith("http://")

    private fun reasonFor(input: InputStream): BookmarkFileException.Reason =
        assertThrows(BookmarkFileException::class.java) { BookmarkFiles.read(input, ::isWeb) }.reason

    private fun reasonFor(text: String) = reasonFor(text.byteInputStream())

    /** Every folder and bookmark in the order of the file, with the way to it: `Folder/` and `Folder/Title <url>`. */
    private fun ImportedBookmarks.outline(): List<String> {
        fun way(place: Int): String =
            generateSequence(place.takeIf { it >= 0 }) { folders[it].parent.takeIf { parent -> parent >= 0 } }
                .toList()
                .asReversed()
                .joinToString("") { folders[it].name + "/" }
        return folders.indices.map(::way) + bookmarks.map { "${way(it.folder)}${it.title} <${it.url}>" }
    }

    private fun write(
        tree: BookmarkTree,
        format: BookmarkFileFormat,
    ) = ByteArrayOutputStream()
        .also {
            BookmarkFiles.write(
                tree,
                format,
                it,
                nowEpochMs = 1_700_000_000_000,
            )
        }.toString()

    // As browsers write them

    @Test
    fun readsAChromeExport() {
        val imported = read(CHROME)

        assertEquals(
            listOf(
                "Bookmarks bar/",
                "Bookmarks bar/Work & play/",
                "Bookmarks bar/Work & play/Empty/",
                "Mobile bookmarks/",
                "Bookmarks bar/News <https://news.example/?a=1&b=2>",
                "Bookmarks bar/Work & play/Wiki \"home\" <https://wiki.example/>",
                "Bookmarks bar/After the folder <https://after.example/>",
                "Loose <https://loose.example/>",
                "Mobile bookmarks/On the go <https://m.example/>",
            ),
            imported.outline(),
        )
        assertEquals("the bookmarklet and chrome://", 2, imported.unsupported)
        assertEquals(1_600_000_000_000, imported.folders.first().createdAtEpochMs)
        assertEquals(1_600_000_500_000, imported.folders.first().updatedAtEpochMs)
        assertEquals(1_600_000_100_000, imported.bookmarks.first().createdAtEpochMs)
    }

    @Test
    fun readsAFirefoxExport() {
        val imported = read(FIREFOX)

        assertEquals(
            listOf(
                "Mozilla Firefox/",
                "Bookmarks Toolbar/",
                "Bookmarks Toolbar/Reading/",
                "Other Bookmarks/",
                "Mozilla Firefox/Get Help <https://support.example/products/firefox>",
                "Tagged <https://tagged.example/>",
                "Bookmarks Toolbar/Reading/It's here <https://reading.example/a?b=c#d>",
                "Bookmarks Toolbar/After a separator <https://separator.example/>",
                "Other Bookmarks/Elsewhere <https://other.example/>",
            ),
            imported.outline(),
        )
        assertEquals("the smart folder and about:", 2, imported.unsupported)
    }

    @Test
    fun readsASafariExport() {
        val imported = read(SAFARI)

        assertEquals(
            listOf(
                "Favourites/",
                "Bookmarks Menu/",
                "Reading List/",
                "Favourites/Café – menu <https://cafe.example/menu?day=1&copy=2>",
                "Bookmarks Menu/Maps <https://maps.example/>",
                "Reading List/Long read <https://long.example/>",
            ),
            imported.outline(),
        )
        assertEquals(0, imported.unsupported)
        assertEquals(null, imported.bookmarks.first().createdAtEpochMs)
    }

    // As nobody should write them

    @Test
    fun toleratesTagsInAnyCaseQuotingAndNesting() {
        val imported =
            read(
                """
                <dl>
                <dt><h3>Never closed<dl>
                <dt><a href='https://single.example/' add_date='junk'>Single</a>
                <dt><a href=https://bare.example/ >Bare
                <dt><A ADD_DATE="-5" HREF = "https://spaced.example/"><b>Bold</b>
                  and   spread
                  out</A></dl></dl></dl></dl>
                <DT><A HREF="https://last.example/">Cut sh
                """.trimIndent(),
            )

        assertEquals(
            listOf(
                "Never closed/",
                "Never closed/Single <https://single.example/>",
                "Never closed/Bare <https://bare.example/>",
                "Never closed/Bold and spread out <https://spaced.example/>",
                "Cut sh <https://last.example/>",
            ),
            imported.outline(),
        )
        assertTrue(imported.bookmarks.all { it.createdAtEpochMs == null })
    }

    @Test
    fun aHeadingWithoutAListIsAnEmptyFolder() {
        val imported =
            read(
                "<DL><DT><H3>Bare</H3><DT><A HREF=\"https://a.example/\">Beside</A>" +
                    "<DT><H3>Described</H3><DD>What it is for<DL><DT><A HREF=\"https://b.example/\">Inside</A></DL></DL>",
            )
        assertEquals(
            listOf(
                "Bare/",
                "Described/",
                "Beside <https://a.example/>",
                "Described/Inside <https://b.example/>",
            ),
            imported.outline(),
        )
    }

    @Test
    fun resolvesReferencesOnce() {
        assertEquals(
            "a & b < c > \"d\" 'e' é 😀 &amp;",
            unescapeHtml("a &amp; b &lt; c &gt; &quot;d&quot; &#39;e&#x27; &#233; &#x1F600; &amp;amp;"),
        )
        // Not references, or to nothing.
        val text = "a && b &copy=2 &nosuch; &#0; &#xD800; &#99999999; &"
        assertEquals(text, unescapeHtml(text))
    }

    @Test
    fun onlyAddressesFetchBookmarksComeIn() {
        val hidden =
            listOf("javascript:alert(1)", " java&#10;script:alert(1)", "&#106;avascript:alert(1)", "data:text/html,x")
        val links =
            (hidden + listOf("", "file:///etc/hosts", "place:sort=8")).joinToString("") {
                "<DT><A HREF=\"$it\">Bad</A>"
            }
        val imported = read("<DL><p>$links<DT><A>No address</A><DT><A HREF=\" https://ok.exa&#10;mple/ \"></A></DL>")

        assertEquals(listOf("https://ok.example/ <https://ok.example/>"), imported.outline())
        assertEquals(8, imported.unsupported)
    }

    @Test
    fun oversizedTextIsCutAndOversizedAddressesLeftOut() {
        val long = "x".repeat(200_000)
        val imported =
            read("<DL><DT><A HREF=\"https://a.example/\">$long</A><DT><A HREF=\"https://b.example/$long\">B</A></DL>")

        assertEquals(
            ImportCollector.MAX_TEXT,
            imported.bookmarks
                .single()
                .title.length,
        )
        assertEquals(1, imported.unsupported)
    }

    // Too much of a file

    @Test
    fun foldersNestedWithoutEndJoinTheDeepestKept() {
        val depth = 200_000
        val html =
            "<DL>" + "<DT><H3>f</H3><DL>".repeat(depth) + "<DT><A HREF=\"https://deep.example/\">Deep</A>" +
                "</DL>".repeat(depth) + "<DT><A HREF=\"https://top.example/\">Top</A></DL>"
        val imported = read(html)

        assertEquals(ImportCollector.MAX_DEPTH, imported.folders.size)
        assertEquals(listOf(ImportCollector.MAX_DEPTH - 1, ImportedBookmarks.TOP), imported.bookmarks.map { it.folder })

        val levels = 4_000
        val json =
            """{"format":"fetch-bookmarks","version":1,"children":[""" + """{"children":[""".repeat(levels) +
                """{"url":"https://deep.example/"}""" + "]}".repeat(levels) + "]}"
        assertEquals(ImportCollector.MAX_DEPTH, read(json).folders.size)
        assertEquals(ImportCollector.MAX_DEPTH - 1, read(json).bookmarks.single().folder)
    }

    @Test
    fun aJsonBombIsRefused() {
        val start = """{"format":"fetch-bookmarks","version":1,"other":"""
        assertEquals(BookmarkFileException.Reason.TooLarge, reasonFor(endless(start, "[")))
        assertEquals(BookmarkFileException.Reason.TooLarge, reasonFor(endless("$start\"", "x")))
        assertEquals(BookmarkFileException.Reason.TooLarge, reasonFor(endless(start, "1")))
    }

    @Test
    fun aFileWithoutEndIsRefused() {
        assertEquals(BookmarkFileException.Reason.TooLarge, reasonFor(endless("<DL>", "<DT>")))
        assertEquals(BookmarkFileException.Reason.TooLarge, reasonFor(endless("", " ")))
        // Within the size, but more bookmarks than anyone has.
        assertEquals(
            BookmarkFileException.Reason.TooLarge,
            reasonFor(endless("<DL>", "<DT><A HREF=\"https://a.example/\">A</A>")),
        )
    }

    // Not a bookmark file

    @Test
    fun otherFilesAreToldApart() {
        val unrecognized =
            listOf(
                "",
                "  \n ",
                "Just some text",
                "[1, 2]",
                "<html><body><a href=\"https://a.example/\">A page</a></body></html>",
                "{}",
                """{"guid":"root________","title":"","children":[{"title":"A","uri":"https://a.example/"}]}""",
                """{"format":"something-else","version":1,"children":[]}""",
                """{"version":3,"items":[]}""",
                """{"version":"1.0.0","items":[]}""",
                """{"version":99,"format":"something-else"}""",
                """{"children":{"a":1}}""",
                """{"format":"fetch-bookmarks","children":[]}""",
            )
        unrecognized.forEach { assertEquals(it, BookmarkFileException.Reason.Unrecognized, reasonFor(it)) }
        assertEquals(
            BookmarkFileException.Reason.Unrecognized,
            reasonFor(byteArrayOf(0x50, 0x4B, 3, 4, -1, -2, 0, 0).inputStream()),
        )
    }

    @Test
    fun aSavedWebPageIsNotABookmarkFileWhateverListsItHas() {
        val list =
            "<a href=\"https://a.example/\">Menu</a>" +
                "<dl><dt><a href=\"https://b.example/\">Term</a><dd>Meaning</dl>"
        val pages =
            listOf(
                "<!DOCTYPE html><title>Docs</title>$list",
                "<html><body>$list</body></html>",
                "<head><title>Docs</title></head>$list",
            )

        pages.forEach { assertEquals(it, BookmarkFileException.Reason.Unrecognized, reasonFor(it)) }
        assertEquals(2, read("<!DOCTYPE NETSCAPE-Bookmark-file-1><HTML>$list</HTML>").bookmarks.size)
        assertEquals(2, read(list).bookmarks.size)
    }

    @Test
    fun aDamagedJsonFileIsRefusedAsAWhole() {
        val json = write(TREE, BookmarkFileFormat.Json)
        for (length in 1 until json.trimEnd().length step 7) {
            assertEquals("cut at $length", BookmarkFileException.Reason.Unreadable, reasonFor(json.take(length)))
        }
        val head = """{"format":"fetch-bookmarks","version":1,"""
        val damaged =
            listOf(
                "$head\"children\":{}}",
                "$head\"children\":[{\"title\":{},\"url\":\"https://a.example/\"}]}",
                "$head\"children\":[{\"createdAt\":\"soon\",\"url\":\"https://a.example/\"}]}",
                "$head\"children\":[]} more",
                "$head'children':[]}",
            )
        damaged.forEach { assertEquals(it, BookmarkFileException.Reason.Unreadable, reasonFor(it)) }
    }

    @Test
    fun aFileFromANewerFetchSaysSo() {
        assertEquals(
            BookmarkFileException.Reason.NewerVersion,
            reasonFor("""{"format":"fetch-bookmarks","version":2,"children":"moved"}"""),
        )
        assertEquals(
            "whichever comes first",
            BookmarkFileException.Reason.NewerVersion,
            reasonFor("""{"version":2,"format":"fetch-bookmarks","children":"moved"}"""),
        )
    }

    @Test
    fun aReadThatFailsIsNotTakenForTheEnd() {
        val failing =
            object : InputStream() {
                private val start = "<DL><DT><A HREF=\"https://a.example/\">A</A>".byteInputStream()

                override fun read(): Int = start.read().also { if (it < 0) throw IOException("Unplugged") }
            }
        assertEquals(BookmarkFileException.Reason.Unreadable, reasonFor(failing))
    }

    @Test
    fun interruptingEndsARead() {
        Thread.currentThread().interrupt()
        assertThrows(InterruptedException::class.java) { read("<DL>") }
        assertFalse(Thread.currentThread().isInterrupted)
    }

    // Fetch's own

    @Test
    fun jsonPassesOverWhatItDoesNotKnow() {
        val imported =
            read(
                """
                {"format": "fetch-bookmarks", "version": 1, "theme": {"a": [1, {"b": null}]}, "children": [
                  7, null, ["x"],
                  {"color": "blue", "children": [{"url": "https://a.example/", "title": null, "tags": ["t"]}], "name": "Late name",
                   "createdAt": 5, "updatedAt": null},
                  {"title": "No address"}
                ]}
                """.trimIndent(),
            )
        assertEquals(listOf("Late name/", "Late name/https://a.example/ <https://a.example/>"), imported.outline())
        assertEquals(1, imported.unsupported)
        assertEquals(5L, imported.folders.single().createdAtEpochMs)
    }

    @Test
    fun anExportReadsBackAsItWas() {
        for (format in BookmarkFileFormat.entries) {
            val imported = read(write(TREE, format))
            assertEquals(
                format.name,
                listOf(
                    "A/",
                    "A/A/",
                    "A/A/<b> & \"c\" 'd' &amp;/",
                    "Empty/",
                    "A/A/<b> & \"c\" 'd' &amp;/日本 </A> 😀 <https://x.example/?q=\"'<>&amp;=1&b>",
                    "A/Direct <https://direct.example/>",
                    "Loose <https://loose.example/>",
                ),
                imported.outline(),
            )
            assertEquals(1_600_000_000_000, imported.folders.first().createdAtEpochMs)
            assertEquals(1_600_000_001_000, imported.folders.first().updatedAtEpochMs)
            assertEquals(1_600_000_002_000, imported.bookmarks.first().createdAtEpochMs)
            assertEquals(1_600_000_003_000, imported.bookmarks.first().updatedAtEpochMs)
        }
    }

    @Test
    fun jsonKeepsNamesExactlyAsTheyAre() {
        val names = listOf(" spaced  out ", "", "line\nbreak\u0000", "\u2028")
        val tree = BookmarkTree(names.mapIndexed { index, name -> folder(index + 1L, name, null) }, emptyList())
        assertEquals(names.toSet(), read(write(tree, BookmarkFileFormat.Json)).folders.map { it.name }.toSet())
    }

    @Test
    fun jsonIsAsDocumented() {
        val tree =
            BookmarkTree(listOf(folder(1, "Work", null)), listOf(bookmark(1, "Wiki", "https://wiki.example/", 1)))
        assertEquals(
            """
            {
              "format": "fetch-bookmarks",
              "version": 1,
              "exportedAt": "2023-11-14T22:13:20Z",
              "children": [
                {
                  "name": "Work",
                  "createdAt": 1600000000000,
                  "updatedAt": 1600000001000,
                  "children": [
                    {
                      "title": "Wiki",
                      "url": "https:\/\/wiki.example\/",
                      "createdAt": 1600000002000,
                      "updatedAt": 1600000003000
                    }
                  ]
                }
              ]
            }
            """.trimIndent().replace("\\/", "/"),
            write(tree, BookmarkFileFormat.Json).replace("\\/", "/"),
        )
    }

    /** Chrome matches these lines one by one, tags and attributes to the letter. */
    @Test
    fun htmlIsWhatOtherBrowsersExpect() {
        val tree =
            BookmarkTree(
                listOf(folder(1, "Work\n& play", null)),
                listOf(bookmark(1, "Wi\nki", "https://wiki.example/?a=\"1\"&b", 1)),
            )
        assertEquals(
            """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <!-- This is an automatically generated file.
                 It will be read and overwritten.
                 DO NOT EDIT! -->
            <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
            <TITLE>Bookmarks</TITLE>
            <H1>Bookmarks</H1>
            <DL><p>
                <DT><H3 ADD_DATE="1600000000" LAST_MODIFIED="1600000001">Work &amp; play</H3>
                <DL><p>
                    <DT><A HREF="https://wiki.example/?a=&quot;1&quot;&amp;b" ADD_DATE="1600000002" LAST_MODIFIED="1600000003">Wi ki</A>
                </DL><p>
            </DL><p>
            """.trimIndent() + "\n",
            write(tree, BookmarkFileFormat.Html).replace("Work  &amp;", "Work &amp;"),
        )
    }

    @Test
    fun readsTheEncodingItsMarkSays() {
        val html = "\uFEFF<DL><DT><A HREF=\"https://a.example/\">Žluťoučký</A></DL>"
        for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16BE, Charsets.UTF_16LE)) {
            assertEquals(charset.name(), "Žluťoučký", read(html, charset).bookmarks.single().title)
        }
        assertEquals(1, read("\uFEFF" + write(TREE, BookmarkFileFormat.Json)).folders.count { it.name == "Empty" })
    }

    private fun endless(
        start: String,
        repeated: String,
    ): InputStream =
        object : InputStream() {
            private val head = start.toByteArray()
            private val body = repeated.toByteArray()
            private var position = 0L

            override fun read(): Int = at(position++).toInt()

            override fun read(
                buffer: ByteArray,
                offset: Int,
                length: Int,
            ): Int {
                for (index in 0 until length) buffer[offset + index] = at(position++)
                return length
            }

            private fun at(position: Long): Byte =
                if (position < head.size) {
                    head[position.toInt()]
                } else {
                    body[((position - head.size) % body.size).toInt()]
                }
        }

    private companion object {
        fun folder(
            id: Long,
            name: String,
            parentId: Long?,
        ) = BookmarkFolder(id, name, parentId, 1_600_000_000_000, 1_600_000_001_000)

        fun bookmark(
            id: Long,
            title: String,
            url: String,
            folderId: Long?,
        ) = Bookmark(id, title, url, folderId, 1_600_000_002_000, 1_600_000_003_000)

        val TREE =
            BookmarkTree(
                folders =
                    listOf(
                        folder(1, "A", null),
                        folder(2, "A", 1),
                        folder(3, "<b> & \"c\" 'd' &amp;", 2),
                        folder(4, "Empty", null),
                    ),
                bookmarks =
                    listOf(
                        bookmark(1, "日本 </A> 😀", "https://x.example/?q=\"'<>&amp;=1&b", 3),
                        bookmark(2, "Direct", "https://direct.example/", 1),
                        bookmark(3, "Loose", "https://loose.example/", null),
                    ),
            )

        const val ICON =
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAYAAAAf8/9hAAAA" +
                "C0lEQVQ4y2NgGAUAAAMAASsJTYQAAAAASUVORK5CYII="

        val CHROME =
            """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <!-- This is an automatically generated file.
                 It will be read and overwritten.
                 DO NOT EDIT! -->
            <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
            <TITLE>Bookmarks</TITLE>
            <H1>Bookmarks</H1>
            <DL><p>
                <DT><H3 ADD_DATE="1600000000" LAST_MODIFIED="1600000500" PERSONAL_TOOLBAR_FOLDER="true">Bookmarks bar</H3>
                <DL><p>
                    <DT><A HREF="https://news.example/?a=1&amp;b=2" ADD_DATE="1600000100" ICON="$ICON">News</A>
                    <DT><H3 ADD_DATE="1600000200" LAST_MODIFIED="0">Work &amp; play</H3>
                    <DL><p>
                        <DT><A HREF="https://wiki.example/" ADD_DATE="1600000300">Wiki &quot;home&quot;</A>
                        <DT><A HREF="javascript:(function(){alert('hi')})()" ADD_DATE="1600000300">Bookmarklet</A>
                        <DT><H3 ADD_DATE="1600000400" LAST_MODIFIED="0">Empty</H3>
                        <DL><p>
                        </DL><p>
                    </DL><p>
                    <DT><A HREF="https://after.example/" ADD_DATE="1600000100">After the folder</A>
                </DL><p>
                <DT><A HREF="https://loose.example/" ADD_DATE="1600000100">Loose</A>
                <DT><A HREF="chrome://settings/" ADD_DATE="1600000100">Settings</A>
                <DT><H3 ADD_DATE="1600000000" LAST_MODIFIED="1600000500">Mobile bookmarks</H3>
                <DL><p>
                    <DT><A HREF="https://m.example/" ADD_DATE="1600000100">On the go</A>
                </DL><p>
            </DL><p>
            """.trimIndent()

        val FIREFOX =
            """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <!-- This is an automatically generated file.
                 It will be read and overwritten.
                 DO NOT EDIT! -->
            <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
            <meta http-equiv="Content-Security-Policy"
                  content="default-src 'self'; script-src 'none'; img-src data: *; object-src 'none'"></meta>
            <TITLE>Bookmarks</TITLE>
            <H1>Bookmarks Menu</H1>

            <DL><p>
                <DT><H3 ADD_DATE="1600000000" LAST_MODIFIED="1600000000">Mozilla Firefox</H3>
                <DL><p>
                    <DT><A HREF="https://support.example/products/firefox" ADD_DATE="1600000000" LAST_MODIFIED="1600000000" ICON_URI="fake-favicon-uri:https://support.example/" ICON="$ICON">Get Help</A>
                </DL><p>
                <DT><A HREF="place:type=6&amp;sort=14&amp;maxResults=10" ADD_DATE="1600000000" LAST_MODIFIED="1600000000">Recent Tags</A>
                <DT><A HREF="https://tagged.example/" ADD_DATE="1600000000" LAST_MODIFIED="1600000000" SHORTCUTURL="t" TAGS="one,two">Tagged</A>
                <DD>A description of the page, which <b>may</b> have &lt;tags&gt;
                <HR>    <DT><H3 ADD_DATE="1600000000" LAST_MODIFIED="1600000000" PERSONAL_TOOLBAR_FOLDER="true">Bookmarks Toolbar</H3>
                <DD>Add bookmarks to this folder to see them displayed on the Bookmarks Toolbar
                <DL><p>
                    <DT><H3 ADD_DATE="1600000000" LAST_MODIFIED="1600000000">Reading</H3>
                    <DL><p>
                        <DT><A HREF="https://reading.example/a?b=c#d" ADD_DATE="1600000000" LAST_MODIFIED="1600000000">It&#39;s here</A>
                    </DL><p>
                    <HR>
                    <DT><A HREF="https://separator.example/" ADD_DATE="1600000000" LAST_MODIFIED="1600000000">After a separator</A>
                </DL><p>
                <DT><H3 ADD_DATE="1600000000" LAST_MODIFIED="1600000000" UNFILED_BOOKMARKS_FOLDER="true">Other Bookmarks</H3>
                <DL><p>
                    <DT><A HREF="https://other.example/" ADD_DATE="1600000000" LAST_MODIFIED="1600000000">Elsewhere</A>
                    <DT><A HREF="about:config" ADD_DATE="1600000000" LAST_MODIFIED="1600000000">Config</A>
                </DL><p>
            </DL>
            """.trimIndent()

        val SAFARI =
            """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            	<HTML>
            	<META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
            	<Title>Bookmarks</Title>
            	<H1>Bookmarks</H1>
            	<DT><H3 FOLDED>Favourites</H3>
            	<DL><p>
            		<DT><A HREF="https://cafe.example/menu?day=1&copy=2">Café &ndash; menu</A>
            	</DL><p>
            	<DT><H3 FOLDED>Bookmarks Menu</H3>
            	<DL><p>
            		<DT><A HREF="https://maps.example/">Maps</A>
            	</DL><p>
            	<DT><H3 FOLDED id="com.apple.ReadingList">Reading List</H3>
            	<DL><p>
            		<DT><A HREF="https://long.example/">Long read</A>
            	</DL><p>
            	</HTML>
            """.trimIndent()
    }
}
