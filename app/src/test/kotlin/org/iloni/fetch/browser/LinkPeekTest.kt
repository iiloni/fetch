package org.iloni.fetch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.PageLink
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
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

/** Links held in a page, and looks at where they lead that leave no trace until they are kept. */
@RunWith(AndroidJUnit4::class)
class LinkPeekTest {
    private val engine = FakeBrowserEngine()
    private val history = FakeHistoryRepository()
    private lateinit var controller: BrowserController

    private fun TestScope.start() {
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                history = history,
            )
        controller.onTierChanged(LayoutTier.Expanded)
        runCurrent()
    }

    private fun open(
        name: String,
        isPrivate: Boolean = false,
    ): Pair<String, FakeEngineSession> {
        val id = controller.openTab("https://$name.example/", isPrivate = isPrivate)
        return id to engine.session.also { it.finishLoading(title = name) }
    }

    private fun peek(url: String = LINK): FakeEngineSession {
        controller.peekAt(url)
        return engine.session
    }

    private val state get() = controller.tabs.value

    @Test
    fun aLinkHeldInTheActiveTabWaitsForTheScreen() =
        runTest {
            start()
            val (one, first) = open("one")
            open("two").second.longPressLink(PageLink(LINK, "Two's"))
            assertEquals(
                "Two's",
                controller.linkMenu.value
                    ?.hold
                    ?.link
                    ?.text,
            )

            controller.selectTab(one)
            assertNull("it went with its page", controller.linkMenu.value)
            first.longPressLink(PageLink(LINK))
            controller.dismissLinkMenu()
            assertNull(controller.linkMenu.value)
        }

    @Test
    fun aLinkHeldInABackgroundTabOffersNothing() =
        runTest {
            start()
            val (_, first) = open("one")
            open("two")
            first.longPressLink(PageLink(LINK))
            assertNull(controller.linkMenu.value)
        }

    @Test
    fun aPeekIsNoTabAndNoVisit() =
        runTest {
            start()
            val (one, first) = open("one")
            val tabs = state
            val visits = history.state.value
            val session = peek()
            session.finishLoading(title = "Peeked")
            runCurrent()

            assertSame(session, controller.peek.value?.session)
            assertEquals(listOf(LINK), session.loadedUrls)
            assertEquals(tabs, state)
            assertSame(first, controller.session.value)
            assertEquals(visits, history.state.value)
            assertEquals(one, controller.peek.value?.sourceTabId)

            controller.closePeek()
            assertNull(controller.peek.value)
            assertTrue(session.isClosed)
            assertFalse(first.isClosed)
        }

    @Test
    fun promotingKeepsThePageAsItIsInATabOfItsOwn() =
        runTest {
            start()
            val (one, first) = open("one")
            val session = peek()
            session.loadUrl("https://link.example/further")
            session.finishLoading(title = "Further")

            val id = controller.promotePeek()!!
            runCurrent()
            assertNull(controller.peek.value)
            assertEquals(id, state.activeTabId)
            assertSame("the very same page", session, controller.session.value)
            assertEquals(2, session.loadedUrls.size)
            assertEquals(0, session.reloads)
            assertFalse(session.isClosed)
            assertFalse(first.isClosed)
            val tab = state.find(id)!!
            assertEquals("https://link.example/further", tab.url)
            assertEquals("Further", tab.title)
            assertEquals("back returns to the page it came from", one, tab.parentId)
            assertTrue(history.state.value.any { it.url == "https://link.example/further" })

            session.loadUrl("https://link.example/last")
            session.finishLoading(title = "Last")
            assertEquals("the tab follows its page from then on", "Last", state.find(id)?.title)
        }

    @Test
    fun promotingBesideOpensTheSplitAndLeavesTheFocus() =
        runTest {
            start()
            val (one, first) = open("one")
            val session = peek()
            val id = controller.promotePeek(beside = true)!!
            assertEquals(SplitPair(one, id), state.split)
            assertSame(first, controller.session.value)
            assertSame(session, controller.pairedSession.value)
        }

    @Test
    fun promotingBesideWithoutRoomForTwoOpensTheTab() =
        runTest {
            start()
            open("one")
            val session = peek()
            controller.onTierChanged(LayoutTier.Compact)
            assertSame("a fold keeps the peek", session, controller.peek.value?.session)
            val id = controller.promotePeek(beside = true)
            assertEquals(id, state.activeTabId)
            assertNull(state.split)
            assertSame(session, controller.session.value)
        }

    @Test
    fun aPrivateTabsPeekIsPrivateAndGoesWithIt() =
        runTest {
            start()
            open("one", isPrivate = true)
            val session = peek()
            session.finishLoading(title = "Secret")
            assertTrue(session.isPrivate)
            assertTrue(controller.peek.value!!.isPrivate)
            val visits = history.state.value

            val id = controller.promotePeek()!!
            runCurrent()
            assertTrue(state.find(id)!!.isPrivate)
            assertEquals(visits, history.state.value)

            val next = peek("https://other.example/")
            controller.closeAllPrivateTabs()
            assertNull(controller.peek.value)
            assertTrue(next.isClosed)
        }

    @Test
    fun aPeekClosesWithItsTabOrWhenAnotherShows() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            val session = peek()
            controller.closeTab(two)
            assertTrue(session.isClosed)
            assertEquals(one, state.activeTabId)

            val next = peek()
            controller.openTab("https://app.example/")
            assertTrue(next.isClosed)
            assertNull(controller.peek.value)
        }

    @Test
    fun aNewPeekReplacesTheLastOne() =
        runTest {
            start()
            open("one")
            val first = peek()
            val second = peek("https://other.example/")
            assertTrue(first.isClosed)
            assertSame(second, controller.peek.value?.session)
        }

    @Test
    fun linksInsideAPeekStayInIt() =
        runTest {
            start()
            open("one")
            val tabs = state.normalTabs.size
            val session = peek()
            session.openInNewTab("https://popup.example/")
            assertEquals("https://popup.example/", session.loadedUrls.last())
            session.longPressLink(PageLink(LINK))
            assertNull(controller.linkMenu.value)
            assertEquals(tabs, state.normalTabs.size)
        }

    @Test
    fun onlyTheWebIsPreviewed() =
        runTest {
            start()
            open("one")
            val sessions = engine.sessions.size
            for (url in listOf(
                "mailto:someone@example.com",
                "javascript:alert(1)",
                "file:///sdcard/a",
                "about:config",
            )) {
                controller.peekAt(url)
                assertNull(url, controller.peek.value)
                controller.openLinkInNewTab(url)
            }
            assertEquals(sessions, engine.sessions.size)
        }

    @Test
    fun aLinkOpensInTheBackgroundAfterItsTab() =
        runTest {
            start()
            val (one, _) = open("one")
            open("two")
            controller.selectTab(one)
            controller.openLinkInNewTab(LINK)
            assertEquals(one, state.activeTabId)
            val at = state.normalTabs.indexOfFirst { it.id == one }
            assertEquals(LINK, state.normalTabs[at + 1].url)
            assertNotNull(state.normalTabs[at + 1].parentId)
        }

    private companion object {
        const val LINK = "https://link.example/"
    }
}
