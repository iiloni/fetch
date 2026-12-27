package org.iloni.fetch.browser

import android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A page's icon on the home screen is tapped (spec: Pages on the home screen). */
@RunWith(AndroidJUnit4::class)
class ShowPageTest {
    private val engine = FakeBrowserEngine()
    private val savedTabs = FakeSavedTabRepository()
    private lateinit var controller: BrowserController

    private val state get() = controller.tabs.value

    /** With [settled] false, the saved tabs are still being read. */
    private fun TestScope.start(settled: Boolean = true) {
        controller =
            testBrowserController(
                engine = engine,
                scope =
                    if (settled) {
                        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
                    } else {
                        backgroundScope
                    },
                savedTabs = savedTabs,
                thumbnails = TabThumbnailStore(temporaryDirectory(), io = StandardTestDispatcher(testScheduler)),
            )
        if (settled) runCurrent()
    }

    private fun open(
        url: String,
        isPrivate: Boolean = false,
    ): String = controller.openTab(url, isPrivate = isPrivate).also { engine.session.finishLoading(title = url) }

    private fun saved(
        id: String,
        isActive: Boolean = false,
        url: String = "https://$id.example/",
    ) = SavedTab(id, url, id, 0, isActive, null, null, 0)

    @Test
    fun theTabWithThePageComesUpAsItWas() =
        runTest {
            start()
            val page = open(PAGE)
            val session = engine.session
            open(OTHER)
            val count = state.normalTabs.size

            controller.showPage(PAGE)
            assertEquals(page, state.activeTabId)
            assertEquals(count, state.normalTabs.size)
            assertEquals("not loaded again", listOf(PAGE), session.loadedUrls)
        }

    @Test
    fun withoutOneThePageOpensAsALinkFromAnAppDoes() =
        runTest {
            start()
            for (near in listOf("$PAGE/", "$PAGE?a=1", "http://example.com/article")) open(near)
            controller.showPage(PAGE)
            assertEquals(PAGE, state.activeTab!!.url)
            assertTrue(state.activeTab!!.openedByApp)
        }

    @Test
    fun aPartOfThePageIsThePage() =
        runTest {
            start()
            val page = open("$PAGE#one")
            open(OTHER)
            controller.showPage("$PAGE#two")
            assertEquals(page, state.activeTabId)
        }

    @Test
    fun ofSeveralTheOneUsedLastComesUp() =
        runTest {
            start()
            val first = open(PAGE)
            open(PAGE)
            controller.selectTab(first)
            open(OTHER)
            controller.showPage(PAGE)
            assertEquals(first, state.activeTabId)
        }

    @Test
    fun aPrivateTabIsNeitherShownNorCounted() =
        runTest {
            start()
            open(PAGE, isPrivate = true)
            controller.showPage(PAGE)
            assertFalse(state.isPrivate)
            assertEquals(PAGE, state.activeTab!!.url)
            assertEquals(1, state.privateTabs.size)
        }

    @Test
    fun fromPrivateBrowsingTheRegularTabComesUp() =
        runTest {
            start()
            val page = open(PAGE)
            open(PAGE, isPrivate = true)
            controller.showPage(PAGE)
            assertFalse(state.isPrivate)
            assertEquals(page, state.activeTabId)
        }

    @Test
    fun aSuspendedTabCounts() =
        runTest {
            start()
            val page = open(PAGE)
            val session = engine.session
            open(OTHER)
            controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
            runCurrent()
            assertTrue(session.isClosed)
            controller.showPage(PAGE)
            assertEquals(page, state.activeTabId)
        }

    @Test
    fun aTabInASplitViewOrAFoldedGroupComesUpInIt() =
        runTest {
            start()
            val page = open(PAGE)
            val beside = open(OTHER)
            controller.openInSplit(page, SplitSlot.First)
            val split = state.split!!
            open("https://third.example/")
            controller.showPage(PAGE)
            assertEquals(split, state.split)
            assertEquals(page, state.activeTabId)

            controller.groupTabs(listOf(page, beside), "Pair", TabGroupColor.Blue)
            val group = state.find(page)!!.groupId
            open("https://fourth.example/")
            controller.showPage(PAGE)
            assertEquals(page, state.activeTabId)
            assertEquals(group, state.find(page)!!.groupId)
        }

    @Test
    fun aPreviewOverThePageGoes() =
        runTest {
            start()
            open(PAGE)
            controller.peekAt(OTHER)
            controller.showPage(PAGE)
            assertNull(controller.peek.value)
        }

    @Test
    fun atLaunchItWaitsForTheSavedTabs() =
        runTest {
            savedTabs.state.value = listOf(saved("page"), saved("last", isActive = true))
            start(settled = false)
            controller.showPage("https://page.example/")
            assertTrue(state.normalTabs.isEmpty())
            runCurrent()

            assertEquals("page", state.activeTabId)
            assertEquals(2, state.normalTabs.size)
            assertEquals("the tab open last time stays closed", 1, engine.sessions.size)
        }

    @Test
    fun atLaunchWithoutItsTabThePageOpens() =
        runTest {
            savedTabs.state.value = listOf(saved("last", isActive = true))
            start(settled = false)
            controller.showPage(PAGE)
            runCurrent()

            assertEquals(PAGE, state.activeTab!!.url)
            assertEquals(2, state.normalTabs.size)
            assertEquals(1, engine.sessions.size)
        }

    @Test
    fun aLinkThatComesAfterItAtLaunchIsWhatShows() =
        runTest {
            savedTabs.state.value = listOf(saved("page"), saved("last", isActive = true))
            start(settled = false)
            controller.showPage("https://page.example/")
            val link = controller.openFromApp(OTHER)
            runCurrent()
            assertEquals(link, state.activeTabId)
        }

    @Test
    fun ofSeveralSavedTheOneOpenLastTimeComesUp() =
        runTest {
            savedTabs.state.value =
                listOf(saved("one", url = PAGE), saved("two", isActive = true, url = PAGE), saved("three", url = PAGE))
            start(settled = false)
            controller.showPage(PAGE)
            runCurrent()
            assertEquals("two", state.activeTabId)
        }

    @Test
    fun onlyAWebPageIsShown() =
        runTest {
            start()
            val before = state
            for (url in listOf("javascript:alert(1)", "file:///data/x", "about:config")) controller.showPage(url)
            assertEquals(before, state)
            assertNotEquals(PAGE, state.activeTab?.url)
        }

    private companion object {
        const val PAGE = "https://example.com/article"
        const val OTHER = "https://other.example/"
    }
}
