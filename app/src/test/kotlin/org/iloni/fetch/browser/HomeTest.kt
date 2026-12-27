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
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Home: the new tab page in the tab that is showing, whose page is a step back (spec: New tab page). */
@RunWith(AndroidJUnit4::class)
class HomeTest {
    private val engine = FakeBrowserEngine()
    private val savedTabs = FakeSavedTabRepository()
    private lateinit var controller: BrowserController

    /** A process of its own, over what the last one saved. */
    private fun TestScope.start() {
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

    private fun open(
        name: String,
        isPrivate: Boolean = false,
    ): Pair<String, FakeEngineSession> {
        val id = controller.openTab("https://$name.example/", isPrivate = isPrivate)
        return id to engine.session.also { it.finishLoading(title = name) }
    }

    private val state get() = controller.tabs.value

    private fun ids(isPrivate: Boolean = false) = state.tabsOf(isPrivate).map { it.id }

    @Test
    fun theTabGoesToItsNewTabPageAndBackAndForwardAgain() =
        runTest {
            for (isPrivate in listOf(false, true)) {
                start()
                val (one, session) = open("one", isPrivate)
                val before = ids(isPrivate)
                controller.goHome()
                assertEquals("no tab more or less", before, ids(isPrivate))
                assertEquals(one, state.activeTabId)
                assertEquals(isPrivate, state.isPrivate)
                assertTrue(state.activeTab!!.isBlank)
                assertEquals("", state.activeTab!!.title)

                assertTrue(controller.goBack())
                session.finishLoading(title = "one")
                assertEquals("https://one.example/", state.activeTab!!.url)
                controller.goForward()
                assertTrue(state.activeTab!!.isBlank)
            }
        }

    @Test
    fun askedForTwiceItIsOneStepBack() =
        runTest {
            start()
            open("one")
            repeat(2) { controller.goHome() }
            controller.goBack()
            assertEquals("https://one.example/", state.activeTab!!.url)
        }

    @Test
    fun aTabWithAPageBehindItIsNoUnusedNewTab() =
        runTest {
            start()
            val (one, _) = open("one")
            controller.goHome()
            assertNotEquals(one, controller.openNewTabPage())
        }

    @Test
    fun leavingAPageThatNeverCameLeavesAnUnusedNewTab() =
        runTest {
            start()
            val one = controller.openTab("https://slow.example/")
            engine.session.awaitPage("https://slow.example/")
            controller.goHome()
            assertTrue(state.activeTab!!.isBlank)
            assertFalse(engine.session.state.value.isLoading)
            assertFalse(controller.goBack())
            assertEquals(one, controller.openNewTabPage())
        }

    @Test
    fun itStaysInItsGroupAndItsPane() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            controller.groupTabs(listOf(one, two), "Pair", TabGroupColor.entries.first())
            val group = state.find(two)!!.groupId
            controller.openInSplit(one, SplitSlot.First)
            controller.selectTab(two)
            val split = state.split
            controller.goHome()
            assertTrue(state.find(two)!!.isBlank)
            assertEquals("https://one.example/", state.find(one)!!.url)
            assertEquals(group, state.find(two)!!.groupId)
            assertEquals(split, state.split)
        }

    @Test
    fun itsHistoryIsSavedAndComesBackInANewProcess() =
        runTest {
            start()
            val (one, _) = open("one")
            controller.goHome()
            settle()
            start()
            assertEquals(one, state.activeTabId)
            assertTrue(state.activeTab!!.isBlank)
            assertTrue(controller.goBack())
            assertEquals("https://one.example/", state.activeTab!!.url)
        }

    @Test
    fun itsHistoryOutlivesSuspending() =
        runTest {
            for (isPrivate in listOf(false, true)) {
                start()
                val (one, session) = open("one", isPrivate)
                controller.goHome()
                open("two", isPrivate)
                controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
                settle()
                assertTrue(session.isClosed)
                controller.selectTab(one)
                assertTrue(state.activeTab!!.isBlank)
                assertTrue(controller.goBack())
                assertEquals("https://one.example/", state.activeTab!!.url)
            }
        }

    @Test
    fun closedItCanBeReopenedWithItsHistory() =
        runTest {
            start()
            open("other")
            val (one, _) = open("one")
            controller.goHome()
            controller.closeTab(one)
            assertTrue(controller.reopenTab(show = true))
            assertEquals(one, state.activeTabId)
            assertTrue(controller.goBack())
            assertEquals("https://one.example/", state.activeTab!!.url)
        }
}
