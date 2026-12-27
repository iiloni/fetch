package org.iloni.fetch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Pinned tabs through the browser: saved, restored, reopened, and private ones never written. */
@RunWith(AndroidJUnit4::class)
class PinnedTabControllerTest {
    private val engine = FakeBrowserEngine()
    private val savedTabs = FakeSavedTabRepository()
    private lateinit var controller: BrowserController

    private fun TestScope.start(vararg saved: SavedTab) {
        savedTabs.state.value = saved.toList()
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
    ) = SavedTab(id, "https://$id.example/", id, 0, active, null, null, 0)

    private val state get() = controller.tabs.value

    private fun order(isPrivate: Boolean = false) = state.tabsOf(isPrivate).map { it.id to it.isPinned }

    @Test
    fun pinnedTabsComeBackInTheNextProcess() =
        runTest {
            start(saved("one"), saved("two"), saved("three", active = true))
            assertTrue(controller.pinTabs(listOf("three", "two")))
            val pinned = listOf("two" to true, "three" to true, "one" to false)
            assertEquals(pinned, order())
            assertEquals("the page on screen stays", "three", state.activeTabId)
            settle()

            restart()
            assertEquals(pinned, order())
            assertEquals("three", state.activeTabId)

            assertTrue(controller.unpinTabs(listOf("two")))
            settle()
            restart()
            assertEquals(listOf("three" to true, "two" to false, "one" to false), order())
        }

    @Test
    fun aPinnedTabThatWasClosedIsReopenedPinnedInItsPlace() =
        runTest {
            start(saved("one"), saved("two"), saved("three", active = true))
            controller.pinTabs(listOf("one", "two"))
            val before = order()
            controller.closeTab("one")
            assertEquals(before.drop(1), order())
            assertTrue(controller.reopenTab())
            assertEquals(before, order())
        }

    @Test
    fun aLinkFromAPinnedTabIsNotPinnedAndGoesAfterThem() =
        runTest {
            start(saved("one", active = true), saved("two"), saved("three"))
            controller.pinTabs(listOf("one", "two"))
            controller.openSession()
            engine.session.openInNewTab("https://link.example/")
            runCurrent()
            assertEquals(listOf(true, true, false, false), order().map { it.second })
            assertEquals("https://link.example/", state.normalTabs[2].url)
        }

    @Test
    fun aTabPinnedAfterALinkOpenedItNoLongerGoesBackToThatPage() =
        runTest {
            start(saved("one", active = true))
            controller.openSession()
            engine.session.openInNewTab("https://link.example/")
            runCurrent()
            assertEquals(TabBack.ReturnToOpener, state.backFromFirstPage)
            controller.pinTabs(listOf(state.activeTabId!!))
            assertNull(state.backFromFirstPage)
        }

    @Test
    fun aPinnedTabStaysTheUsersOwnOnceItsOpenerIsReopened() =
        runTest {
            start(saved("one", active = true))
            controller.openSession()
            engine.session.openInNewTab("https://link.example/")
            runCurrent()
            val link = state.activeTabId!!
            controller.closeTab("one")
            controller.pinTabs(listOf(link))
            assertTrue(controller.reopenTab())
            controller.selectTab(link)
            assertNull(controller.backFromFirstPage())
            assertEquals(listOf(link to true, "one" to false), order())
        }

    @Test
    fun aNewTabPageThatWasPinnedStaysAsTheLastTabIsReopened() =
        runTest {
            start(saved("one", active = true))
            controller.closeTab("one")
            val blank = state.normalTabs.single().id
            controller.pinTabs(listOf(blank))
            assertTrue(controller.reopenTab())
            assertEquals(listOf(blank to true, "one" to false), order())
        }

    @Test
    fun privatePinnedTabsAreNeverWrittenAndCloseWithTheRest() =
        runTest {
            start(saved("one", active = true))
            settle()
            val a = controller.openTab("https://secret.example/a", isPrivate = true)
            val b = controller.openTab("https://secret.example/b", isPrivate = true)
            savedTabs.writes.clear()
            controller.pinTabs(listOf(b))
            assertEquals(listOf(b to true, a to false), order(isPrivate = true))
            controller.onBackground()
            settle()
            assertTrue("written: ${savedTabs.writes}", savedTabs.writes.flatten().all { it.id == "one" })

            controller.closeAllPrivateTabs()
            assertTrue(state.privateTabs.isEmpty())
        }
}
