package org.iloni.fetch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.downloads.TestBody
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.LayoutTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Tabs whose address turns out to be a file: which of them close, when, and what is on screen then. */
@RunWith(AndroidJUnit4::class)
class DownloadOnlyTabTest {
    private val engine = FakeBrowserEngine()
    private lateinit var controller: BrowserController

    /** What the user is asked, each with what their answer calls. */
    private val asked = mutableListOf<Pair<DownloadRequest, () -> Unit>>()

    private val state get() = controller.tabs.value

    private fun TestScope.start() {
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                onDownload = { request, onSettled -> asked += request to onSettled },
            )
        controller.onTierChanged(LayoutTier.Expanded)
        runCurrent()
    }

    /** A tab with a page. */
    private fun open(
        name: String,
        isPrivate: Boolean = false,
    ): Pair<String, FakeEngineSession> {
        val id = controller.openTab("https://$name.example/", isPrivate = isPrivate)
        return id to engine.session.also { it.finishLoading(title = name) }
    }

    private fun request() = DownloadRequest(FILE, "a.pdf", "application/pdf", body = TestBody("%PDF"))

    /** The address in this session leads to a file, and to no page. */
    private fun FakeEngineSession.leadsToFile(): DownloadRequest {
        awaitPage(FILE)
        return request().also(::requestDownload)
    }

    private fun TestScope.answer() {
        asked.removeAt(0).second()
        runCurrent()
    }

    /** A page's link for a new window. */
    private fun TestScope.windowOf(opener: FakeEngineSession): Pair<String, FakeEngineSession> {
        val before = (state.normalTabs + state.privateTabs).map { it.id }
        val window = FakeEngineSession(isPrivate = opener.isPrivate)
        opener.openInNewTab(FILE, window = window)
        runCurrent()
        return (state.normalTabs + state.privateTabs).single { it.id !in before }.id to window
    }

    private fun assertGone(
        tab: String,
        session: FakeEngineSession,
    ) {
        assertNull(state.find(tab))
        assertTrue(session.isClosed)
        assertNull("not closed by the user", controller.reopenable.value)
        assertNull(controller.reopenOffer.value)
    }

    @Test
    fun aLinksTabGoesOnceTheUserHasAnswered() =
        runTest {
            start()
            for (isPrivate in listOf(false, true)) {
                val (opener, page) = open("page", isPrivate)
                open("last", isPrivate)
                controller.selectTab(opener)
                val (tab, window) = windowOf(page)
                window.leadsToFile()
                assertEquals("while the user is asked", tab, state.activeTabId)
                assertFalse(window.isClosed)

                answer()
                assertGone(tab, window)
                assertEquals(opener, state.activeTabId)
                assertEquals(isPrivate, state.isPrivate)
            }
        }

    @Test
    fun aLinkOpenedBehindThePageGoesOnceItIsLookedAt() =
        runTest {
            start()
            val (opener) = open("page")
            open("other")
            controller.selectTab(opener)
            controller.openLinkInNewTab(FILE, "https://page.example/")
            val tab = state.normalTabs.single { it.url == FILE }.id
            controller.selectTab(tab)
            val session = engine.session
            session.leadsToFile()
            answer()
            assertGone(tab, session)
            assertEquals(opener, state.activeTabId)
        }

    @Test
    fun aTabOutOfSightAsksWhenItIsShown() =
        runTest {
            start()
            val (opener, page) = open("page")
            val (tab, window) = windowOf(page)
            val (other) = open("other")
            val request = window.leadsToFile()
            assertTrue("no question over another site", asked.isEmpty())
            assertFalse((request.body as TestBody).isClosed)

            controller.selectTab(tab)
            assertEquals(request, asked.single().first)
            // Another app's link came in between.
            controller.selectTab(other)
            answer()
            assertGone(tab, window)
            assertEquals("the user stays where they are", other, state.activeTabId)
            assertNotNull(state.find(opener))
        }

    @Test
    fun aFileThatIsNeverAskedForIsLetGo() =
        runTest {
            start()
            val (tab, window) = windowOf(open("page").second)
            open("other")
            val request = window.leadsToFile()
            controller.closeTabs(listOf(tab))
            controller.forgetClosedTabs()
            runCurrent()
            assertTrue((request.body as TestBody).isClosed)
        }

    @Test
    fun anotherAppsLinkLeadsBackToTheTabShownLast() =
        runTest {
            start()
            val (last) = open("last")
            open("other")
            controller.selectTab(last)
            val tab = controller.openFromApp(FILE)!!
            val session = engine.session
            session.leadsToFile()
            answer()
            assertGone(tab, session)
            assertEquals(last, state.activeTabId)
        }

    @Test
    fun theFileMayBeToldOfBeforeItsAddress() =
        runTest {
            start()
            val (last) = open("last")
            val tab = controller.openFromApp(FILE)!!
            val session = engine.session
            session.update { it.copy(url = "") }
            session.requestDownload(request())
            session.awaitPage(FILE)
            answer()
            assertGone(tab, session)
            assertEquals(last, state.activeTabId)
        }

    /** As when the link is what starts Fetch. */
    @Test
    fun anotherAppsLinkBeforeTheSavedTabsAreBackLeadsToTheLastOne() =
        runTest {
            val saved =
                listOf("first", "last", "other").mapIndexed { index, name ->
                    SavedTab(name, "https://$name.example/", name, index, name == "last", null, null, 0)
                }
            controller =
                testBrowserController(
                    engine = engine,
                    scope = backgroundScope,
                    savedTabs = FakeSavedTabRepository(saved),
                    onDownload = { request, onSettled -> asked += request to onSettled },
                )
            val tab = controller.openFromApp(FILE)!!
            val session = engine.session
            runCurrent()
            assertEquals(tab, state.activeTabId)
            session.leadsToFile()
            runCurrent()
            answer()
            assertGone(tab, session)
            assertEquals("last", state.activeTabId)
        }

    @Test
    fun anotherAppsLinkBringsNoPrivateTabUp() =
        runTest {
            start()
            val (regular) = open("regular")
            open("private", isPrivate = true)
            controller.openFromApp(FILE)
            engine.session.leadsToFile()
            answer()
            assertFalse(state.isPrivate)
            assertEquals(regular, state.activeTabId)
        }

    @Test
    fun theOnlyTabLeavesANewTabPage() =
        runTest {
            start()
            controller.closeTabs(state.normalTabs.map { it.id })
            val blank = state.normalTabs.single().id
            controller.submit("files.example/a.pdf", "https://search.example/?q=%s")
            val session = engine.session
            session.leadsToFile()
            answer()
            assertGone(blank, session)
            assertTrue(state.normalTabs.single().isBlank)
        }

    @Test
    fun theLastPrivateTabLeavesPrivateBrowsingOpen() =
        runTest {
            start()
            open("regular")
            for (isShowing in listOf(true, false)) {
                val tab = controller.openTab(FILE, isPrivate = true)
                val session = engine.session
                session.leadsToFile()
                if (!isShowing) controller.switchPrivateMode(false)
                var wasEmpty = false
                val watch =
                    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                        controller.tabs.collect { wasEmpty = wasEmpty || it.privateTabs.isEmpty() }
                    }
                answer()
                watch.cancel()
                assertGone(tab, session)
                assertFalse("its end would stop the download", wasEmpty)
                val blank = state.privateTabs.single()
                assertTrue(blank.isBlank)
                assertTrue("Gecko's private context stays", engine.session.isPrivate && !engine.session.isClosed)
                assertEquals(isShowing, state.isPrivate)
                controller.closeAllPrivateTabs()
            }
        }

    @Test
    fun inSplitViewThePageItCameFromStays() =
        runTest {
            start()
            val (opener) = open("page")
            controller.openLinkInSplit(FILE, "https://page.example/")
            val tab = state.pairedTab!!.id
            val session = controller.pairedSession.value as FakeEngineSession
            session.leadsToFile()
            answer()
            assertGone(tab, session)
            assertNull(state.split)
            assertEquals(opener, state.activeTabId)
        }

    @Test
    fun aFloatingTabLeavesThePageUnderIt() =
        runTest {
            start()
            val (opener, page) = open("page")
            val (tab, window) = windowOf(page)
            controller.floatTab(tab, ScreenSide.Left)
            window.leadsToFile()
            answer()
            assertGone(tab, window)
            assertNull(state.floating)
            assertEquals(opener, state.activeTabId)
        }

    @Test
    fun aLinkInAFloatingTabLeadsBackToIt() =
        runTest {
            start()
            open("under")
            val (floating, page) = open("page")
            controller.floatTab(floating, ScreenSide.Left)
            val (tab, window) = windowOf(page)
            controller.selectTab(tab)
            window.leadsToFile()
            answer()
            assertGone(tab, window)
            assertEquals(floating, state.activeTabId)
        }

    @Test
    fun aTabWithAPageStays() =
        runTest {
            start()
            val tabs = mutableMapOf<String, String>()

            fun TestScope.download(
                what: String,
                tab: String,
                session: FakeEngineSession,
            ) {
                session.requestDownload(request())
                answer()
                tabs[what] = tab
            }
            val (own, page) = open("page")
            download("a page's own", own, page)

            val (window, opened) = windowOf(page)
            opened.finishLoading(title = "Files")
            download("a window with a page", window, opened)

            val (typed, before) = open("typed")
            controller.submit("files.example/a.pdf", "https://search.example/?q=%s")
            download("an address typed over a page", typed, before)

            val (replaced) = open("replaced")
            controller.peekAt("https://link.example/")
            val peek = engine.session
            controller.promotePeek(PeekPlace.ThisTab)
            download("a preview in a page's place", replaced, peek)

            controller.peekAt("https://kept.example/")
            val kept = engine.session.also { it.finishLoading(title = "Kept") }
            download("a kept preview", controller.promotePeek()!!, kept)

            // Its process died, and took what the engine knew of it along.
            val (crashed, gone) = open("crashed")
            gone.awaitPage("https://crashed.example/")
            download("a page that is loading again", crashed, gone)

            for ((what, tab) in tabs) assertNotNull(what, state.find(tab))
        }

    @Test
    fun aTabThatIsSentOnWhileTheUserIsAskedStays() =
        runTest {
            start()
            val (tab, window) = windowOf(open("page").second)
            window.leadsToFile()
            window.awaitPage("https://thanks.example/")
            answer()
            assertNotNull(state.find(tab))
        }

    @Test
    fun aPinnedTabStays() =
        runTest {
            start()
            val (tab, window) = windowOf(open("page").second)
            controller.pinTabs(listOf(tab))
            window.leadsToFile()
            answer()
            assertNotNull(state.find(tab))
        }

    private companion object {
        const val FILE = "https://files.example/a.pdf"
    }
}
