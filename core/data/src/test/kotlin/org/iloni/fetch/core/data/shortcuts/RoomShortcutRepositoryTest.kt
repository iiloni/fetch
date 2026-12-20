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
}
