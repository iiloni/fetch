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
            repository.replaceAll(listOf(tab("a"), tab("b"), tab("c")), emptyList())
            repository.replaceAll(listOf(tab("c"), tab("a", active = true)), emptyList())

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
            val error =
                runCatching {
                    repository.replaceAll(
                        listOf(tab("a", true), tab("b", true)),
                        emptyList(),
                    )
                }.exceptionOrNull()

            assertTrue(error is IllegalArgumentException)
            assertTrue(repository.restore().isEmpty())
        }

    @Test
    fun savingAnActiveTabDeactivatesTheOthers() =
        runTest {
            repository.replaceAll(listOf(tab("a", active = true), tab("b")), emptyList())

            repository.save(tab("b", active = true, position = 1).copy(title = "B!"))
            repository.save(tab("c", position = 2))

            val tabs = repository.tabs().first()
            assertEquals(listOf("a", "B!", "c"), tabs.map { it.title })
            assertEquals(listOf(false, true, false), tabs.map { it.isActive })
        }

    @Test
    fun removingAndClearing() =
        runTest {
            repository.replaceAll(listOf(tab("a"), tab("b")), emptyList())

            repository.remove("a")
            assertEquals(listOf("b"), repository.restore().map { it.id })

            repository.clear()
            assertTrue(repository.restore().isEmpty())
        }

    private fun group(
        id: String,
        name: String = id,
        color: TabGroupColor = TabGroupColor.Teal,
        collapsed: Boolean = false,
    ) = SavedTabGroup(id, name, color, collapsed, updatedAtEpochMs = 1_000L)

    @Test
    fun groupsAreReplacedAndClearedWithTheirTabs() =
        runTest {
            val work = group("g1", "Work", TabGroupColor.Rose, collapsed = true)
            val unnamed = group("g2", name = "")
            repository.replaceAll(
                listOf(tab("a").copy(groupId = "g1"), tab("b"), tab("c").copy(groupId = "g2")),
                listOf(work, unnamed),
            )
            assertEquals(listOf("g1", null, "g2"), repository.restore().map { it.groupId })
            assertEquals(listOf(work, unnamed), repository.restoreGroups())
            assertEquals(listOf(work, unnamed), repository.groups().first())

            repository.replaceAll(listOf(tab("a").copy(groupId = "g1")), listOf(work.copy(isCollapsed = false)))
            assertEquals(listOf(work.copy(isCollapsed = false)), repository.restoreGroups())

            repository.clear()
            assertTrue(repository.restoreGroups().isEmpty())
        }

    @Test
    fun savingOneTabOrGroupKeepsTheOthers() =
        runTest {
            repository.replaceAll(listOf(tab("a").copy(groupId = "g1"), tab("b")), listOf(group("g1")))

            repository.saveGroup(group("g1", "Renamed"))
            repository.saveGroup(group("g2"))
            repository.save(tab("b", position = 1).copy(groupId = "g2"))

            assertEquals(listOf("Renamed", "g2"), repository.restoreGroups().map { it.name })
            assertEquals(listOf("g1", "g2"), repository.restore().map { it.groupId })
        }

    @Test
    fun pinnedTabsAreReadBackAsSuch() =
        runTest {
            repository.replaceAll(listOf(tab("a").copy(isPinned = true), tab("b")), emptyList())
            assertEquals(listOf(true, false), repository.restore().map { it.isPinned })

            repository.save(tab("b", position = 1).copy(isPinned = true))
            assertEquals(listOf(true, true), repository.restore().map { it.isPinned })
        }

    @Test
    fun aTabsGroupMustBeSavedWithIt() =
        runTest {
            val stray = listOf(tab("a").copy(groupId = "gone"))
            val error = runCatching { repository.replaceAll(stray, emptyList()) }.exceptionOrNull()

            assertTrue(error is IllegalArgumentException)
            assertTrue(repository.restore().isEmpty())
        }

    @Test
    fun anUnknownColorReadsAsSlate() {
        assertEquals(TabGroupColor.Slate, TabGroupColor.of("Chartreuse"))
        TabGroupColor.entries.forEach { assertEquals(it, TabGroupColor.of(it.name)) }
    }
}
