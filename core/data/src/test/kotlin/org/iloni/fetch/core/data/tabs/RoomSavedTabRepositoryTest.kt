package org.iloni.fetch.core.data.tabs

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.testDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomSavedTabRepositoryTest {
    private val database = testDatabase()
    private val repository = RoomSavedTabRepository(database.savedTabs())

    @After
    fun closeDatabase() {
        database.close()
    }

    private fun tab(
        id: String,
        active: Boolean = false,
        position: Int = 99,
    ) = SavedTab(
        id = id,
        url = "https://$id.example/",
        title = id,
        position = position,
        isActive = active,
        sessionStateJson = """{"history":["$id"]}""",
        thumbnailPath = null,
        updatedAtEpochMs = 1_000L,
    )

    @Test
    fun replaceAllStoresTheStripInOrder() =
        runTest {
            repository.replaceAll(listOf(tab("a"), tab("b"), tab("c")))
            repository.replaceAll(listOf(tab("c"), tab("a", active = true)))

            val restored = repository.restore()
            assertEquals(listOf("c", "a"), restored.map { it.id })
            assertEquals(listOf(0, 1), restored.map { it.position })
            assertEquals(listOf(false, true), restored.map { it.isActive })
            assertEquals("""{"history":["a"]}""", restored[1].sessionStateJson)
            assertEquals(restored, repository.tabs().first())
        }

    @Test
    fun onlyOneTabMayBeActive() =
        runTest {
            val error = runCatching { repository.replaceAll(listOf(tab("a", true), tab("b", true))) }.exceptionOrNull()

            assertTrue(error is IllegalArgumentException)
            assertTrue(repository.restore().isEmpty())
        }

    @Test
    fun savingAnActiveTabDeactivatesTheOthers() =
        runTest {
            repository.replaceAll(listOf(tab("a", active = true), tab("b")))

            repository.save(tab("b", active = true, position = 1).copy(title = "B!"))
            repository.save(tab("c", position = 2))

            val tabs = repository.tabs().first()
            assertEquals(listOf("a", "B!", "c"), tabs.map { it.title })
            assertEquals(listOf(false, true, false), tabs.map { it.isActive })
        }

    @Test
    fun removingAndClearing() =
        runTest {
            repository.replaceAll(listOf(tab("a"), tab("b")))

            repository.remove("a")
            assertEquals(listOf("b"), repository.restore().map { it.id })

            repository.clear()
            assertTrue(repository.restore().isEmpty())
        }
}
