package org.iloni.fetch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.LayoutTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Windows that their page uses again while they are open, and which of those come to the front. */
@RunWith(AndroidJUnit4::class)
class ReusedWindowTest {
    private val engine = FakeBrowserEngine()
    private lateinit var controller: BrowserController

    private class Opened(
        val id: String,
        val session: FakeEngineSession,
    )

    private val state get() = controller.tabs.value

    /** With a screen that has nothing over the page. */
    private fun TestScope.start() {
        val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        controller = testBrowserController(engine, scope, uptime = { testScheduler.currentTime })
        scope.launch { controller.windowCalls.collect(controller::showCalledWindow) }
        runCurrent()
    }

    private fun open(
        name: String,
        isPrivate: Boolean = false,
    ): Opened {
        val id = controller.openTab("https://$name.example/", isPrivate = isPrivate)
        return Opened(id, engine.session.also { it.finishLoading(title = name) })
    }

    /** The window that the page in [opener] opened at a tap long ago. The user is back at that page. */
    private fun TestScope.windowOf(opener: Opened): Opened {
        opener.session.emit(EngineEvent.PageInput(isTap = true))
        val window = FakeEngineSession(isPrivate = opener.session.isPrivate)
        opener.session.openInNewTab("https://accounts.example/", window = window)
        runCurrent()
        window.finishLoading(title = "Sign in")
        val id = checkNotNull(state.activeTabId)
        advanceTimeBy(60_000)
        controller.selectTab(opener.id)
        return Opened(id, window)
    }

    private fun TestScope.tap(tab: Opened) {
        tab.session.emit(EngineEvent.PageInput(isTap = true))
        runCurrent()
    }

    private fun TestScope.call(
        window: Opened,
        sentFrom: String? = null,
    ) {
        window.session.emit(EngineEvent.WindowCalled(sentFrom))
        runCurrent()
    }

    @Test
    fun aWindowItsPageCallsAfterATapComesUp() =
        runTest {
            start()
            for (isPrivate in listOf(false, true)) {
                val opener = open("news", isPrivate)
                val window = windowOf(opener)
                tap(opener)
                advanceTimeBy(1_000)
                call(window)
                assertEquals(window.id, state.activeTabId)

                window.session.requestClose()
                runCurrent()
                assertEquals("and leads back as before", opener.id, state.activeTabId)
            }
        }

    /** The engine has seen the user's touch then, also one that was no finger's. */
    @Test
    fun aWindowItsPageSendsOnComesUp() =
        runTest {
            start()
            val opener = open("news")
            val window = windowOf(opener)
            call(window, sentFrom = "https://news.example/#part")
            assertEquals(window.id, state.activeTabId)
        }

    @Test
    fun aCallWithoutAFreshTapOnThePageDoesNothing() =
        runTest {
            start()
            val opener = open("news")
            val window = windowOf(opener)
            call(window)
            assertEquals("no tap", opener.id, state.activeTabId)

            val second = windowOf(opener)
            tap(opener)
            advanceTimeBy(2_001)
            call(second)
            assertEquals("a tap a while ago", opener.id, state.activeTabId)

            tap(opener)
            val other = open("other")
            controller.selectTab(opener.id)
            call(second)
            assertEquals("a tap before the page was last shown", opener.id, state.activeTabId)
            controller.closeTabs(listOf(other.id))
            tap(opener)
            call(second)
            assertEquals("none of that counts against it", second.id, state.activeTabId)
        }

    @Test
    fun noPageCallsAWindowUpOverAnotherTab() =
        runTest {
            start()
            val opener = open("news")
            val window = windowOf(opener)
            tap(opener)
            val other = open("other")
            for (sentFrom in listOf(null, "https://news.example/")) {
                tap(other)
                call(window, sentFrom)
                assertEquals(other.id, state.activeTabId)
            }
        }

    @Test
    fun aPrivatePageCallsNothingUpOverARegularTab() =
        runTest {
            start()
            val regular = open("regular")
            val opener = open("news", isPrivate = true)
            val window = windowOf(opener)
            tap(opener)
            controller.switchPrivateMode(false)
            call(window, sentFrom = "https://news.example/")
            assertEquals(regular.id, state.activeTabId)
        }

    /** The engine reports it just as if the page had asked. */
    @Test
    fun aWindowThatCallsItselfStaysWhereItIs() =
        runTest {
            start()
            val opener = open("news")
            val window = windowOf(opener)
            call(window)
            tap(opener)
            call(window)
            assertEquals(opener.id, state.activeTabId)
            call(window, sentFrom = "https://accounts.example/")
            assertEquals("sent on by itself", opener.id, state.activeTabId)

            call(window, sentFrom = "https://news.example/")
            assertEquals("its page may still", window.id, state.activeTabId)
        }

    /** What the user does in the window, or elsewhere, says nothing of who calls it. */
    @Test
    fun aWindowThatCallsItselfIsKnownByItsOwnPage() =
        runTest {
            start()
            val opener = open("news")
            val window = windowOf(opener)
            controller.selectTab(window.id)
            tap(window)
            controller.selectTab(opener.id)
            call(window)
            tap(opener)
            call(window)
            assertEquals(opener.id, state.activeTabId)
        }

    /** The page may call its window after a key as well. That is not taken for a tap, nor for the window's own doing. */
    @Test
    fun aKeyCountsAgainstNobody() =
        runTest {
            start()
            val opener = open("news")
            val window = windowOf(opener)
            opener.session.emit(EngineEvent.PageInput(isTap = false))
            call(window)
            assertEquals(opener.id, state.activeTabId)
            tap(opener)
            call(window)
            assertEquals(window.id, state.activeTabId)
        }

    /** The engine goes by the address that the page came with. */
    @Test
    fun aPageThatChangedItsOwnAddressStillCallsItsWindow() =
        runTest {
            start()
            val opener = open("news")
            val window = windowOf(opener)
            call(window, sentFrom = "https://news.example/before")
            assertEquals(window.id, state.activeTabId)

            controller.selectTab(opener.id)
            window.session.sendTo("https://news.example/window")
            call(window, sentFrom = "https://news.example/window")
            assertEquals("a window of the same site, sent on by itself", opener.id, state.activeTabId)
        }

    @Test
    fun onlyAWindowOfThatPageComesUp() =
        runTest {
            start()
            val opener = open("news")
            val window = windowOf(opener)
            val stranger = open("stranger")
            controller.selectTab(window.id)
            controller.submit("typed.example", "https://search.example/?q=%s")
            controller.selectTab(opener.id)
            for (tab in listOf(window, stranger)) {
                tap(opener)
                call(tab, sentFrom = "https://news.example/")
                assertEquals(opener.id, state.activeTabId)
            }
        }

    @Test
    fun aWindowDoesNotCallItsPageUp() =
        runTest {
            start()
            val opener = open("news")
            val window = windowOf(opener)
            controller.selectTab(window.id)
            tap(window)
            call(opener, sentFrom = "https://accounts.example/")
            assertEquals(window.id, state.activeTabId)
        }

    @Test
    fun aPageThatTookTheOpenersPlaceDoesNotCallItsWindow() =
        runTest {
            start()
            val opener = open("news")
            val window = windowOf(opener)
            controller.peekAt("https://news.example/")
            val kept = Opened(opener.id, engine.session.also { it.finishLoading(title = "Kept") })
            controller.promotePeek(PeekPlace.ThisTab)
            tap(kept)
            call(window, sentFrom = "https://news.example/")
            assertEquals(opener.id, state.activeTabId)
        }

    @Test
    fun aWindowInTheOtherPaneIsFocusedThere() =
        runTest {
            start()
            controller.onTierChanged(LayoutTier.Expanded)
            val opener = open("news")
            val window = windowOf(opener)
            controller.openInSplit(window.id, SplitSide.Right)
            controller.selectTab(opener.id)
            val split = state.split
            assertNotNull(split)
            tap(opener)
            call(window)
            assertEquals(window.id, state.activeTabId)
            assertEquals(split, state.split)
        }
}
