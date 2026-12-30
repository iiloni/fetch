package org.iloni.fetch.browser

import android.content.Intent
import androidx.compose.ui.geometry.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.ExternalLink
import org.iloni.fetch.core.engine.LinkTap
import org.iloni.fetch.core.engine.PageLink
import org.iloni.fetch.core.engine.PagePlace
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
            val id = controller.promotePeek(PeekPlace.Beside)!!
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
            controller.onRoomForTwo(false)
            assertSame("a fold keeps the peek", session, controller.peek.value?.session)
            val id = controller.promotePeek(PeekPlace.Beside)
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
            assertTrue(session.keepsTabLinks)
            session.tapLink(LinkTap("https://further.example/", null, opensNewTab = true, sendsReferrer = true))
            assertEquals("https://further.example/", session.loadedUrls.last())
            assertSame(session, session.linkedFrom)
            assertTrue(session.toldReferrer)
            session.tapLink(LinkTap("https://quiet.example/", null, opensNewTab = true, sendsReferrer = false))
            assertEquals("https://quiet.example/", session.loadedUrls.last())
            assertFalse(session.toldReferrer)
            // Without a window of the engine's.
            session.openInNewTab("https://popup.example/")
            assertEquals("https://popup.example/", session.loadedUrls.last())
            assertSame("as one of the page's links", session, session.linkedFrom)
            assertTrue(session.toldReferrer)
            session.openInNewTab("https://advert.example/", pageUrl = null)
            assertEquals("https://advert.example/", session.loadedUrls.last())
            assertTrue("a frame's is not the user's own either", session.isLink)
            assertFalse(session.toldReferrer)
            session.longPressLink(PageLink(LINK))
            assertNull(controller.linkMenu.value)
            assertEquals(tabs, state.normalTabs.size)
        }

    private fun TestScope.openWindow(
        from: FakeEngineSession,
        window: FakeEngineSession = FakeEngineSession(isPrivate = from.isPrivate),
    ): FakeEngineSession {
        from.openInNewTab("https://accounts.example/", window = window)
        runCurrent()
        return window
    }

    @Test
    fun aPeekWhosePageOpensAWindowBecomesATabToReturnTo() =
        runTest {
            start()
            val (one, first) = open("one")
            val session = peek()
            session.finishLoading(title = "Peeked")
            val peek = controller.peek.value!!
            assertTrue(session.opensWindows)

            val window = openWindow(session)
            assertNull(controller.peek.value)
            assertEquals(PeekEnd.Kept, peek.end)
            assertSame(window, controller.session.value)
            val opener = state.find(state.activeTab!!.parentId!!)!!
            assertEquals(peek.opened!!.openerId, opener.id)
            assertSame(window, peek.opened!!.session)
            assertEquals(listOf(LINK, "Peeked", one), listOf(opener.url, opener.title, opener.parentId))
            assertEquals(listOf(one, opener.id, state.activeTabId), state.normalTabs.map { it.id }.takeLast(3))
            assertFalse("its links are any tab's now", session.keepsTabLinks)
            assertEquals("nothing loads again", 1, session.loadedUrls.size)
            assertTrue(history.state.value.any { it.url == LINK })
            assertFalse(first.isClosed)

            window.requestClose()
            runCurrent()
            assertTrue(window.isClosed)
            assertEquals(opener.id, state.activeTabId)
            assertSame("live, as it was", session, controller.session.value)
            session.requestClose()
            runCurrent()
            assertEquals("a tab of the user's own by now", opener.id, state.activeTabId)
            assertEquals(TabBack.ReturnToOpener, controller.backFromFirstPage())
            assertSame(first, controller.session.value)
        }

    @Test
    fun aPrivatePeeksWindowIsPrivateToo() =
        runTest {
            start()
            open("one", isPrivate = true)
            val session = peek()
            session.finishLoading(title = "Secret")
            val visits = history.state.value
            val window = openWindow(session)
            assertTrue(state.isPrivate)
            assertSame(window, controller.session.value)
            assertEquals(3, state.privateTabs.size)
            assertTrue(state.normalTabs.none { it.url == LINK })
            assertEquals(visits, history.state.value)
            controller.closeAllPrivateTabs()
            assertTrue(session.isClosed && window.isClosed)
        }

    @Test
    fun aWindowThatIsDoneAtOnceLeavesThePeek() =
        runTest {
            start()
            open("one")
            val session = peek()
            val window = openWindow(session, FakeEngineSession().apply { requestClose() })
            assertTrue(window.isClosed)
            assertSame(session, controller.peek.value?.session)
        }

    @Test
    fun onlyATabsPageHasRoomForTheBarFromTheStart() =
        runTest {
            start()
            controller.onPagePlace(PagePlace(width = 1080, height = 2336, toolbar = 452))
            assertEquals(452, open("one").second.expectedToolbar)
            assertEquals(0, peek().expectedToolbar)
        }

    /** Previews a link of [page]'s that asks for a new tab, as a page that opens a window does. */
    private fun peekAtWindow(page: FakeEngineSession): FakeEngineSession {
        page.tapLink(LinkTap(LINK, null, opensNewTab = true, sendsReferrer = true))
        return engine.session.also { it.finishLoading(title = "Peeked") }
    }

    @Test
    fun aPeekOfALinkForANewTabClosesWithItsPage() =
        runTest {
            start()
            val (one, first) = open("one")
            val tabs = state
            val session = peekAtWindow(first)
            val peek = controller.peek.value!!
            session.requestClose()
            runCurrent()
            assertNull(controller.peek.value)
            assertEquals("as when the user closes it", PeekEnd.Dismissed, peek.end)
            assertFalse("in sight as it leaves", session.isClosed)
            advanceTimeBy(LinkPeeks.LEAVING_MS + 1)
            assertTrue(session.isClosed)
            assertEquals(tabs, state)
            assertEquals(one, state.activeTabId)
            assertFalse(first.isClosed)
        }

    /** The engine reports it for any page with nothing before it, but no tab would close for these. */
    @Test
    fun aPeekOfTheUsersOwnStaysWhenItsPageClosesItself() =
        runTest {
            start()
            val (_, first) = open("one")
            val held = peek()
            held.requestClose()
            runCurrent()
            assertSame(held, controller.peek.value?.session)
            controller.closePeek()

            first.tapLink(LinkTap(LINK, null, opensNewTab = false, sendsReferrer = true))
            val tapped = engine.session
            tapped.requestClose()
            runCurrent()
            assertSame(tapped, controller.peek.value?.session)
            assertNotNull("and can be kept", controller.promotePeek())
            assertSame(tapped, controller.session.value)
        }

    @Test
    fun aPeekThatClosesItselfAsItIsKeptIsNoTab() =
        runTest {
            // Nothing the page reports is heard before the test lets it be.
            controller =
                testBrowserController(
                    engine = engine,
                    scope = CoroutineScope(backgroundScope.coroutineContext + StandardTestDispatcher(testScheduler)),
                    history = history,
                )
            controller.onTierChanged(LayoutTier.Expanded)
            runCurrent()
            val (_, first) = open("one")
            runCurrent()
            for (place in PeekPlace.entries) {
                first.tapLink(LinkTap(LINK, null, opensNewTab = true, sendsReferrer = true))
                runCurrent()
                val session = controller.peek.value!!.session as FakeEngineSession
                val tabs = state
                session.requestClose()
                assertNull("$place", controller.promotePeek(place))
                runCurrent()
                assertNull("$place", controller.peek.value)
                assertEquals("$place", tabs, state)
                assertSame("$place", first, controller.session.value)
                advanceTimeBy(LinkPeeks.LEAVING_MS + 1)
                assertTrue("$place", session.isClosed)
            }
        }

    @Test
    fun aKeptPeekIsTheUsersOwnTab() =
        runTest {
            start()
            val (_, first) = open("one")
            val session = peekAtWindow(first)
            val id = controller.promotePeek()
            session.requestClose()
            runCurrent()
            assertEquals(id, state.activeTabId)
            assertSame(session, controller.session.value)
            assertFalse(session.isClosed)
        }

    @Test
    fun aPeekWithAnAppLinksFallbackHasSomethingToShow() =
        runTest {
            start()
            val (_, first) = open("one")
            val session = peekAtWindow(first)
            session.followExternalLink(ExternalLink("intent://x", Intent(), "https://fallback.example/"))
            session.requestClose()
            runCurrent()
            assertSame(session, controller.peek.value?.session)
        }

    @Test
    fun aDismissedPeekOpensNoWindow() =
        runTest {
            start()
            open("one")
            val tabs = state
            val session = peek()
            controller.dismissPeek()
            assertFalse(session.opensWindows)
            openWindow(session)
            assertEquals(tabs, state)
        }

    @Test
    fun aHeldLinkIsPreviewedAsOneOfItsPage() =
        runTest {
            start()
            val (_, first) = open("one")
            controller.peekAt(LINK, pageUrl = "https://one.example/")
            assertSame(first, engine.session.linkedFrom)

            // The menu can stay up while the page goes on.
            first.sendTo("https://link.example/home")
            controller.peekAt(LINK, pageUrl = "https://one.example/")
            assertTrue(engine.session.isLink)
            assertNull(engine.session.linkedFrom)
        }

    @Test
    fun aHeldLinkBesideThePageIsOneOfItsPage() =
        runTest {
            start()
            val (_, first) = open("one")
            assertTrue(controller.openLinkInSplit(LINK, "https://one.example/"))
            assertSame(first, engine.session.linkedFrom)
        }

    @Test
    fun aPreviewsAppLinkFallsBackAsOneOfItsLinks() =
        runTest {
            start()
            open("one")
            val session = peek()
            session.followExternalLink(ExternalLink("intent://x", Intent(), "https://fallback.example/"))
            assertEquals("https://fallback.example/", session.loadedUrls.last())
            assertSame(session, session.linkedFrom)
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

    @Test
    fun aTappedLinkIsPreviewedAsIfFollowedFromItsPage() =
        runTest {
            start()
            val (one, first) = open("one")
            assertTrue(first.offersLinkPreviews)
            val place = Rect(10f, 20f, 110f, 40f)
            first.tapLink(LinkTap(LINK, place, opensNewTab = false, sendsReferrer = true))
            val peek = controller.peek.value!!
            val session = engine.session
            assertSame(session, peek.session)
            assertEquals(LINK, peek.url)
            assertEquals(place, peek.origin)
            assertEquals(one, peek.sourceTabId)
            assertSame(first, session.linkedFrom)
            assertTrue(session.toldReferrer)
            assertFalse("a preview's own links open in it", session.offersLinkPreviews)
            assertEquals("the page stays where it is", 1, first.loadedUrls.size)

            first.tapLink(LinkTap("https://link.example/second", null, opensNewTab = false, sendsReferrer = true))
            assertSame("a second tap changes nothing", peek, controller.peek.value)

            controller.promotePeek()
            assertTrue("kept as a tab, its links are previewed as any tab's", session.offersLinkPreviews)
        }

    @Test
    fun aLinkThatHidesWhereItWasFollowedDoesSoInAPreviewToo() =
        runTest {
            start()
            val (_, first) = open("one")
            first.tapLink(LinkTap(LINK, null, opensNewTab = true, sendsReferrer = false))
            assertEquals(listOf(LINK), engine.session.loadedUrls)
            assertSame("still a link of the page's, not an address the user typed", first, engine.session.linkedFrom)
            assertFalse(engine.session.toldReferrer)
        }

    @Test
    fun aLinkTappedInATabLeftBehindIsFollowedThere() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two) = open("two")
            first.tapLink(LinkTap(LINK, null, opensNewTab = false, sendsReferrer = true))
            assertNull(controller.peek.value)
            assertEquals(LINK, first.loadedUrls.last())
            first.tapLink(LinkTap(LINK, null, opensNewTab = false, sendsReferrer = false))
            assertSame(first, first.linkedFrom)
            assertFalse(first.toldReferrer)
            val before = state.normalTabs.map { it.id }
            first.tapLink(LinkTap(LINK, null, opensNewTab = true, sendsReferrer = true))
            assertEquals(one, state.normalTabs.single { it.id !in before }.parentId)
            assertEquals(two, state.activeTabId)
        }

    @Test
    fun aPrivateTabsTappedLinkIsPreviewedPrivately() =
        runTest {
            start()
            open("secret", isPrivate = true).second.tapLink(LinkTap(LINK, null, false, sendsReferrer = true))
            assertTrue(controller.peek.value!!.isPrivate)
            assertTrue(engine.session.isPrivate)
        }

    @Test
    fun openingALinkInItsTabNeedsNoPreview() =
        runTest {
            start()
            val (_, first) = open("one")
            controller.followLink(LINK, "https://one.example/")
            assertEquals(LINK, first.loadedUrls.last())
            assertSame(first, first.linkedFrom)
            assertNull(controller.peek.value)
        }

    @Test
    fun aDismissedPeeksPageLastsForAsLongAsItTakesToLeave() =
        runTest {
            start()
            open("one")
            val session = peek()
            val peek = controller.peek.value!!
            controller.dismissPeek()
            assertNull("gone for everything else at once", controller.peek.value)
            assertEquals(PeekEnd.Dismissed, peek.end)
            assertFalse(session.isClosed)
            advanceTimeBy(1_000)
            assertTrue(session.isClosed)

            // Another one, or its tab closing, does not wait for it.
            val second = peek()
            controller.dismissPeek()
            val third = peek()
            assertTrue(second.isClosed)
            controller.dismissPeek()
            controller.closeTab(state.activeTabId!!)
            assertTrue(third.isClosed)
        }

    @Test
    fun aPeekKnowsWhatBecameOfIt() =
        runTest {
            start()
            val (one) = open("one")
            peek()
            val kept = controller.peek.value!!
            assertNull(kept.end)
            controller.promotePeek()
            assertEquals(PeekEnd.Kept, kept.end)
            peek()
            val closed = controller.peek.value!!
            controller.selectTab(one)
            assertEquals(PeekEnd.Closed, closed.end)
        }

    @Test
    fun aPeekFloatsOverThePageItsLinkIsInAsATabAfterIt() =
        runTest {
            start()
            val (one, first) = open("one")
            open("two")
            controller.selectTab(one)
            val session = peek().also { it.finishLoading(title = "Peeked") }
            val id = controller.promotePeek(PeekPlace.Floating, ScreenSide.Right)
            assertEquals(FloatingTab(id!!, ScreenSide.Right, hasFocus = true), state.floating)
            assertEquals(one, state.stageTabId)
            assertEquals(id, state.normalTabs[state.normalTabs.indexOfFirst { it.id == one } + 1].id)
            assertSame(first, controller.stageSession.value)
            assertSame(session, controller.floatingSession.value)
            assertEquals("live, and as it was", listOf(LINK), session.loadedUrls)
            assertEquals(0, session.reloads)
        }

    @Test
    fun aPeekOverTheFloatingWindowTakesItsPlace() =
        runTest {
            start()
            val (one) = open("one")
            val (two, second) = open("two")
            controller.floatTab(two, ScreenSide.Right)
            assertEquals("the link is in the window", two, state.activeTabId)
            val session = peek()
            assertEquals(two, controller.peek.value?.sourceTabId)
            val id = controller.promotePeek(PeekPlace.Floating, ScreenSide.Left)
            assertEquals(
                "on the side the window was",
                FloatingTab(id!!, ScreenSide.Right, hasFocus = true),
                state.floating,
            )
            assertEquals(one, state.stageTabId)
            assertSame(session, controller.floatingSession.value)
            assertEquals(
                "the other is a tab again, before it",
                listOf(one, two, id),
                state.normalTabs.map { it.id }.takeLast(3),
            )
            assertFalse(second.isClosed)
        }

    @Test
    fun aPeekWithNoRoomToFloatFillsTheScreen() =
        runTest {
            start()
            open("one")
            controller.onRoomToFloat(false)
            val session = peek()
            val id = controller.promotePeek(PeekPlace.Floating)
            assertNull(state.normalFloating)
            assertEquals(id, state.stageTabId)
            assertSame(session, controller.session.value)
        }

    @Test
    fun aPrivatePeekFloatsAmongThePrivateTabs() =
        runTest {
            start()
            open("one")
            val (secret) = open("secret", isPrivate = true)
            peek()
            val id = controller.promotePeek(PeekPlace.Floating)
            assertEquals(id, state.privateFloating?.tabId)
            assertNull(state.normalFloating)
            assertEquals(secret, state.stageTabId)
            assertTrue(history.state.value.none { it.url == LINK })
        }

    private companion object {
        const val LINK = "https://link.example/"
    }
}
