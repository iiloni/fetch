package org.iloni.fetch.browser

import android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
import android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.engine.ExternalLink
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.LayoutTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Windows that pages open, as sign-ins do: how they close themselves, and what they need of their page meanwhile. */
@RunWith(AndroidJUnit4::class)
class PagesWindowTest {
    private val engine = FakeBrowserEngine()
    private lateinit var controller: BrowserController

    private fun TestScope.start() {
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                thumbnails = TabThumbnailStore(temporaryDirectory(), io = StandardTestDispatcher(testScheduler)),
            )
        runCurrent()
    }

    private fun TestScope.trim(level: Int) {
        controller.onTrimMemory(level)
        advanceTimeBy(10_000)
        runCurrent()
    }

    private val state get() = controller.tabs.value

    private class Opened(
        val id: String,
        val session: FakeEngineSession,
    )

    /** A tab of the user's own, shown and loaded. */
    private fun open(
        name: String,
        isPrivate: Boolean = false,
    ): Opened {
        val id = controller.openTab("https://$name.example/", isPrivate = isPrivate)
        return Opened(id, engine.session.also { it.finishLoading(title = name) })
    }

    /** The window that the page in [opener] opens. */
    private fun TestScope.windowOf(opener: Opened): Opened {
        val before = (state.normalTabs + state.privateTabs).map { it.id }
        val window = FakeEngineSession(isPrivate = opener.session.isPrivate)
        opener.session.openInNewTab("https://accounts.example/", window = window)
        runCurrent()
        window.finishLoading(title = "Sign in")
        return Opened((state.normalTabs + state.privateTabs).single { it.id !in before }.id, window)
    }

    private fun TestScope.closeItself(tab: Opened) {
        tab.session.requestClose()
        runCurrent()
    }

    @Test
    fun aWindowThatClosesItselfReturnsToItsPage() =
        runTest {
            start()
            for (isPrivate in listOf(false, true)) {
                val opener = open("claude", isPrivate)
                open("last", isPrivate)
                controller.selectTab(opener.id)
                val window = windowOf(opener)
                assertEquals(window.id, state.activeTabId)

                closeItself(window)
                assertNull(state.find(window.id))
                assertTrue(window.session.isClosed)
                assertEquals(opener.id, state.activeTabId)
                assertSame("live, as it was", opener.session, controller.session.value)
                assertEquals(isPrivate, state.isPrivate)
                assertNull("not closed by the user", controller.reopenable.value)
                assertNull(controller.reopenOffer.value)
            }
        }

    @Test
    fun aWindowTheUserPinnedStays() =
        runTest {
            start()
            val opener = open("claude")
            val window = windowOf(opener)
            controller.pinTabs(listOf(window.id))

            closeItself(window)
            assertEquals(window.id, state.activeTabId)
            assertFalse(window.session.isClosed)
            trim(TRIM_MEMORY_BACKGROUND)
            assertFalse("its page may still be in touch with it", opener.session.isClosed)
        }

    @Test
    fun aUserWhoHasMovedOnStaysWhereTheyAre() =
        runTest {
            start()
            val opener = open("claude")
            val window = windowOf(opener)
            val other = open("other")

            closeItself(window)
            assertNull(state.find(window.id))
            assertEquals(other.id, state.activeTabId)
            assertSame(other.session, controller.session.value)
        }

    @Test
    fun aPrivateWindowOutOfSightBringsNoPrivateTabUp() =
        runTest {
            start()
            val opener = open("claude", isPrivate = true)
            val window = windowOf(opener)
            controller.switchPrivateMode(false)
            val shown = state.activeTabId

            closeItself(window)
            assertFalse(state.isPrivate)
            assertEquals(shown, state.activeTabId)
            assertEquals("for when they are back", opener.id, state.activePrivateTabId)
        }

    @Test
    fun aWindowWhosePageHasClosedLeavesItsNeighbor() =
        runTest {
            start()
            val first = open("first")
            val opener = open("claude")
            val window = windowOf(opener)
            controller.closeTabs(listOf(opener.id))

            closeItself(window)
            assertNull(state.find(window.id))
            assertEquals(first.id, state.activeTabId)
        }

    @Test
    fun theLastTabLeavesANewTabPage() =
        runTest {
            start()
            val opener = open("claude")
            val window = windowOf(opener)
            controller.closeTabs(state.normalTabs.map { it.id } - window.id)

            closeItself(window)
            assertTrue(state.normalTabs.single().isBlank)
        }

    @Test
    fun aWindowInSplitViewEndsIt() =
        runTest {
            start()
            controller.onTierChanged(LayoutTier.Expanded)
            val opener = open("claude")
            val other = open("other")
            for (focused in listOf(true, false)) {
                controller.selectTab(opener.id)
                val window = windowOf(opener)
                controller.openInSplit(other.id, SplitSlot.Second)
                assertNotNull(state.split)
                controller.selectTab(if (focused) window.id else other.id)

                closeItself(window)
                assertNull(state.split)
                assertEquals(if (focused) opener.id else other.id, state.activeTabId)
            }
        }

    @Test
    fun aWindowLeavesItsPagesGroup() =
        runTest {
            start()
            val opener = open("claude")
            val group = controller.groupTabs(listOf(opener.id), "Work", TabGroupColor.entries.first())
            val window = windowOf(opener)
            assertEquals(group, state.find(window.id)?.groupId)

            closeItself(window)
            assertEquals(opener.id, state.activeTabId)
            assertEquals(listOf(opener.id), state.normalTabs.filter { it.groupId == group }.map { it.id })
        }

    @Test
    fun aWindowThatWasDoneAtOnceIsNoTab() =
        runTest {
            start()
            val opener = open("claude")
            val before = state
            val window = FakeEngineSession().apply { requestClose() }
            opener.session.openInNewTab("https://accounts.example/", window = window)
            runCurrent()
            assertTrue(window.isClosed)
            assertEquals(before, state)
        }

    @Test
    fun noPageClosesATabOfTheUsersOwn() =
        runTest {
            start()
            val opener = open("claude")
            controller.openLinkInNewTab("https://held.example/", "https://claude.example/")
            val held = state.normalTabs.single { it.url == "https://held.example/" }.id
            controller.selectTab(held)
            val heldTab = Opened(held, engine.session)
            val app = Opened(controller.openFromApp("https://app.example/")!!, engine.session)
            controller.selectTab(opener.id)
            controller.peekAt("https://peek.example/")
            val peek = engine.session
            val kept = Opened(controller.promotePeek()!!, peek)
            val typedOver = windowOf(opener.also { controller.selectTab(it.id) })
            controller.submit("typed.example", "https://search.example/?q=%s")

            val tabs =
                mapOf("opened" to opener, "held link" to heldTab, "app" to app, "peek" to kept, "typed" to typedOver)
            for ((what, tab) in tabs) {
                closeItself(tab)
                assertNotNull(what, state.find(tab.id))
                assertFalse(what, tab.session.isClosed)
            }
        }

    @Test
    fun aSuspendedWindowIsNoLongerItsPages() =
        runTest {
            start()
            val window = windowOf(open("claude"))
            open("other")
            trim(TRIM_MEMORY_BACKGROUND)
            assertTrue(window.session.isClosed)
            controller.selectTab(window.id)

            closeItself(Opened(window.id, engine.session))
            assertNotNull(state.find(window.id))
        }

    @Test
    fun aPageStaysOpenWhileItsWindowIsOnScreen() =
        runTest {
            start()
            val other = open("other")
            val opener = open("claude")
            val window = windowOf(opener)
            val nested = windowOf(window)
            for (level in listOf(TRIM_MEMORY_UI_HIDDEN, TRIM_MEMORY_BACKGROUND)) {
                trim(level)
                assertFalse(opener.session.isClosed)
                assertFalse("a window's own window", window.session.isClosed)
            }
            assertTrue("only those", other.session.isClosed)

            closeItself(nested)
            trim(TRIM_MEMORY_BACKGROUND)
            assertFalse(opener.session.isClosed)
            closeItself(window)
            open("last")
            trim(TRIM_MEMORY_BACKGROUND)
            assertTrue("nothing needs it any more", opener.session.isClosed)
        }

    @Test
    fun aPageStaysOpenAsLongAsItsWindow() =
        runTest {
            start()
            val opener = open("claude")
            val window = windowOf(opener)
            // The code the sign-in wants came by mail.
            repeat(3) { open("mail$it") }
            trim(TRIM_MEMORY_UI_HIDDEN)
            assertFalse(window.session.isClosed)
            assertFalse("one more than are kept", opener.session.isClosed)

            trim(TRIM_MEMORY_BACKGROUND)
            assertTrue(window.session.isClosed)
            assertTrue(opener.session.isClosed)
        }

    @Test
    fun aPageStaysOpenWhateverKeepsItsWindow() =
        runTest {
            start()
            val privatePage = open("claude", isPrivate = true)
            windowOf(privatePage)
            controller.switchPrivateMode(false)
            val page = open("news")
            val window = windowOf(page)
            window.session.sendTo("https://accounts.example/slow")
            open("other")
            trim(TRIM_MEMORY_BACKGROUND)
            assertFalse("the window keeps private browsing's sign-ins", privatePage.session.isClosed)
            assertFalse("the window is loading", page.session.isClosed)

            window.session.finishLoading(title = "Sign in")
            trim(TRIM_MEMORY_BACKGROUND)
            assertTrue(page.session.isClosed)
        }

    @Test
    fun aWindowThatOpensAnAppClosesOnceItHas() =
        runTest {
            start()
            val opener = open("claude")
            val window = windowOf(opener)
            window.session.followExternalLink(ExternalLink("zoommtg://join", Intent(), fallbackUrl = null))
            closeItself(window)
            val request = checkNotNull(controller.pendingAppLink.value) { "the app is still to open" }
            assertNotNull(state.find(window.id))

            controller.finishAppLink(request, opened = true)
            runCurrent()
            assertNull(state.find(window.id))
            assertEquals(opener.id, state.activeTabId)
        }

    @Test
    fun aWindowWhoseAppIsNotThereStaysForWhatItShowsInstead() =
        runTest {
            start()
            val window = windowOf(open("claude"))
            window.session.followExternalLink(ExternalLink("intent://x", Intent(), "https://fallback.example/"))
            closeItself(window)
            controller.finishAppLink(controller.pendingAppLink.value!!, opened = false)
            runCurrent()
            assertEquals(window.id, state.activeTabId)
            assertEquals("https://fallback.example/", window.session.loadedUrls.last())
        }

    /** Previews a link in the page on screen and puts it in that page's place. */
    private fun TestScope.replacePage(): FakeEngineSession {
        controller.peekAt("https://link.example/")
        val session = engine.session.also { it.finishLoading(title = "link") }
        controller.promotePeek(PeekPlace.ThisTab)
        runCurrent()
        return session
    }

    @Test
    fun aPreviewInAWindowsPlaceIsTheUsersOwn() =
        runTest {
            start()
            val opener = open("claude")
            val window = windowOf(opener)
            val link = replacePage()
            link.requestClose()
            runCurrent()
            assertEquals("no page closes it", window.id, state.activeTabId)

            controller.backFromFirstPage()
            runCurrent()
            assertSame(window.session, controller.session.value)
            closeItself(window)
            assertNull("the window still closes itself", state.find(window.id))
            assertEquals(opener.id, state.activeTabId)
        }

    @Test
    fun aWindowDoneOutOfSightIsNotReturnedTo() =
        runTest {
            start()
            val opener = open("claude")
            val window = windowOf(opener)
            replacePage()
            closeItself(window)
            assertEquals("what is on screen stays", window.id, state.activeTabId)

            controller.backFromFirstPage()
            runCurrent()
            assertNull(state.find(window.id))
            assertEquals(opener.id, state.activeTabId)
        }

    @Test
    fun aPageAnotherTookThePlaceOfStaysOpenForItsWindow() =
        runTest {
            start()
            val opener = open("claude")
            val window = windowOf(opener)
            controller.selectTab(opener.id)
            replacePage()
            controller.selectTab(window.id)
            trim(TRIM_MEMORY_BACKGROUND)
            assertFalse(opener.session.isClosed)

            controller.closeTab(window.id)
            trim(TRIM_MEMORY_BACKGROUND)
            assertTrue("nobody needs it live any more", opener.session.isClosed)
        }

    @Test
    fun theOpenerStaysForAWindowThatIsGoneBackTo() =
        runTest {
            start()
            val opener = open("claude")
            val window = windowOf(opener)
            replacePage()
            trim(TRIM_MEMORY_BACKGROUND)
            assertFalse(opener.session.isClosed)
            controller.backFromFirstPage()
            runCurrent()
            assertSame("live, as it was", window.session, controller.session.value)
        }

    @Test
    fun aSecondPreviewInItsPlaceLeavesTheWindowsPageOpenToo() =
        runTest {
            start()
            val opener = open("claude")
            val window = windowOf(opener)
            controller.selectTab(opener.id)
            replacePage()
            replacePage()
            advanceTimeBy(10_000)
            runCurrent()
            assertFalse(opener.session.isClosed)

            controller.selectTab(window.id)
            replacePage()
            replacePage()
            advanceTimeBy(10_000)
            runCurrent()
            assertFalse(window.session.isClosed)
            repeat(2) { controller.backFromFirstPage() }
            runCurrent()
            assertSame(window.session, controller.session.value)
            closeItself(window)
            assertNull("and it is still the page's window", state.find(window.id))
        }

    @Test
    fun outOfSightItMayHaveMediaButNotRecord() =
        runTest {
            start()
            val opener = open("claude")
            windowOf(opener)
            controller.selectTab(opener.id)
            replacePage()
            opener.session.updateMedia { it.copy(isActive = true) }
            advanceTimeBy(10_000)
            runCurrent()
            assertFalse(opener.session.isClosed)
            opener.session.update { it.copy(isCapturing = true) }
            advanceTimeBy(10_000)
            runCurrent()
            assertTrue(opener.session.isClosed)
        }
}
