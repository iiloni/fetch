package org.iloni.fetch.core.data.shortcuts

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.FetchDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomShortcutRepositoryTest {
    private val database = FetchDatabase.inMemory(ApplicationProvider.getApplicationContext())
    private val repository = RoomShortcutRepository(database.pinnedShortcuts(), clock = { 1_000L })

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun pinnedShortcutsKeepTheirOrder() =
        runTest {
            repository.pin("Example", "https://example.com/")
            val middle = repository.pin("Mozilla", "https://www.mozilla.org/")
            repository.pin("Kotlin", "https://kotlinlang.org/")

            repository.unpin(middle)
            repository.pin("Android", "https://developer.android.com/")

            val shortcuts = repository.shortcuts().first()
            assertEquals(listOf("Example", "Kotlin", "Android"), shortcuts.map { it.title })
            assertEquals(listOf(0, 2, 3), shortcuts.map { it.position })
        }

    @Test
    fun setPinnedTogglesAPageWithoutDuplicates() =
        runTest {
            val url = "https://example.com/"

            repository.setPinned("Example", url, pinned = true)
            repository.setPinned("Example again", url, pinned = true)
            assertEquals(listOf("Example"), repository.shortcuts().first().map { it.title })
            assertEquals(setOf(url), repository.pinnedUrls().first())

            repository.setPinned("Example", url, pinned = false)
            assertTrue(repository.pinnedUrls().first().isEmpty())
        }

    private suspend fun titles() = repository.shortcuts().first().map { it.title }

    @Test
    fun anUpdateKeepsTheShortcutsPlace() =
        runTest {
            val first = repository.pin("One", "https://one.example/")
            repository.pin("Two", "https://two.example/")

            repository.update(first, "Uno", "https://uno.example/")

            val shortcuts = repository.shortcuts().first()
            assertEquals(listOf("Uno", "Two"), shortcuts.map { it.title })
            assertEquals("https://uno.example/", shortcuts.first().url)
            assertEquals(first, shortcuts.first().id)
        }

    @Test
    fun anUpdateNeverBringsBackAnUnpinnedShortcut() =
        runTest {
            val gone = repository.pin("One", "https://one.example/")
            repository.unpin(gone)
            repository.update(gone, "Uno", "https://uno.example/")
            assertTrue(titles().isEmpty())
        }

    @Test
    fun aReorderIsKeptAndLaterPinsStillGoLast() =
        runTest {
            val (one, two, three) = listOf("One", "Two", "Three").map { repository.pin(it, "https://$it.example/") }

            repository.reorder(listOf(three, one, two))
            assertEquals(listOf("Three", "One", "Two"), titles())
            assertEquals(listOf(0, 1, 2), repository.shortcuts().first().map { it.position })

            repository.pin("Four", "https://four.example/")
            assertEquals(listOf("Three", "One", "Two", "Four"), titles())
        }

    @Test
    fun aReorderNeitherLosesNorBringsBackWhatChangedMeanwhile() =
        runTest {
            val (one, two, three) = listOf("One", "Two", "Three").map { repository.pin(it, "https://$it.example/") }
            repository.unpin(two)
            repository.pin("New", "https://new.example/")

            repository.reorder(listOf(three, two, one))

            assertEquals(listOf("Three", "One", "New"), titles())
        }

    @Test
    fun shortcutsAnOrderDoesNotNameKeepTheirPlaces() {
        val shortcuts = (1L..4L).map { PinnedShortcut(it, "$it", "https://$it.example/", it.toInt()) }
        assertEquals(listOf(4L, 2L, 3L, 1L), shortcuts.inOrder(listOf(4, 1)).map { it.id })
        assertEquals(listOf(2L, 1L, 3L, 4L), shortcuts.inOrder(listOf(2, 9, 2, 1)).map { it.id })
        assertEquals(shortcuts, shortcuts.inOrder(emptyList()))
    }
}
