package org.iloni.fetch.ui.library

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.core.os.BundleCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.core.data.DataModule
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkImportSummary
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Import and export from the Bookmarks sheet, with a document picker that answers at once. */
@RunWith(AndroidJUnit4::class)
class BookmarkTransferTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val documents = shadowOf(app.contentResolver)
    private val fake = FakeBookmarkRepository(listOf(Bookmark(1, "Mozilla", "https://www.mozilla.org/", null, 0, 0)))

    /** What the picker was asked for, and what it answers: a document, or null when it is closed. */
    private var asked: Intent? = null
    private var picked: Uri? = "content://documents/bookmarks".toUri()
    private var hasPicker = true

    private val registry =
        object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                if (!hasPicker) throw ActivityNotFoundException()
                asked = contract.createIntent(app, input)
                dispatchResult(requestCode, picked)
            }
        }

    private fun show(bookmarks: BookmarkRepository = fake) {
        val owner =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry = registry
            }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                FetchTheme {
                    BookmarksSheet(bookmarks = bookmarks, shortcuts = FakeShortcutRepository(), onOpen = {})
                }
            }
        }
    }

    private fun choose(tag: String) {
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithTag(tag).performClick()
    }

    private fun import(
        file: String,
        expected: String,
    ) = import(file.byteInputStream(), expected)

    private fun import(
        file: InputStream,
        expected: String,
    ) {
        documents.registerInputStream(picked!!, file)
        choose(BOOKMARKS_IMPORT_TAG)
        waitFor(expected)
    }

    private fun waitFor(title: String) {
        compose.waitUntil(TIMEOUT) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun anImportSaysWhatItAddedAndLeftOut() {
        fake.importSummary = BookmarkImportSummary(added = 12, foldersAdded = 1, alreadySaved = 3, unsupported = 2)
        show()

        import("<DL><DT><A HREF=\"https://a.example/\">A</A></DL>", "Bookmarks imported")

        compose
            .onNodeWithText(
                "Added 12 bookmarks\nAdded 1 folder\nSkipped 3 already in the same folder\n" +
                    "Skipped 2 whose address is not a web page",
            ).assertIsDisplayed()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, asked?.action)
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithTag(BOOKMARK_TRANSFER_TAG).assertDoesNotExist()
    }

    @Test
    fun closingThePickerChangesNothing() {
        picked = null
        show()

        choose(BOOKMARKS_IMPORT_TAG)
        choose(BOOKMARKS_EXPORT_HTML_TAG)
        choose(BOOKMARKS_EXPORT_JSON_TAG)

        compose.onNodeWithTag(BOOKMARK_TRANSFER_TAG).assertDoesNotExist()
        assertEquals(0, fake.imports)
    }

    @Test
    fun filesThatCannotBeImportedSayWhy() {
        show()

        import("<p>Some page</p>", "Could not import bookmarks")
        compose.onNodeWithText("This is not a bookmark file Fetch can read.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()

        import("""{"format":"fetch-bookmarks","version":99}""", "Could not import bookmarks")
        compose.onNodeWithText("newer version of Fetch", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()

        import("""{"format":"fetch-bookmarks",""", "Could not import bookmarks")
        compose.onNodeWithText("damaged", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()

        // The document's app fails in ways of its own.
        val failing =
            object : InputStream() {
                override fun read(): Int = throw IllegalArgumentException("Provider gone")
            }
        import(failing, "Could not import bookmarks")
        compose.onNodeWithText("damaged", substring = true).assertIsDisplayed()
        assertEquals(0, fake.imports)
    }

    @Test
    fun aDeviceWithoutAPickerSaysSo() {
        hasPicker = false
        show()

        choose(BOOKMARKS_IMPORT_TAG)
        compose.onNodeWithText("No file picker").assertIsDisplayed()
    }

    @Test
    fun cancellingAnImportAddsNothing() {
        // A document that never comes, as from a server that does not answer.
        val waiting =
            object : InputStream() {
                override fun read(): Int {
                    Thread.sleep(Long.MAX_VALUE)
                    return -1
                }
            }
        show()

        import(waiting, "Importing bookmarks…")
        compose.onNodeWithTag(BOOKMARK_TRANSFER_TAG).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(BOOKMARK_TRANSFER_TAG).assertDoesNotExist()
        assertEquals(0, fake.imports)
    }

    @Test
    fun exportsInTheChosenFormat() {
        show()
        val html = ByteArrayOutputStream()
        documents.registerOutputStream(picked!!, html)
        choose(BOOKMARKS_EXPORT_HTML_TAG)
        waitFor("Bookmarks exported")
        compose.onNodeWithText("Saved 1 bookmark to the file.").assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()

        assertEquals(Intent.ACTION_CREATE_DOCUMENT, asked?.action)
        assertEquals("text/html", asked?.type)
        assertTrue(
            asked!!.getStringExtra(Intent.EXTRA_TITLE)!!.matches(Regex("fetch-bookmarks-\\d{4}-\\d\\d-\\d\\d\\.html")),
        )
        assertTrue(html.toString().startsWith("<!DOCTYPE NETSCAPE-Bookmark-file-1>"))
        assertTrue("https://www.mozilla.org/" in html.toString())

        val json = ByteArrayOutputStream()
        documents.registerOutputStream(picked!!, json)
        choose(BOOKMARKS_EXPORT_JSON_TAG)
        waitFor("Bookmarks exported")
        assertEquals("application/json", asked?.type)
        assertTrue("\"fetch-bookmarks\"" in json.toString())
    }

    @Test
    fun anExportThatFailsSaysSo() {
        show()
        documents.registerOutputStream(
            picked!!,
            object : OutputStream() {
                override fun write(byte: Int) = throw IOException("Disk full")
            },
        )
        choose(BOOKMARKS_EXPORT_HTML_TAG)
        waitFor("Could not export bookmarks")
    }

    /** The app the picked document is in, which cannot open it. */
    class BrokenDocuments : ContentProvider() {
        var size: Long? = 0
        val deleted = mutableListOf<Uri?>()

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<String>?,
            selection: String?,
            selectionArgs: Array<String>?,
            sortOrder: String?,
        ) = MatrixCursor(arrayOf(OpenableColumns.SIZE)).apply { addRow(arrayOf(size)) }

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor = throw FileNotFoundException("Offline")

        override fun call(
            method: String,
            arg: String?,
            extras: Bundle?,
        ): Bundle {
            if (method == "android:deleteDocument") {
                deleted += BundleCompat.getParcelable(extras!!, "uri", Uri::class.java)
            }
            return Bundle()
        }

        override fun getType(uri: Uri) = null

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ) = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<String>?,
        ) = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<String>?,
        ) = 0
    }

    @Test
    fun anExportThatNeverStartsLeavesNoEmptyFileButKeepsAFullOne() {
        val provider = Robolectric.buildContentProvider(BrokenDocuments::class.java).create("documents").get()
        show()

        for (size in listOf(120L, null)) {
            provider.size = size
            choose(BOOKMARKS_EXPORT_JSON_TAG)
            waitFor("Could not export bookmarks")
            compose.onNodeWithText("Done").performClick()
            assertEquals("a file of $size bytes", emptyList<Uri?>(), provider.deleted)
        }

        provider.size = 0
        choose(BOOKMARKS_EXPORT_JSON_TAG)
        waitFor("Could not export bookmarks")
        assertEquals(listOf(picked), provider.deleted)
    }

    @Test
    fun anImportReachesTheDatabaseAndTheSheet() {
        val bookmarks = DataModule.create(app).bookmarks
        show(bookmarks)

        import(
            "<DL><DT><H3>Work</H3><DL><DT><A HREF=\"https://wiki.example/\">Wiki</A></DL>" +
                "<DT><A HREF=\"javascript:alert(1)\">Script</A><DT><A HREF=\"https://a.example/\">Loose page</A></DL>",
            "Bookmarks imported",
        )
        compose.onNodeWithText("Done").performClick()

        waitFor("Loose page")
        compose.onNodeWithText("Script").assertDoesNotExist()
        compose.onNodeWithText("Work").performClick()
        compose.onNodeWithText("Wiki").assertIsDisplayed()
        val tree = runBlocking { bookmarks.tree().first() }
        assertEquals(2, tree.bookmarks.size)
        assertNull(tree.bookmarks.single { it.title == "Loose page" }.folderId)
    }

    private companion object {
        const val TIMEOUT = 10_000L
    }
}
