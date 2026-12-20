package org.iloni.fetch.core.data.bookmarks

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.TestClock
import org.iloni.fetch.core.data.testDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomBookmarkRepositoryTest {
    private val database = testDatabase()
    private val clock = TestClock()
    private val repository = RoomBookmarkRepository(database.bookmarks(), clock)

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun unfiledBookmarksComeFirstThenFoldersByName() =
        runTest {
            repository.add("Zulu", "https://zulu.example/", folderName = "work")
            repository.add("Mozilla", "https://www.mozilla.org/")
            repository.add("Alpha", "https://alpha.example/", folderName = "Reading")
            repository.add("android", "https://developer.android.com/")
            repository.add("Beta", "https://beta.example/", folderName = "work")

            val bookmarks = repository.bookmarks().first()
            assertEquals(listOf("android", "Mozilla", "Alpha", "Beta", "Zulu"), bookmarks.map { it.title })
            assertEquals(listOf("Reading", "work"), repository.folders().first())
        }

    @Test
    fun blankFoldersAreUnfiledAndTextIsTrimmed() =
        runTest {
            val id = repository.add("  Example  ", " https://example.com/ ", folderName = "   ")

            val bookmark = repository.bookmarks().first().single()
            assertEquals(id, bookmark.id)
            assertEquals("Example", bookmark.title)
            assertEquals("https://example.com/", bookmark.url)
            assertNull(bookmark.folderName)
            assertTrue(repository.folders().first().isEmpty())
        }

    @Test
    fun searchMatchesTitleOrUrlIgnoringCase() =
        runTest {
            repository.add("Kotlin docs", "https://kotlinlang.org/docs/")
            repository.add("Gecko", "https://firefox-source-docs.mozilla.org/")
            repository.add("Weather", "https://weather.example/")

            assertEquals(listOf("Gecko", "Kotlin docs"), repository.bookmarks("DOCS").first().map { it.title })
            assertEquals(listOf("Weather"), repository.bookmarks("weath").first().map { it.title })
            assertTrue(repository.bookmarks("%").first().isEmpty())
        }

    @Test
    fun updateMovesBetweenFoldersAndStampsTheChange() =
        runTest {
            val id = repository.add("Example", "https://example.com/", folderName = "Old")
            clock.now = 5_000L

            repository.update(id, "Example Domain", "https://example.org/", folderName = "New")

            val bookmark = repository.bookmarks().first().single()
            assertEquals("Example Domain", bookmark.title)
            assertEquals("https://example.org/", bookmark.url)
            assertEquals("New", bookmark.folderName)
            assertEquals(1_000L, bookmark.createdAtEpochMs)
            assertEquals(5_000L, bookmark.updatedAtEpochMs)
            assertEquals(listOf("New"), repository.folders().first())
        }

    @Test
    fun isBookmarkedFollowsAddAndDelete() =
        runTest {
            val url = "https://example.com/"
            assertFalse(repository.isBookmarked(url).first())

            val id = repository.add("Example", url)
            assertTrue(repository.isBookmarked(url).first())

            repository.delete(id)
            assertFalse(repository.isBookmarked(url).first())
            assertTrue(repository.bookmarks().first().isEmpty())
        }
}
