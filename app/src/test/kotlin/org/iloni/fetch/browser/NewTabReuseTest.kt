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
import org.iloni.fetch.core.data.settings.SearchEngines
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.engine.EngineSessionState.Companion.ABOUT_BLANK
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.LayoutTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Asking for a new tab with one open already (spec: New tab page), and what still opens its own. */
@RunWith(AndroidJUnit4::class)
class NewTabReuseTest {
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
        url: String = "https://$id.example/",
        active: Boolean = false,
        state: String? = null,
    ) = SavedTab(id, url, id, 0, active, state, null, 0)

    private fun open(
        name: String,
        isPrivate: Boolean = false,
    ): Pair<String, FakeEngineSession> {
        val id = controller.openTab("https://$name.example/", isPrivate = isPrivate)
        return id to engine.session.also { it.finishLoading(title = name) }
    }

    private val state get() = controller.tabs.value

    private fun ids(isPrivate: Boolean = false) = state.tabsOf(isPrivate).map { it.id }

    // The one that is open

    @Test
    fun theNewTabPageThatIsOpenShowsAgainAtTheEnd() =
        runTest {
            start(saved("one"), saved("blank", url = ""), saved("two", active = true))
            assertEquals("blank", controller.openNewTabPage())
            assertEquals(listOf("one", "two", "blank"), ids())
            assertEquals("blank", state.activeTabId)
            settle()
            assertEquals("and is saved there", listOf("one", "two", "blank"), savedTabs.state.value.map { it.id })
            assertEquals(
                "blank",
                savedTabs.state.value
                    .single { it.isActive }
                    .id,
            )
        }

    @Test
    fun withoutOneANewTabOpensAtTheEnd() =
        runTest {
            start(saved("one", active = true), saved("two"))
            val opened = controller.openNewTabPage()
            assertEquals(listOf("one", "two", opened), ids())
            assertEquals(opened, state.activeTabId)
            assertTrue(state.activeTab!!.isBlank)
        }

    @Test
    fun theOneOnScreenStaysWhereItIs() =
        runTest {
            start(saved("one"), saved("blank", url = "", active = true), saved("two"), saved("other", url = ""))
            repeat(2) { assertEquals("blank", controller.openNewTabPage()) }
            assertEquals(listOf("one", "blank", "two", "other"), ids())
        }

    @Test
    fun ofSeveralTheLastIsShownAndTheOthersStay() =
        runTest {
            start(saved("a", url = ""), saved("one", active = true), saved("b", url = ABOUT_BLANK), saved("two"))
            assertEquals("b", controller.openNewTabPage())
            assertEquals(listOf("a", "one", "two", "b"), ids())
        }

    @Test
    fun regularAndPrivateTabsEachHaveTheirOwn() =
        runTest {
            start(saved("blank", url = ""), saved("one", active = true))
            val secret = controller.openNewTabPage(isPrivate = true)
            assertTrue(state.isPrivate)
            assertTrue(state.find(secret)!!.isPrivate)
            assertEquals(2, state.normalTabs.size)

            open("secret", isPrivate = true)
            assertEquals(secret, controller.openNewTabPage())
            assertEquals(secret, ids(isPrivate = true).last())

            // From either set to the other's.
            assertEquals("blank", controller.openNewTabPage(isPrivate = false))
            assertFalse(state.isPrivate)
            assertEquals(secret, controller.openNewTabPage(isPrivate = true))
            assertEquals(2, state.privateTabs.size)
            assertEquals(2, state.normalTabs.size)
        }

    // What counts as one

    @Test
    fun oneTheAddressBarWasReadyInIsStillNew() =
        runTest {
            start()
            val blank = state.activeTabId!!
            val session = controller.openSession()
            open("one")
            assertEquals(blank, controller.openNewTabPage())
            assertSame("its session goes on", session, controller.session.value)
        }

    @Test
    fun oneWithAnAddressOnItsWayIsNot() =
        runTest {
            start()
            val asked = state.activeTabId!!
            (controller.openSession() as FakeEngineSession).reportsLoads = false
            assertTrue(controller.submit("one.example", SEARCH))
            assertTrue("the engine has said nothing yet", state.activeTab!!.isBlank)

            val opened = controller.openNewTabPage()
            assertNotEquals(asked, opened)
            assertEquals(opened, controller.openNewTabPage())
        }

    @Test
    fun aLinkWaitingInTheBackgroundIsNot() =
        runTest {
            start()
            val (one, _) = open("one")
            controller.closeTabs(ids() - one)
            controller.openLinkInNewTab("https://link.example/")
            controller.openNewTabPage()
            assertEquals(3, state.normalTabs.size)
        }

    @Test
    fun oneWhoseFirstPageFailedKeepsItsAddress() =
        runTest {
            start()
            controller.submit("offline.example", SEARCH)
            // The engine reports the page it started, and that it stopped.
            engine.session.update { it.copy(isLoading = false) }
            controller.openNewTabPage()
            assertEquals(listOf("https://offline.example", ""), state.normalTabs.map { it.url })
        }

    @Test
    fun aBlankPageWithSomewhereToGoIsNot() =
        runTest {
            start()
            val back = state.activeTabId!!
            controller.submit("one.example", SEARCH)
            engine.session.loadUrl(ABOUT_BLANK)
            assertTrue(state.activeTab!!.isBlank)
            assertNotEquals("it can go back", back, controller.openNewTabPage())

            controller.closeTabs(ids())
            val forward = state.activeTabId!!
            controller.submit(ABOUT_BLANK, SEARCH)
            engine.session.loadUrl("https://one.example/")
            engine.session.goBack()
            engine.session.finishLoading()
            assertTrue(state.activeTab!!.isBlank)
            assertNotEquals("it can go forward", forward, controller.openNewTabPage())
        }

    @Test
    fun aRestoredOneIsUnlessItsHistoryComesWithIt() =
        runTest {
            start(
                saved("blank", url = ""),
                saved(
                    "history",
                    url = ABOUT_BLANK,
                    state = "fake-session-state:1\n0\n$ABOUT_BLANK\nhttps://a.example/",
                ),
                saved("one", active = true),
            )
            assertEquals("blank", controller.openNewTabPage())
            controller.closeTab("blank")
            controller.selectTab("one")
            assertNotEquals("history", controller.openNewTabPage())
        }

    @Test
    fun oneThatWasUsedIsStillNewInTheNextProcess() =
        runTest {
            start()
            // The engine has a state for a page it shows nothing of.
            controller.openSession().loadUrl(ABOUT_BLANK)
            engine.session.finishLoading()
            val blank = state.activeTabId!!
            open("one")
            settle()
            restart()
            assertEquals(blank, controller.openNewTabPage())
        }

    @Test
    fun aSuspendedOneIsStillNewAndOneWithHistoryIsNot() =
        runTest {
            for (isPrivate in listOf(false, true)) {
                start()
                val blank = controller.openTab(isPrivate = isPrivate)
                controller.openSession().loadUrl(ABOUT_BLANK)
                engine.session.finishLoading()
                val used = engine.session
                val (left, session) = open("left", isPrivate)
                session.loadUrl(ABOUT_BLANK)
                session.finishLoading()
                open("one", isPrivate)
                controller.closeTabs(ids(isPrivate) - setOf(blank, left, state.activeTabId!!))
                controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
                settle()
                assertTrue(used.isClosed && session.isClosed)

                assertEquals(blank, controller.openNewTabPage())
                controller.closeTab(blank)
                assertNotEquals(left, controller.openNewTabPage())
                controller.selectTab(left)
                assertTrue(
                    "nothing of it is lost",
                    controller.session.value!!
                        .state.value.canGoBack,
                )
                controller.closeAllPrivateTabs()
            }
        }

    // Where the user put it

    @Test
    fun oneInAGroupStaysThere() =
        runTest {
            start(saved("one", active = true), saved("blank", url = ""), saved("two"))
            val group = controller.groupTabs(listOf("blank"), "Later", TabGroupColor.Teal)!!
            controller.toggleGroup(group)

            val opened = controller.openNewTabPage()
            assertEquals(listOf("one", "blank", "two", opened), ids())
            assertNull(state.activeTab!!.groupId)
            assertEquals("the group is as it was", group, state.find("blank")!!.groupId)

            controller.selectTab("one")
            assertEquals("the one outside is the one to show", opened, controller.openNewTabPage())

            controller.selectTab("blank")
            assertEquals("on screen it is as good as any", "blank", controller.openNewTabPage())
            assertEquals(group, state.activeTab!!.groupId)
        }

    @Test
    fun theOtherPanesNewTabPageTakesTheFocus() =
        runTest {
            start(saved("one", active = true), saved("blank", url = ""), saved("two"))
            controller.onTierChanged(LayoutTier.Expanded)
            controller.openInSplit("blank", SplitSlot.Second)
            controller.selectTab("one")
            val pair = state.split

            assertEquals("blank", controller.openNewTabPage())
            assertEquals("the panes stay", pair, state.split)
            assertEquals(listOf("one", "blank", "two"), ids())
        }

    @Test
    fun aPairOutOfSightStaysTogether() =
        runTest {
            start(saved("one", active = true), saved("blank", url = ""), saved("two"))
            controller.onTierChanged(LayoutTier.Expanded)
            controller.openInSplit("blank", SplitSlot.Second)
            controller.selectTab("two")

            val opened = controller.openNewTabPage()
            assertNotEquals("blank", opened)
            assertNull("a new tab shows alone", state.split)
            controller.selectTab("one")
            assertEquals("blank", state.pairedTab?.id)
        }

    // Closing, and back

    @Test
    fun oneThatIsClosingIsNeverShown() =
        runTest {
            start(saved("blank", url = "", active = true))
            val opened = controller.openNewTabPage(closing = setOf("blank"))
            assertNotEquals("blank", opened)
            controller.closeTabs(listOf("blank"))
            assertEquals("exactly one is left", listOf(opened), ids())
        }

    @Test
    fun itForgetsWhatOpenedItOnce() =
        runTest {
            start()
            val (one, session) = open("one")
            session.openInNewTab(ABOUT_BLANK)
            runCurrent()
            val popup = state.activeTabId!!
            assertEquals(TabBack.ReturnToOpener, state.backFromFirstPage)
            controller.closeTabs(ids() - setOf(one, popup))
            controller.selectTab(one)

            assertEquals(popup, controller.openNewTabPage())
            assertNull(state.backFromFirstPage)
            assertNull(controller.backFromFirstPage())
        }

    // What opens its own

    @Test
    fun everythingWithAPlaceToGoStillOpensItsOwnTab() =
        runTest {
            start(saved("blank", url = ""), saved("one", active = true))
            controller.onTierChanged(LayoutTier.Expanded)
            val opens: List<Pair<String, () -> Unit>> =
                listOf(
                    "an address" to { controller.openTab("https://a.example/") },
                    "another app's link" to { controller.openFromApp("https://b.example/") },
                    "a link in the background" to { controller.openLinkInNewTab("https://c.example/") },
                    "a link beside the page" to { controller.openLinkInSplit("https://d.example/") },
                    "a link for a new window" to { engine.session.openInNewTab("https://e.example/") },
                    "a kept preview" to {
                        controller.peekAt("https://f.example/")
                        controller.promotePeek()
                    },
                )
            for ((what, open) in opens) {
                val before = state.normalTabs.size
                open()
                runCurrent()
                assertEquals(what, before + 1, state.normalTabs.size)
                assertTrue(what, state.find("blank")!!.isBlank)
            }
        }

    @Test
    fun switchingToPrivateTabsAndSplittingTheOnlyTabStillOpenTheirs() =
        runTest {
            start(saved("one", active = true))
            controller.onTierChanged(LayoutTier.Expanded)
            assertTrue(controller.openInSplit("one", SplitSlot.First))
            assertEquals(2, state.normalTabs.size)
            assertTrue(state.pairedTab!!.isBlank)

            controller.switchPrivateMode(isPrivate = true)
            assertEquals(1, state.privateTabs.size)
        }

    private companion object {
        val SEARCH = SearchEngines.DuckDuckGo.searchTemplate
    }
}
