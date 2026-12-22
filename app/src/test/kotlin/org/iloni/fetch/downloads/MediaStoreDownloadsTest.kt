package org.iloni.fetch.downloads

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class MediaStoreDownloadsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val downloads = MediaStoreDownloads(context, TestFileTypes) { LocalDateTime.of(2026, 12, 22, 1, 18) }
    private lateinit var provider: FakeMediaProvider

    @Before
    fun registerProvider() {
        provider = Robolectric.setupContentProvider(FakeMediaProvider::class.java, MediaStore.AUTHORITY)
        provider.folder = folder.root
    }

    @Test
    fun aFileIsPendingInDownloadsUntilItIsPublished() {
        val uri = downloads.create("report.pdf")

        val row = provider.rows.values.single()
        assertEquals("content://media/external_primary/downloads", provider.insertedInto.toString())
        assertEquals("report.pdf", row.getAsString(MediaStore.Downloads.DISPLAY_NAME))
        assertEquals("application/pdf", row.getAsString(MediaStore.Downloads.MIME_TYPE))
        assertEquals("Download", row.getAsString(MediaStore.Downloads.RELATIVE_PATH))
        assertEquals(1, row.getAsInteger(MediaStore.Downloads.IS_PENDING))

        downloads.open(uri).use { it.write("hello".toByteArray()) }
        assertNull("an unfinished file cannot be opened", downloads.sizeOf(uri))

        assertEquals("report.pdf", downloads.publish(uri))
        assertEquals(0, row.getAsInteger(MediaStore.Downloads.IS_PENDING))
        assertEquals(5L, downloads.sizeOf(uri))
    }

    @Test
    fun aNameMediaStoreHasNoNumberLeftForGetsTheDate() {
        val names =
            listOf("export.csv", "LICENSE").map { name ->
                provider.exhausted = name
                downloads.publish(downloads.create(name))
            }

        assertEquals(listOf("export 2026-12-22 011800.csv", "LICENSE 2026-12-22 011800"), names)
        assertTrue(provider.rows.values.all { it.getAsInteger(MediaStore.Downloads.IS_PENDING) == 0 })
    }

    @Test
    fun aNameKeepsItsExtensionWhateverTypeTheSiteGave() {
        downloads.create("setup.unknown")
        downloads.create("LICENSE")
        downloads.create("PHOTO.PNG")

        assertEquals(
            listOf("application/octet-stream", "application/octet-stream", "image/png"),
            provider.rows.values.map { it.getAsString(MediaStore.Downloads.MIME_TYPE) },
        )
    }

    @Test
    fun aRefusedOrVanishedFileThrows() {
        val uri = downloads.create("a.txt")
        downloads.delete(uri)

        assertThrows(FileNotFoundException::class.java) { downloads.publish(uri) }
        provider.refuses = true
        assertThrows(IOException::class.java) { downloads.create("b.txt") }
    }

    @Test
    fun aFileDeletedOrTrashedByTheUserHasNoSize() {
        val deleted = downloads.create("a.txt").also { downloads.open(it).close() }
        val trashed = downloads.create("b.txt").also { downloads.open(it).close() }
        listOf(deleted, trashed).forEach(downloads::publish)
        assertEquals(0L, downloads.sizeOf(deleted))

        provider.fileOf(deleted).delete()
        provider.rows.getValue(ContentUris.parseId(trashed)).put(MediaStore.Downloads.IS_TRASHED, 1)

        assertNull("its row outlived it", downloads.sizeOf(deleted))
        assertNull(downloads.sizeOf(trashed))
        assertNull(downloads.sizeOf(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, 99)))
    }

    @Test
    fun onlyFetchsOwnPendingFilesAreSweptAway() {
        downloads.deleteUnfinished()

        val (uri, extras) = provider.sweeps.single()
        assertEquals("content://media/external_primary/downloads", uri.toString())
        assertEquals(MediaStore.MATCH_ONLY, extras.getInt(MediaStore.QUERY_ARG_MATCH_PENDING))
        assertEquals("owner_package_name = ?", extras.getString(ContentResolver.QUERY_ARG_SQL_SELECTION))
        assertArrayEquals(
            arrayOf(context.packageName),
            extras.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS),
        )
    }

    /** As much of MediaStore as Fetch uses: rows, and files in [folder]. */
    class FakeMediaProvider : ContentProvider() {
        lateinit var folder: File
        val rows = linkedMapOf<Long, ContentValues>()
        val sweeps = mutableListOf<Pair<Uri, Bundle>>()
        var insertedInto: Uri? = null
        var refuses = false

        /** A name taken, with every number MediaStore would give it. */
        var exhausted: String? = null

        fun fileOf(uri: Uri) = File(folder, ContentUris.parseId(uri).toString())

        override fun onCreate() = true

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? {
            if (refuses) return null
            insertedInto = uri
            val id = rows.size + 1L
            rows[id] = ContentValues(values)
            return ContentUris.withAppendedId(uri, id)
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            val row = rows[ContentUris.parseId(uri)] ?: return 0
            val name =
                values?.getAsString(MediaStore.Downloads.DISPLAY_NAME)
                    ?: row.getAsString(MediaStore.Downloads.DISPLAY_NAME)
            check(name != exhausted) { "Failed to build unique file" }
            row.putAll(values)
            return 1
        }

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = if (rows.remove(ContentUris.parseId(uri)) == null) 0 else 1

        override fun delete(
            uri: Uri,
            extras: Bundle?,
        ): Int {
            if (extras?.containsKey(MediaStore.QUERY_ARG_MATCH_PENDING) != true) return super.delete(uri, extras)
            sweeps += uri to extras
            return 0
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val columns = projection.orEmpty()
            return MatrixCursor(columns).apply {
                rows[ContentUris.parseId(uri)]?.let { row ->
                    addRow(
                        columns.map {
                            if (it == MediaStore.Downloads.DISPLAY_NAME) {
                                row.getAsString(
                                    it,
                                )
                            } else {
                                row.getAsInteger(it) ?: 0
                            }
                        },
                    )
                }
            }
        }

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor = ParcelFileDescriptor.open(fileOf(uri), ParcelFileDescriptor.parseMode(mode))

        override fun getType(uri: Uri): String? = null
    }
}
