package org.iloni.fetch.browser

import android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A preview that takes the place of the page its link is in, and Back from there. */
@RunWith(AndroidJUnit4::class)
class ReplacedPageTest {
    private val engine = FakeBrowserEngine()
    private val savedTabs = FakeSavedTabRepository()
    private val history = FakeHistoryRepository()
    private lateinit var controller: BrowserController

    private fun TestScope.start() {
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                savedTabs = savedTabs,
                history = history,
            )
        controller.onTierChanged(LayoutTier.Expanded)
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

    /** Previews a link in the page on screen and puts it in that page's place. */
    private fun TestScope.replace(name: String = "link"): FakeEngineSession {
        controller.peekAt("https://$name.example/")
        val session = engine.session
        session.finishLoading(title = name)
        assertEquals(state.activeTabId, controller.promotePeek(PeekPlace.ThisTab))
        runCurrent()
        return session
    }

    private val state get() = controller.tabs.value

    @Test
    fun itTakesThePagesPlaceInTheSameTab() =
        runTest {
            start()
            val (one, first) = open("one")
            val before = state.normalTabs.map { it.id }
            val session = replace()
            assertEquals("no tab more", before, state.normalTabs.map { it.id })
            assertEquals(one, state.activeTabId)
            assertSame("the very same page", session, controller.session.value)
            assertEquals(1, session.loadedUrls.size)
            assertEquals("https://link.example/", state.activeTab?.url)
            assertEquals("link", state.activeTab?.title)
            assertTrue(history.state.value.any { it.url == "https://link.example/" })
            assertTrue("silent and hidden", first.isShelved)
            assertFalse("but as it was, for Back", first.isClosed)

            session.loadUrl("https://link.example/further")
            session.finishLoading(title = "Further")
            assertEquals("the tab follows its page from then on", "Further", state.activeTab?.title)
        }

    @Test
    fun backReturnsToThePageAsItWas() =
        runTest {
            start()
            val (one, first) = open("one")
            first.loadUrl("https://one.example/list")
            first.finishLoading(title = "List")
            val session = replace()
            assertEquals(TabBack.ReturnToPage, state.backFromFirstPage)
            assertEquals(TabBack.ReturnToPage, controller.backFromFirstPage())
            runCurrent()
            assertSame(first, controller.session.value)
            assertEquals("nothing loads again", 2, first.loadedUrls.size)
            assertEquals(0, first.reloads)
            assertFalse(first.isShelved)
            assertTrue(session.isClosed)
            assertEquals(one, state.activeTabId)
            assertEquals("https://one.example/list", state.activeTab?.url)
            assertNull("nothing more before it but its own", state.backFromFirstPage)

            assertTrue(controller.goBack())
            first.finishLoading(title = "One again")
            assertEquals("the tab follows it as before", "One again", state.activeTab?.title)
        }

    @Test
    fun onePageAfterAnotherIsGoneBackThroughInTurn() =
        runTest {
            start()
            val (_, first) = open("one")
            val second = replace("two")
            replace("three")
            settle()
            assertTrue("only the last page before stays open", first.isClosed)
            assertFalse(second.isClosed)
            controller.backFromFirstPage()
            assertSame(second, controller.session.value)
            assertEquals(TabBack.ReturnToPage, controller.backFromFirstPage())
            runCurrent()
            assertEquals("https://one.example/", state.activeTab?.url)
            assertEquals(1, engine.session.snapshotRestores)
        }

    @Test
    fun backFromThereGoesOnToWhereTheTabCameFrom() =
        runTest {
            start()
            val (one, _) = open("one")
            controller.openTab("https://two.example/", parentId = one)
            engine.session.finishLoading(title = "two")
            replace()
            controller.backFromFirstPage()
            assertEquals(TabBack.ReturnToOpener, state.backFromFirstPage)
        }

    @Test
    fun shortOfMemoryThePageBeforeIsKeptAsAStateAndLoadsAgain() =
        runTest {
            start()
            val (_, first) = open("one")
            first.loadUrl("https://one.example/list")
            first.finishLoading(title = "List")
            replace()
            controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
            settle()
            assertTrue(first.isClosed)
            assertEquals(TabBack.ReturnToPage, controller.backFromFirstPage())
            runCurrent()
            val reopened = engine.session
            assertSame(reopened, controller.session.value)
            assertEquals(1, reopened.snapshotRestores)
            assertEquals("https://one.example/list", reopened.state.value.url)
            assertTrue("with its own history", reopened.state.value.canGoBack)
        }

    @Test
    fun suspendedTheTabHasBothInOneHistory() =
        runTest {
            start()
            for (isPrivate in listOf(false, true)) {
                val (one, first) = open("one", isPrivate)
                val session = replace()
                open("two", isPrivate)
                controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
                settle()
                assertTrue(first.isClosed && session.isClosed)
                assertFalse(state.find(one)!!.hasPageBefore)
                controller.selectTab(one)
                runCurrent()
                val reopened = engine.session
                assertEquals("https://link.example/", reopened.state.value.url)
                assertTrue(controller.goBack())
                assertEquals("https://one.example/", reopened.state.value.url)
            }
        }

    @Test
    fun aRestartKeepsBackToo() =
        runTest {
            start()
            val (one, _) = open("one")
            replace()
            settle()
            val saved =
                savedTabs.state.value
                    .single { it.id == one }
                    .sessionStateJson!!
            val restored = engine.createSession(isPrivate = false, desktopMode = false)
            assertTrue(restored.restoreState(saved))
            assertEquals("https://link.example/", restored.state.value.url)
            restored.goBack()
            assertEquals("https://one.example/", restored.state.value.url)
        }

    @Test
    fun aClosedTabComesBackWithThePageBefore() =
        runTest {
            start()
            val (one, first) = open("one")
            open("two")
            controller.selectTab(one)
            val session = replace()
            controller.closeTab(one)
            assertTrue(controller.reopenTab())
            assertSame(session, controller.session.value)
            controller.backFromFirstPage()
            assertSame(first, controller.session.value)

            replace()
            controller.closeTab(one)
            controller.endReopenOffer()
            settle()
            assertTrue(first.isClosed)
            assertTrue(controller.reopenTab())
            assertFalse(state.find(one)!!.hasPageBefore)
            assertTrue("in its own history by now", engine.session.state.value.canGoBack)
        }

    @Test
    fun closingAPrivateTabLeavesNothingOpen() =
        runTest {
            start()
            val (one, first) = open("secret", isPrivate = true)
            val visits = history.state.value
            val session = replace()
            assertTrue(session.isPrivate)
            assertEquals(visits, history.state.value)
            controller.closeTab(one)
            assertTrue(first.isClosed && session.isClosed)
            assertFalse(state.isPrivate)
        }

    @Test
    fun theTabKeepsItsGroupAndItsPane() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            val group = controller.groupTabs(listOf(one, two), "Both", TabGroupColor.entries.first())
            controller.openInSplit(two, SplitSlot.Second)
            val pair = state.split
            assertNotNull(pair)
            replace()
            assertEquals(pair, state.split)
            assertEquals(group, state.find(two)?.groupId)
            controller.backFromFirstPage()
            assertEquals(pair, state.split)
        }

    @Test
    fun aPageLeftBehindThatPlaysOrRecordsIsClosed() =
        runTest {
            start()
            val (_, first) = open("one")
            replace()
            first.updateMedia { it.copy(isActive = true) }
            settle()
            assertTrue(first.isClosed)
            assertEquals(TabBack.ReturnToPage, state.backFromFirstPage)
        }

    /** Puts a preview that has nothing to show yet in the place of the page on screen. */
    private fun TestScope.replaceBeforeItLoads() {
        engine.reportsLoads = false
        controller.peekAt("https://slow.example/")
        controller.promotePeek(PeekPlace.ThisTab)
        engine.reportsLoads = true
        runCurrent()
    }

    @Test
    fun untilTheNewPageIsThereTheTabIsSavedWithTheOneBefore() =
        runTest {
            start()
            val (one, _) = open("one")
            settle()
            replaceBeforeItLoads()
            settle()
            val saved = savedTabs.state.value.single { it.id == one }
            val restored = engine.createSession(isPrivate = false, desktopMode = false)
            assertTrue(restored.restoreState(checkNotNull(saved.sessionStateJson)))
            assertEquals("https://one.example/", restored.state.value.url)
        }

    @Test
    fun soIsATabClosedByThen() =
        runTest {
            start()
            open("two")
            val (one, _) = open("one")
            replaceBeforeItLoads()
            controller.closeTab(one)
            controller.endReopenOffer()
            settle()
            assertTrue(controller.reopenTab(show = true))
            runCurrent()
            assertEquals(
                "https://one.example/",
                controller.session.value
                    ?.state
                    ?.value
                    ?.url,
            )
        }

    @Test
    fun aPageGoneBackToIsInHistoryAsItIsThen() =
        runTest {
            start()
            val (_, first) = open("one")
            replace()
            controller.backFromFirstPage()
            first.finishLoading(title = "Another title")
            settle()
            assertEquals("Another title", history.titleOf("https://one.example/"))

            replace()
            first.loadUrl("https://one.example/late")
            first.finishLoading(title = "Late")
            settle()
            assertNull("nobody has seen it yet", history.titleOf("https://one.example/late"))
            controller.backFromFirstPage()
            settle()
            assertEquals("Late", history.titleOf("https://one.example/late"))
        }

    private fun FakeHistoryRepository.titleOf(url: String) = state.value.firstOrNull { it.url == url }?.title
}
