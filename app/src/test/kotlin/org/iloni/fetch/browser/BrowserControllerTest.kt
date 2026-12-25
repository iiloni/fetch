package org.iloni.fetch.browser

import android.content.ComponentCallbacks2
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.settings.SearchEngines
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.engine.ExternalLink
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

private val SEARCH = SearchEngines.DuckDuckGo.searchTemplate

@RunWith(AndroidJUnit4::class)
class BrowserControllerTest {
    private val engine = FakeBrowserEngine()
    private val savedTabs = FakeSavedTabRepository()
    private val history = FakeHistoryRepository()
    private val thumbnailDirectory = temporaryDirectory()

    private lateinit var controller: BrowserController

    /**
     * The controller after it has read [saved] back. Like the main thread's immediate
     * dispatcher in the app, its scope resumes collectors at once; delays run on test time.
     */
    private fun TestScope.start(vararg saved: SavedTab): BrowserController {
        savedTabs.state.value = saved.toList()
        controller =
            testBrowserController(
                engine = engine,
                scope = controllerScope(),
                savedTabs = savedTabs,
                history = history,
                thumbnails = TabThumbnailStore(thumbnailDirectory, io = StandardTestDispatcher(testScheduler)),
            )
        runCurrent()
        return controller
    }

    private fun TestScope.controllerScope() =
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))

    /**
     * Lets delayed work finish: saving and pictures wait in the controller's background scope,
     * which `advanceUntilIdle` does not wait for.
     */
    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    private val state get() = controller.tabs.value
    private val active get() = state.activeTab!!

    private fun session(tabId: String): FakeEngineSession =
        engine.sessions.single { !it.isClosed && it.state.value.url == state.find(tabId)?.url }

    private fun saved(
        id: String,
        url: String = "https://$id.example/",
        active: Boolean = false,
        state: String? = "fake-session-state:1\n0\n$url",
    ) = SavedTab(id, url, id.replaceFirstChar(Char::uppercase), 0, active, state, null, 0)

    // One tab, as before

    @Test
    fun theEngineStartsOnlyWhenTheBrowserIsUsed() =
        runTest {
            start()
            assertEquals("a first launch opens one new tab", 1, state.normalTabs.size)
            assertNull(controller.session.value)
            assertTrue(engine.sessions.isEmpty())

            val session = controller.openSession()
            assertSame(session, controller.openSession())
            assertSame(session, controller.session.value)
            assertEquals(1, engine.sessions.size)
        }

    @Test
    fun typedInputLoadsAnAddressOrASearch() =
        runTest {
            start()
            assertTrue(controller.submit("example.com", SEARCH))
            assertTrue(controller.submit("kotlin flows", SEARCH))
            assertFalse(controller.submit("   ", SEARCH))

            assertEquals(
                listOf("https://example.com", "https://duckduckgo.com/?q=kotlin+flows"),
                engine.session.loadedUrls,
            )
            assertEquals("the tab follows its page", "https://duckduckgo.com/?q=kotlin+flows", active.url)
        }

    @Test
    fun backIsHandledOnlyWithHistory() =
        runTest {
            start()
            assertFalse("no session yet", controller.goBack())
            controller.submit("one.example", SEARCH)
            assertFalse(controller.goBack())
            controller.submit("two.example", SEARCH)

            assertTrue(controller.goBack())
            assertEquals("https://one.example", engine.session.state.value.url)
        }

    @Test
    fun theTierChoosesDesktopOrMobileSitesWithoutReloading() =
        runTest {
            start()
            controller.onTierChanged(LayoutTier.Expanded)
            val session = controller.openSession()
            assertTrue("a session opened in the Expanded tier starts in desktop mode", session.state.value.desktopMode)

            controller.onTierChanged(LayoutTier.Compact)
            assertFalse(session.state.value.desktopMode)
            assertEquals(0, engine.session.desktopReloads)
        }

    @Test
    fun aFoldKeepsEachPagesLayoutUntilItsNextNavigation() =
        runTest {
            start()
            controller.submit("example.com", SEARCH)
            val first = engine.session
            controller.openTab("https://other.example/")
            val second = engine.session

            controller.onTierChanged(LayoutTier.Expanded)
            for (session in listOf(first, second)) {
                assertFalse("the page on screen is still the mobile one", session.state.value.desktopMode)
                assertTrue(session.requestedDesktopMode)
                assertEquals(0, session.desktopReloads)
            }
            controller.submit("example.org", SEARCH)
            assertTrue(second.state.value.desktopMode)
        }

    @Test
    fun theMenusChoiceWinsOverTheTierForItsSiteOnly() =
        runTest {
            start()
            controller.submit("example.com", SEARCH)
            val chosen = engine.session
            controller.toggleDesktopMode()
            assertTrue(chosen.state.value.desktopMode)
            assertEquals("the menu reloads the page in the new mode", 1, chosen.desktopReloads)

            controller.openTab("https://other.example/")
            controller.onTierChanged(LayoutTier.Expanded)
            controller.onTierChanged(LayoutTier.Compact)
            assertTrue(chosen.requestedDesktopMode)
            assertFalse(engine.session.requestedDesktopMode)
        }

    @Test
    fun reloadAndStopReachTheActiveSession() =
        runTest {
            start()
            controller.reload()
            controller.stop()
            controller.submit("example.com", SEARCH)
            controller.stop()
            controller.reload()
            assertEquals(1, engine.session.stops)
            assertEquals(1, engine.session.reloads)
        }

    @Test
    fun onlyAHardRefreshBypassesTheCache() =
        runTest {
            start()
            controller.submit("example.com", SEARCH)
            controller.reload()
            assertEquals(0, engine.session.hardReloads)
            controller.reload(bypassCache = true)
            assertEquals(2, engine.session.reloads)
            assertEquals(1, engine.session.hardReloads)
        }

    // Opening, switching and closing

    @Test
    fun aNewTabIsANewTabPageUntilItLoads() =
        runTest {
            start()
            controller.submit("one.example", SEARCH)
            val first = active.id

            val second = controller.openTab()
            assertEquals(listOf(first, second), state.normalTabs.map { it.id })
            assertEquals(second, state.activeTabId)
            assertNull("no session until the address bar is used", controller.session.value)
            assertEquals(1, engine.sessions.size)

            controller.submit("two.example", SEARCH)
            assertEquals(2, engine.sessions.size)
            assertEquals("https://two.example", active.url)
        }

    @Test
    fun adjacentTabsAreOneStepAwayWithoutWrapping() =
        runTest {
            start()
            val first = active.id
            val second = controller.openTab("https://two.example/")
            val third = controller.openTab("https://three.example/")

            assertTrue(controller.selectAdjacentTab(-1))
            assertEquals(second, state.activeTabId)
            assertSame(session(second), controller.session.value)
            assertTrue(controller.selectAdjacentTab(-1))
            assertEquals(first, state.activeTabId)
            assertFalse("no wrapping", controller.selectAdjacentTab(-1))
            assertTrue(controller.selectAdjacentTab(2))
            assertEquals(third, state.activeTabId)
            assertFalse(controller.selectAdjacentTab(1))
        }

    @Test
    fun closingTheActiveTabShowsTheOneInItsPlace() =
        runTest {
            start()
            val first = active.id
            val second = controller.openTab("https://two.example/")
            val third = controller.openTab("https://three.example/")
            val secondSession = session(second)
            controller.selectTab(second)

            controller.closeTab(second)
            controller.forgetClosedTabs()
            assertTrue(secondSession.isClosed)
            assertEquals(listOf(first, third), state.normalTabs.map { it.id })
            assertEquals("the next tab moves into its place", third, state.activeTabId)

            controller.closeTab(third)
            assertEquals("the last tab falls back to the previous one", first, state.activeTabId)
        }

    @Test
    fun closingABackgroundTabKeepsTheActiveOne() =
        runTest {
            start()
            val first = active.id
            controller.openTab("https://two.example/")
            val third = controller.openTab("https://three.example/")
            controller.closeTab(first)
            assertEquals(third, state.activeTabId)
            assertSame(session(third), controller.session.value)
        }

    @Test
    fun closingTheLastTabLeavesANewTabPage() =
        runTest {
            start()
            controller.submit("example.com", SEARCH)
            val only = active.id
            controller.closeTab(only)

            assertEquals(1, state.normalTabs.size)
            assertNotEquals(only, active.id)
            assertTrue(active.isBlank)
            assertNull(controller.session.value)
            controller.forgetClosedTabs()
            assertTrue(engine.sessions.single().isClosed)
        }

    @Test
    fun aLinkForANewWindowOpensBesideItsOpenerAndBackReturnsThere() =
        runTest {
            start()
            controller.submit("news.example", SEARCH)
            val opener = active.id
            val last = controller.openTab("https://last.example/")
            controller.selectTab(opener)

            session(opener).openInNewTab("https://story.example/1")
            runCurrent()
            val story = active
            assertEquals("https://story.example/1", story.url)
            assertEquals(opener, story.parentId)
            assertFalse(story.isPrivate)
            assertEquals(listOf(opener, story.id, last), state.normalTabs.map { it.id })
            assertEquals(listOf("https://story.example/1"), engine.session.loadedUrls)

            controller.selectTab(opener)
            session(opener).openInNewTab("https://story.example/2")
            runCurrent()
            assertEquals(
                "a second link goes after the first",
                listOf(opener, story.id, active.id, last),
                state.normalTabs.map { it.id },
            )

            assertEquals(TabBack.ReturnToOpener, state.backFromFirstPage)
            assertEquals(TabBack.ReturnToOpener, controller.backFromFirstPage())
            assertEquals(opener, state.activeTabId)
            assertEquals(3, state.normalTabs.size)
        }

    @Test
    fun aTabOpenedInTheBackgroundLoadsWhenFirstShown() =
        runTest {
            start()
            controller.submit("news.example", SEARCH)
            val opener = engine.session
            controller.openTab("https://other.example/")
            val sessions = engine.sessions.size

            opener.openInNewTab("https://story.example/")
            runCurrent()
            val story = state.normalTabs.single { it.url == "https://story.example/" }
            assertNotEquals(story.id, state.activeTabId)
            assertEquals("no page runs unseen", sessions, engine.sessions.size)

            controller.selectTab(story.id)
            assertEquals(sessions + 1, engine.sessions.size)
            assertEquals(listOf("https://story.example/"), engine.session.loadedUrls)
        }

    // Whose address a tab loads: the user's own, or a page's link

    @Test
    fun aNewWindowIsTheTabTheEngineLoadsItIn() =
        runTest {
            start()
            for (isPrivate in listOf(false, true)) {
                val opener = controller.openTab("https://news.example/$isPrivate", isPrivate = isPrivate)
                assertTrue(session(opener).opensWindows)
                val window = FakeEngineSession(isPrivate = isPrivate)
                session(opener).openInNewTab("https://story.example/", window = window)
                runCurrent()
                assertSame(window, controller.session.value)
                assertEquals("https://story.example/", active.url)
                assertEquals(opener, active.parentId)
                assertEquals(isPrivate, active.isPrivate)
                assertTrue("nothing loads it again", window.loadedUrls.isEmpty())
                window.finishLoading(title = "Story")
                assertEquals("the tab follows its page", "Story", active.title)
                assertTrue("a tab like any other", window.opensWindows)
            }
        }

    @Test
    fun aNewWindowOfAClosedTabCloses() =
        runTest {
            start()
            val opener = controller.openTab("https://news.example/")
            val session = session(opener)
            controller.closeTab(opener)
            val window = FakeEngineSession()
            session.openInNewTab("https://story.example/", window = window)
            runCurrent()
            assertTrue(window.isClosed)
            assertTrue(state.normalTabs.none { it.url == "https://story.example/" })
        }

    @Test
    fun aLinkLoadsAsOneOfItsPageWheneverItsTabIsShown() =
        runTest {
            start()
            val opener = controller.openTab(pageUrl)
            controller.openLinkInNewTab(otherUrl, pageUrl)
            show(otherUrl)
            assertEquals(listOf(otherUrl), engine.session.loadedUrls)
            assertSame(session(opener), engine.session.linkedFrom)
        }

    @Test
    fun aLinkWhosePageIsGoneIsNeverTheUsersOwn() =
        runTest {
            val leaving: Map<String, (String) -> Unit> =
                mapOf(
                    "closed" to { id -> controller.closeTabs(listOf(id)) },
                    "gone to the link's own site" to { id -> session(id).sendTo("https://other.example/home") },
                    "in another site's frame" to {},
                )
            start()
            for ((what, leave) in leaving) {
                val opener = controller.openTab(pageUrl)
                val url = "$otherUrl${what.length}"
                controller.openLinkInNewTab(url, pageUrl.takeUnless { "frame" in what })
                leave(opener)
                show(url)
                assertEquals(what, listOf(url), engine.session.loadedUrls)
                assertTrue(what, engine.session.isLink)
                assertNull(what, engine.session.linkedFrom)
            }
        }

    @Test
    fun aLinkOfASuspendedPageIsNeverTheUsersOwn() =
        runTest {
            start()
            val opener = controller.openTab(pageUrl)
            engine.session.finishLoading(title = "News")
            controller.openLinkInNewTab(otherUrl, pageUrl)
            controller.openTab("https://last.example/")
            controller.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            settle()
            assertNull("suspended", controller.pageOf(opener))
            show(otherUrl)
            assertTrue(engine.session.isLink)
            assertNull(engine.session.linkedFrom)
        }

    @Test
    fun aClosedLinkThatComesBackIsStillALink() =
        runTest {
            start()
            controller.openTab(pageUrl)
            controller.openLinkInNewTab(otherUrl, pageUrl)
            controller.closeTab(state.normalTabs.single { it.url == otherUrl }.id)
            assertTrue(controller.reopenTab(show = true))
            assertEquals(otherUrl, active.url)
            assertTrue(engine.session.isLink)
        }

    @Test
    fun aSavedTabWithoutAStateIsNotTakenForTheUsersOwn() =
        runTest {
            start(saved("one", active = true).copy(sessionStateJson = null))
            assertTrue(engine.session.loadedUrls.isNotEmpty())
            assertTrue(engine.session.isLink)
            assertNull(engine.session.linkedFrom)
        }

    @Test
    fun theUsersOwnAddressesStayTheirOwn() =
        runTest {
            start()
            controller.submit("typed.example", SEARCH)
            assertFalse("typed", engine.session.isLink)
            controller.openTab("https://shortcut.example/")
            assertFalse("a bookmark or a shortcut", engine.session.isLink)
            controller.openFromApp("https://app.example/")
            assertFalse("another app's", engine.session.isLink)
            controller.searchInNewTab("words", SEARCH)
            assertFalse("a search", engine.session.isLink)

            controller.openLinkInNewTab(otherUrl, null)
            show(otherUrl)
            assertTrue(engine.session.isLink)
            controller.submit("typed.example", SEARCH)
            assertFalse("typed over a link", engine.session.isLink)
            assertNull(active.link)
        }

    private val pageUrl = "https://news.example/story"
    private val otherUrl = "https://other.example/"

    private fun show(url: String) = controller.selectTab(state.normalTabs.single { it.url == url }.id)

    @Test
    fun aTabWhoseOpenerClosedLeavesTheAppOnBack() =
        runTest {
            start()
            controller.submit("news.example", SEARCH)
            val opener = active.id
            session(opener).openInNewTab("https://story.example/")
            runCurrent()
            controller.closeTab(opener)

            assertNull(active.parentId)
            assertNull(state.backFromFirstPage)
            assertNull(controller.backFromFirstPage())
        }

    // Links from other apps

    @Test
    fun aLinkFromAnotherAppOpensAsANewRegularTab() =
        runTest {
            start()
            controller.switchPrivateMode(true)
            val id = controller.openFromApp("https://shared.example/post")

            assertEquals(id, state.activeTabId)
            assertFalse(state.isPrivate)
            assertTrue(active.openedByApp)
            assertEquals(listOf("https://shared.example/post"), engine.session.loadedUrls)
            assertFalse(engine.session.isPrivate)

            assertEquals(TabBack.ReturnToApp, controller.backFromFirstPage())
            assertNull("the tab closed for the app", state.find(id!!))
        }

    @Test
    fun onlyWebLinksFromOtherAppsAreOpened() =
        runTest {
            start()
            for (url in listOf(
                "javascript:alert(1)",
                "file:///data/data/org.iloni.fetch/databases/x",
                "content://x/y",
            )) {
                assertNull(url, controller.openFromApp(url))
            }
            assertEquals(1, state.normalTabs.size)
            assertTrue(engine.sessions.isEmpty())
        }

    // Restoring

    @Test
    fun restoredTabsOpenTheirSessionsOnlyWhenShown() =
        runTest {
            start(saved("one"), saved("two", active = true), saved("three"))

            assertEquals(listOf("one", "two", "three"), state.normalTabs.map { it.id })
            assertEquals("two", state.activeTabId)
            assertEquals("only the tab on screen opens a session", 1, engine.sessions.size)
            val two = engine.session
            assertEquals(listOf("fake-session-state:1\n0\nhttps://two.example/"), two.restoredStates)
            assertSame(two, controller.session.value)
            assertTrue("a restored page never shows as a new tab", two.state.value.url == "https://two.example/")

            controller.selectTab("three")
            assertEquals(2, engine.sessions.size)
            assertEquals("https://three.example/", engine.session.state.value.url)
            assertEquals("a tab never shown keeps its saved title", "One", state.find("one")!!.title)
        }

    @Test
    fun aRestoredTabWithoutSavedStateLoadsItsAddress() =
        runTest {
            start(saved("one", active = true, state = null))
            assertEquals(listOf("https://one.example/"), engine.session.loadedUrls)
        }

    @Test
    fun aRestoredTabWithUnreadableStateLoadsItsAddress() =
        runTest {
            start(saved("one", active = true, state = "{garbage}"))
            assertEquals(listOf("https://one.example/"), engine.session.loadedUrls)
        }

    @Test
    fun aTabOpenedWhileTabsAreRestoredKeepsTheScreen() =
        runTest {
            savedTabs.state.value = listOf(saved("one", active = true))
            // A scope that has not run yet: the saved tabs are still being read.
            controller =
                testBrowserController(
                    engine,
                    backgroundScope,
                    savedTabs,
                    history,
                    TabThumbnailStore(thumbnailDirectory, io = StandardTestDispatcher(testScheduler)),
                )
            val shared = controller.openFromApp("https://shared.example/")!!
            runCurrent()

            assertTrue(state.isRestored)
            assertEquals(listOf("one", shared), state.normalTabs.map { it.id })
            assertEquals(shared, state.activeTabId)
            assertEquals("the restored tab waits in the background", 1, engine.sessions.size)
        }

    @Test
    fun typingBeforeTheSavedTabsAreBackOpensATabForIt() =
        runTest {
            savedTabs.state.value = listOf(saved("one", active = true))
            // A scope that has not run yet: the saved tabs are still being read, and no tab exists.
            controller =
                testBrowserController(
                    engine,
                    backgroundScope,
                    savedTabs,
                    history,
                    TabThumbnailStore(thumbnailDirectory, io = StandardTestDispatcher(testScheduler)),
                )
            assertTrue(controller.submit("typed.example", SEARCH))
            val typed = state.activeTabId!!
            runCurrent()

            assertEquals(listOf("one", typed), state.normalTabs.map { it.id })
            assertEquals(typed, state.activeTabId)
            assertSame(engine.session, controller.session.value)
            assertEquals(listOf("https://typed.example"), engine.session.loadedUrls)
        }

    @Test
    fun tabsThatCouldNotBeReadAreNeverReplaced() =
        runTest {
            savedTabs.state.value = listOf(saved("one", active = true), saved("two"))
            savedTabs.restoreFailure = IOException("disk I/O error")
            val picture = File(thumbnailDirectory, "one.webp").apply { writeText("picture") }
            val errors = mutableListOf<String>()
            controller =
                testBrowserController(
                    engine = engine,
                    scope = controllerScope(),
                    savedTabs = savedTabs,
                    history = history,
                    thumbnails = TabThumbnailStore(thumbnailDirectory, io = StandardTestDispatcher(testScheduler)),
                    onError = { message, _ -> errors += message },
                )
            runCurrent()
            assertEquals(listOf("Could not restore tabs"), errors)
            assertTrue(state.isRestored)

            controller.submit("new.example", SEARCH)
            val new = active.id
            settle()
            assertEquals(
                setOf("one", "two", new),
                savedTabs.state.value
                    .map { it.id }
                    .toSet(),
            )
            assertTrue("a saved picture stays", picture.exists())
        }

    // Saving

    @Test
    fun regularTabsAreSavedInOrderWithTheActiveOneAndTheirState() =
        runTest {
            start(saved("one"), saved("two", active = true), saved("three"))
            savedTabs.writes.clear()
            val four = controller.openTab("https://four.example/")
            engine.session.finishLoading(title = "Four")
            settle()

            val stored = savedTabs.state.value
            assertEquals(listOf("one", "two", "three", four), stored.map { it.id })
            assertEquals(listOf(four), stored.filter { it.isActive }.map { it.id })
            assertEquals("Four", stored.last().title)
            assertEquals("fake-session-state:1\n0\nhttps://four.example/", stored.last().sessionStateJson)
            assertEquals(
                "a tab that never opened keeps the state it was saved with",
                "fake-session-state:1\n0\nhttps://three.example/",
                stored[2].sessionStateJson,
            )
        }

    @Test
    fun aChangeInsideOneTabRewritesOnlyThatTab() =
        runTest {
            start(saved("one"), saved("two", active = true))
            settle()
            savedTabs.writes.clear()

            controller.submit("elsewhere.example", SEARCH)
            settle()
            assertEquals(listOf(listOf("two")), savedTabs.writes.map { write -> write.map { it.id } })
            assertEquals(
                "https://elsewhere.example",
                savedTabs.state.value
                    .single { it.id == "two" }
                    .url,
            )
        }

    @Test
    fun goingToTheBackgroundSavesAtOnce() =
        runTest {
            start()
            controller.submit("example.com", SEARCH)
            runCurrent()
            savedTabs.writes.clear()
            controller.onBackground()
            runCurrent()
            assertEquals(1, savedTabs.writes.size)
        }

    // Private tabs

    @Test
    fun privateBrowsingLeavesNothingOnDisk() =
        runTest {
            start(saved("one", active = true))
            settle()
            savedTabs.writes.clear()

            controller.switchPrivateMode(true)
            assertTrue(state.isPrivate)
            controller.submit("secret.example", SEARCH)
            val privateSession = engine.session
            privateSession.finishLoading(title = "Secret")
            privateSession.openInNewTab("https://secret.example/more")
            runCurrent()
            controller.openTab()
            controller.selectAdjacentTab(-1)
            controller.onBackground()
            settle()

            assertTrue(privateSession.isPrivate)
            assertTrue(engine.sessions.filter { it.isPrivate }.size == 2)
            assertEquals(3, state.privateTabs.size)
            assertTrue(
                "nothing written for private tabs: ${savedTabs.writes}",
                savedTabs.writes.all { write ->
                    write.none {
                        "secret" in
                            it.url
                    }
                },
            )
            assertTrue(savedTabs.state.value.none { "secret" in it.url || "secret" in it.title })
            assertTrue("no private history: ${history.writes}", history.writes.none { "secret" in it })
            assertNull(privateSession.saveState())
            assertTrue(thumbnailDirectory.listFiles().orEmpty().isEmpty())
        }

    @Test
    fun closingTheLastPrivateTabEndsPrivateBrowsing() =
        runTest {
            start()
            controller.submit("regular.example", SEARCH)
            val regular = active.id
            controller.switchPrivateMode(true)
            val first = active.id
            controller.submit("secret.example", SEARCH)
            val second = controller.openTab("https://secret.example/two")

            controller.closeTab(second)
            assertTrue(state.isPrivate)
            assertEquals(first, state.activeTabId)

            controller.closeTab(first)
            assertFalse(state.isPrivate)
            assertTrue(state.privateTabs.isEmpty())
            assertEquals(regular, state.activeTabId)
            assertTrue(engine.sessions.filter { it.isPrivate }.all { it.isClosed })
        }

    @Test
    fun closingAllPrivateTabsReturnsToRegularBrowsing() =
        runTest {
            start()
            val regular = active.id
            controller.openTab("https://secret.example/one", isPrivate = true)
            controller.openTab("https://secret.example/two", isPrivate = true)
            assertEquals(2, state.privateTabs.size)

            controller.closeAllPrivateTabs()
            assertFalse(state.isPrivate)
            assertTrue(state.privateTabs.isEmpty())
            assertEquals(regular, state.activeTabId)
            assertTrue(engine.sessions.filter { it.isPrivate }.all { it.isClosed })
        }

    @Test
    fun switchingModesReturnsToEachSetsActiveTab() =
        runTest {
            start()
            val regular = active.id
            controller.switchPrivateMode(true)
            val private = active.id
            assertTrue(active.isPrivate)
            assertNotEquals(regular, private)

            controller.switchPrivateMode(false)
            assertEquals(regular, state.activeTabId)
            controller.switchPrivateMode(true)
            assertEquals(private, state.activeTabId)
            assertEquals(1, state.privateTabs.size)
        }

    // History

    @Test
    fun regularVisitsAreRecordedWithTheirTitles() =
        runTest {
            start()
            controller.submit("example.com", SEARCH)
            engine.session.finishLoading(title = "Example")
            controller.openTab()
            controller.submit("about:blank", SEARCH)
            settle()

            assertEquals(listOf("visit https://example.com", "title https://example.com Example"), history.writes)
            assertEquals(
                "Example",
                history.state.value
                    .single()
                    .title,
            )
        }

    @Test
    fun privateVisitsAreNeverRecorded() =
        runTest {
            start()
            controller.openTab("https://secret.example/", isPrivate = true)
            engine.session.finishLoading(title = "Secret")
            settle()
            assertTrue(history.writes.isEmpty())
        }

    // Links for other apps

    @Test
    fun aLinkForAnotherAppWaitsForTheScreenAndFallsBackToTheTab() =
        runTest {
            start()
            controller.submit("news.example", SEARCH)
            val tab = active.id
            val link = link("https://video.example/watch", fallback = "https://video.example/watch")
            engine.session.followExternalLink(link)
            runCurrent()

            val request = controller.pendingAppLink.value!!
            assertEquals(AppLinkRequest(tab, isPrivate = false, link, pageUrl = "https://news.example"), request)

            controller.finishAppLink(request, opened = false)
            assertNull(controller.pendingAppLink.value)
            assertEquals("https://video.example/watch", engine.session.loadedUrls.last())
            assertSame("still the page's link", engine.session, engine.session.linkedFrom)
        }

    @Test
    fun anAppLinksFallbackIsNotOneOfThePageShowingByThen() =
        runTest {
            start()
            controller.openTab("https://secret.example/", isPrivate = true)
            val session = engine.session
            session.followExternalLink(link("intent://video", fallback = "https://video.example/watch"))
            runCurrent()
            val request = controller.pendingAppLink.value!!
            session.sendTo("https://video.example/")
            controller.finishAppLink(request, opened = false)
            assertEquals("https://video.example/watch", session.loadedUrls.last())
            assertTrue(session.isLink)
            assertNull(session.linkedFrom)
        }

    @Test
    fun anOpenedAppLinkLeavesTheTabAsItWas() =
        runTest {
            start()
            controller.submit("news.example", SEARCH)
            engine.session.followExternalLink(link("mailto:someone@example.com", fallback = null))
            runCurrent()
            controller.finishAppLink(controller.pendingAppLink.value!!, opened = true)
            assertEquals(listOf("https://news.example"), engine.session.loadedUrls)
        }

    @Test
    fun aPrivateTabsAppLinkIsMarkedForConfirmation() =
        runTest {
            start()
            controller.openTab("https://secret.example/", isPrivate = true)
            engine.session.followExternalLink(link("mailto:someone@example.com", fallback = null))
            runCurrent()
            assertTrue(controller.pendingAppLink.value!!.isPrivate)
        }

    @Test
    fun aBackgroundTabCannotSendTheUserToAnotherApp() =
        runTest {
            start()
            controller.submit("news.example", SEARCH)
            val background = engine.session
            controller.openTab("https://other.example/")
            background.followExternalLink(link("market://details?id=x", fallback = null))
            runCurrent()
            assertNull(controller.pendingAppLink.value)
        }

    // Thumbnails

    @Test
    fun aRegularTabsPictureIsAFileThatGoesWithTheTab() =
        runTest {
            start()
            controller.submit("example.com", SEARCH)
            val tab = active.id
            engine.session.thumbnail = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            engine.session.finishLoading()
            settle()

            val file = File(thumbnailDirectory, "$tab.webp")
            assertTrue(file.exists())
            assertEquals(
                file.path,
                savedTabs.state.value
                    .single { it.id == tab }
                    .thumbnailPath,
            )

            controller.closeTab(tab)
            controller.forgetClosedTabs()
            settle()
            assertFalse(file.exists())
        }

    @Test
    fun leavingTheAppKeepsThePageAsItWasLeft() =
        runTest {
            start()
            controller.submit("example.com", SEARCH)
            engine.session.finishLoading()
            settle()
            val before = engine.session.thumbnailCaptures

            controller.onLeaving()
            assertEquals("while the page is still on screen", before + 1, engine.session.thumbnailCaptures)
            assertEquals(1, engine.session.stateFlushes)

            controller.onBackground()
            settle()
            assertEquals("its surface is gone by then", before + 1, engine.session.thumbnailCaptures)
        }

    @Test
    fun aPageThatHasNotPaintedKeepsTheTabsLastPicture() =
        runTest {
            val file = File(thumbnailDirectory, "one.webp").apply { writeText("last time") }
            start(saved("one", active = true))
            engine.session.thumbnail = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            controller.onLeaving()
            settle()
            assertEquals("last time", file.readText())

            engine.session.finishLoading()
            settle()
            assertTrue(file.readText() != "last time")
        }

    @Test
    fun aPageThatPaintsAfterLoadingStillGetsItsPicture() =
        runTest {
            start()
            controller.submit("example.com", SEARCH)
            engine.session.update { it.copy(isLoading = false) }
            settle()
            assertEquals(0, engine.session.thumbnailCaptures)

            engine.session.paint()
            settle()
            assertEquals(1, engine.session.thumbnailCaptures)
        }

    @Test
    fun aPrivateTabsPictureNeverTouchesTheDisk() =
        runTest {
            start()
            val id = controller.openTab("https://secret.example/", isPrivate = true)
            engine.session.thumbnail = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            engine.session.finishLoading()
            settle()

            assertEquals(1, engine.session.thumbnailCaptures)
            assertTrue(thumbnailDirectory.listFiles().orEmpty().isEmpty())
            controller.closeTab(id)
            assertTrue(thumbnailDirectory.listFiles().orEmpty().isEmpty())
        }

    private fun link(
        uri: String,
        fallback: String?,
    ) = ExternalLink(uri, Intent(Intent.ACTION_VIEW, Uri.parse(uri)), fallback)
}
