package org.iloni.fetch.browser

import android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.data.tabs.SavedTabGroup
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Tab groups and closing many tabs, through the browser: what is saved, restored and never written. */
@RunWith(AndroidJUnit4::class)
class TabGroupControllerTest {
    private val engine = FakeBrowserEngine()
    private val savedTabs = FakeSavedTabRepository()
    private lateinit var controller: BrowserController

    private fun TestScope.start(
        vararg saved: SavedTab,
        groups: List<SavedTabGroup> = emptyList(),
    ) {
        savedTabs.state.value = saved.toList()
        savedTabs.groups.value = groups
        restart()
    }

    /** A new process over what the last one saved. */
    private fun TestScope.restart() {
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                savedTabs = savedTabs,
                thumbnails = TabThumbnailStore(temporaryDirectory(), io = StandardTestDispatcher(testScheduler)),
            )
        runCurrent()
    }

    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    private fun saved(
        id: String,
        active: Boolean = false,
        group: String? = null,
    ) = SavedTab(id, "https://$id.example/", id, 0, active, null, null, 0, groupId = group)

    private val state get() = controller.tabs.value

    private fun ids(isPrivate: Boolean = false) = state.tabsOf(isPrivate).map { it.id }

    @Test
    fun aGroupIsSavedAndComesBackInTheNextProcess() =
        runTest {
            start(saved("one", active = true), saved("two"), saved("three"))
            val group = controller.groupTabs(listOf("one", "three"), " Work ", TabGroupColor.Teal)!!
            controller.toggleGroup(group)
            settle()

            restart()
            assertEquals(listOf("one", "three", "two"), ids())
            assertEquals(TabGroup(group, "Work", TabGroupColor.Teal, isCollapsed = true), state.findGroup(group))
            assertEquals(listOf(group, group, null), state.normalTabs.map { it.groupId })
            assertEquals("one", state.activeTabId)
        }

    @Test
    fun renamingRecoloringAndUngroupingAreSaved() =
        runTest {
            start(saved("one", active = true), saved("two"))
            val group = controller.groupTabs(listOf("one", "two"), "", TabGroupColor.Blue)!!
            assertTrue(controller.updateGroup(group, "Trip", TabGroupColor.Rose))
            settle()
            val stored = savedTabs.groups.value.single()
            assertEquals("Trip" to TabGroupColor.Rose, stored.name to stored.color)

            assertTrue(controller.ungroup(group))
            settle()
            assertTrue(savedTabs.groups.value.isEmpty())
            assertEquals(listOf("one", "two"), savedTabs.state.value.map { it.id })
            assertTrue(savedTabs.state.value.all { it.groupId == null })
        }

    @Test
    fun aTabOfAGroupThatIsGoneComesBackWithoutOne() =
        runTest {
            start(saved("one", active = true, group = "lost"), saved("two"))
            assertNull(state.find("one")!!.groupId)
            assertTrue(state.normalGroups.isEmpty())
        }

    @Test
    fun privateGroupsNeverReachTheDisk() =
        runTest {
            start(saved("one", active = true))
            val a = controller.openTab("https://secret.example/a", isPrivate = true)
            val b = controller.openTab("https://secret.example/b", isPrivate = true)
            settle()
            savedTabs.writes.clear()
            savedTabs.groupWrites.clear()

            val group = controller.groupTabs(listOf(a, b), "Secret", TabGroupColor.Rose)!!
            controller.updateGroup(group, "Secret too", TabGroupColor.Blue)
            controller.toggleGroup(group)
            controller.removeFromGroup(listOf(b))
            controller.addToGroup(listOf(b), group)
            controller.onBackground()
            settle()

            assertNotNull(state.findGroup(group))
            assertTrue("groups written: ${savedTabs.groupWrites}", savedTabs.groupWrites.flatten().isEmpty())
            assertTrue("tabs written: ${savedTabs.writes}", savedTabs.writes.flatten().all { it.id == "one" })

            controller.closeTabs(listOf(a, b))
            assertNull("gone with private browsing", state.findGroup(group))
            assertFalse(state.isPrivate)
        }

    @Test
    fun closingAllPrivateTabsEndsTheirGroups() =
        runTest {
            start()
            val tab = controller.openTab("https://secret.example/", isPrivate = true)
            controller.groupTabs(listOf(tab), "Secret", TabGroupColor.Rose)
            controller.closeAllPrivateTabs()
            assertTrue(state.privateGroups.isEmpty())
        }

    @Test
    fun aLinkFromAGroupedTabOpensInItsGroupAndNewTabDoesNot() =
        runTest {
            start(saved("one", active = true), saved("two"))
            val group = controller.groupTabs(listOf("one"), "Work", TabGroupColor.Teal)!!
            controller.openSession()
            engine.session.openInNewTab("https://link.example/")
            runCurrent()
            assertEquals(listOf(group, group, null), state.normalTabs.map { it.groupId })

            val blank = controller.openTab()
            assertNull(state.find(blank)!!.groupId)
            assertEquals(blank, state.normalTabs.last().id)
        }

    @Test
    fun suspendedTabsStayInTheirGroup() =
        runTest {
            start()
            val one = controller.openTab("https://one.example/")
            engine.session.finishLoading(title = "One")
            val group = controller.groupTabs(listOf(one), "Work", TabGroupColor.Teal)!!
            controller.openTab("https://two.example/")
            engine.session.finishLoading(title = "Two")
            settle()

            controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
            settle()
            assertEquals(group, state.find(one)!!.groupId)
            assertEquals(
                group,
                savedTabs.state.value
                    .single { it.id == one }
                    .groupId,
            )
            controller.selectTab(one)
            assertEquals(group, state.activeTab!!.groupId)
        }

    @Test
    fun closingManyTabsOpensNoneOfThemOnTheWay() =
        runTest {
            start(saved("one", active = true), saved("two"), saved("three"), saved("four"))
            controller.groupTabs(listOf("one", "two"), "Work", TabGroupColor.Teal)
            controller.openSession()
            val opened = engine.sessions.size
            controller.closeTabs(listOf("one", "two", "three", "gone"))
            assertEquals(listOf("four"), ids())
            assertEquals("four", state.activeTabId)
            assertTrue(state.normalGroups.isEmpty())
            assertTrue("only the one shown now opened", engine.sessions.size <= opened + 1)
            settle()
            assertEquals(listOf("four"), savedTabs.state.value.map { it.id })
        }

    @Test
    fun closingEveryTabLeavesANewTabPage() =
        runTest {
            start(saved("one", active = true), saved("two"))
            controller.closeTabs(ids())
            assertEquals(1, state.normalTabs.size)
            assertTrue(state.activeTab!!.isBlank)
        }
}
