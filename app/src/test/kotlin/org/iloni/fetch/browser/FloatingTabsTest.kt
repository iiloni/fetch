package org.iloni.fetch.browser

import android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
import android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSavedTabRepository
import org.iloni.fetch.testing.solidIcon
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.testing.testBrowserController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A tab in a window over the others (spec: Floating tabs): what it floats over, who has the focus, and what ends it. */
@RunWith(AndroidJUnit4::class)
class FloatingTabsTest {
    private val engine = FakeBrowserEngine()
    private val savedTabs = FakeSavedTabRepository()
    private val thumbnailDirectory = temporaryDirectory()
    private lateinit var controller: BrowserController

    private fun TestScope.start() {
        val io = StandardTestDispatcher(testScheduler)
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                savedTabs = savedTabs,
                thumbnails = TabThumbnailStore(thumbnailDirectory, io = io),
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
        parentId: String? = null,
    ): Pair<String, FakeEngineSession> {
        val id = controller.openTab("https://$name.example/", isPrivate = isPrivate, parentId = parentId)
        return id to engine.session.also { it.finishLoading(title = name) }
    }

    private fun float(id: String) = controller.floatTab(id, ScreenSide.Left)

    private val state get() = controller.tabs.value

    // Floating a tab

    @Test
    fun theTabOnScreenFloatsOverTheOneShownBeforeIt() =
        runTest {
            start()
            val (one, first) = open("one")
            open("two")
            val (three, third) = open("three")
            controller.selectTab(one)
            controller.selectTab(three)

            val place = state.tabs.indexOfFirst { it.id == three }

            assertTrue(float(three))
            assertEquals(FloatingTab(three, ScreenSide.Left, hasFocus = true), state.floating)
            assertEquals(one, state.stageTabId)
            assertEquals("the window has the focus", three, state.activeTabId)
            assertSame(third, controller.session.value)
            assertSame(third, controller.floatingSession.value)
            assertSame(first, controller.stageSession.value)
            assertNull(controller.pairedSession.value)
            assertEquals("it stays where it is among the tabs", place, state.tabs.indexOfFirst { it.id == three })
            assertEquals("nothing loads again", 1, third.loadedUrls.size)
        }

    @Test
    fun theOnlyTabFloatsOverANewOne() =
        runTest {
            start()
            controller.closeTabs(state.tabs.map { it.id })
            val (one, _) = open("one")
            controller.closeTabs(state.tabs.map { it.id } - one)

            assertTrue(float(one))
            assertEquals(2, state.tabs.size)
            assertTrue(state.stageTab!!.isBlank)
            assertNull(controller.stageSession.value)
        }

    @Test
    fun aTabInTheBackgroundFloatsOverWhatIsOnScreen() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, second) = open("two")

            assertTrue(float(one))
            assertEquals(two, state.stageTabId)
            assertSame(first, controller.session.value)
            assertSame(second, controller.stageSession.value)
        }

    @Test
    fun aNewTabPageHasNothingToFloat() =
        runTest {
            start()
            open("one")
            val blank = controller.openNewTabPage()
            assertFalse(state.canFloat(blank))
            assertFalse(float(blank))
            assertNull(state.floating)
        }

    @Test
    fun floatingAPaneGivesTheOtherOneTheStage() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            controller.openInSplit(one, SplitSlot.First)
            open("three")
            controller.selectTab(one)

            float(one)
            assertEquals(two, state.stageTabId)
            assertNull(state.split)
            assertNull("nor does the pair wait", state.normalSplit)
        }

    @Test
    fun floatingATabOfAWaitingPairEndsThePairAndLeavesTheStage() =
        runTest {
            start()
            val (one, _) = open("one")
            open("two")
            controller.openInSplit(one, SplitSlot.First)
            val (three, _) = open("three")
            assertNotNull(state.normalSplit)

            float(one)
            assertEquals(three, state.stageTabId)
            assertNull(state.normalSplit)
        }

    @Test
    fun floatingAnotherTabReturnsTheFirstToTheTabs() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            val (three, _) = open("three")
            float(one)
            controller.flipFloating()

            float(two)
            assertEquals(two, state.floating?.tabId)
            assertEquals("where the last one stood", ScreenSide.Right, state.floating?.side)
            assertEquals(three, state.stageTabId)
            assertFalse(state.isOnScreen(one))
            assertNotNull("still open", state.find(one))
        }

    @Test
    fun theTabChosenToFloatOverComesUpWithTheFocus() =
        runTest {
            start()
            val (one, first) = open("one")
            open("two")
            val (three, third) = open("three")

            assertTrue(controller.floatOver(three, over = one, side = ScreenSide.Left))
            assertEquals(FloatingTab(three, ScreenSide.Left, hasFocus = false), state.floating)
            assertEquals(one, state.stageTabId)
            assertEquals(one, state.activeTabId)
            assertSame(first, controller.session.value)
            assertSame(third, controller.floatingSession.value)
        }

    @Test
    fun theFloatingTabCanBeTheOneToFloatOver() =
        runTest {
            start()
            val (one, _) = open("one")
            open("two")
            val (three, _) = open("three")
            float(one)
            controller.flipFloating()
            controller.selectTab(three)

            assertTrue(controller.floatOver(three, over = one, side = ScreenSide.Left))
            assertEquals(one, state.stageTabId)
            assertEquals(three, state.floating?.tabId)
            assertEquals("where it was asked to", ScreenSide.Left, state.floating?.side)
        }

    @Test
    fun onlyAPageAloneOnTheStageFloatsOverAChosenTab() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            val (secret, _) = open("secret", isPrivate = true)
            controller.selectTab(two)

            assertFalse("not the page on screen", controller.floatOver(one, over = two, side = ScreenSide.Left))
            assertFalse("over itself", controller.floatOver(two, over = two, side = ScreenSide.Left))
            assertFalse("over a private one", controller.floatOver(two, over = secret, side = ScreenSide.Left))
            val (three, _) = open("three")
            controller.openInSplit(three, SplitSlot.Second)
            assertFalse("a pane", controller.floatOver(three, over = one, side = ScreenSide.Left))
            assertNull(state.floating)
        }

    @Test
    fun aTabLetGoAtASideFloatsThereWhereverTheLastOneStood() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            open("three")
            float(one)

            assertTrue(controller.dropInWindow(two, ScreenSide.Right))
            assertEquals(FloatingTab(two, ScreenSide.Right, hasFocus = true), state.floating)
            controller.parkFloating()
            assertTrue("its own chip", controller.dropInWindow(two, ScreenSide.Left))
            assertEquals(FloatingTab(two, ScreenSide.Left, hasFocus = true), state.floating)
            assertTrue(controller.dropInWindow(two, ScreenSide.Left))
            assertEquals(ScreenSide.Left, state.floating?.side)
        }

    @Test
    fun eachSetHasAFloatingTabOfItsOwn() =
        runTest {
            start()
            val (one, _) = open("one")
            open("two")
            float(one)
            val (secret, session) = open("secret", isPrivate = true)
            assertNull("it never shows over the other set", state.floating)
            assertFalse(state.isOnScreen(one))
            assertNull(controller.floatingSession.value)

            open("other", isPrivate = true)
            float(secret)
            assertSame(session, controller.floatingSession.value)

            controller.switchPrivateMode(false)
            assertEquals(one, state.floating?.tabId)
            assertTrue(state.isOnScreen(one))
            assertFalse(state.isOnScreen(secret))
            settle()
            assertFalse(savedTabs.state.value.any { it.id == secret })

            controller.closeAllPrivateTabs()
            assertNull(state.privateFloating)
        }

    // Focus

    @Test
    fun choosingTabsMovesTheFocusAndNeverPutsTheFloatingOneOnTheStage() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, _) = open("two")
            val (three, third) = open("three")
            float(one)

            controller.selectTab(three)
            assertEquals(three, state.activeTabId)
            assertEquals("the window stays", one, state.floatingOut?.tabId)
            assertSame(third, controller.session.value)
            assertSame(first, controller.floatingSession.value)

            controller.selectTab(two)
            assertEquals(two, state.stageTabId)

            controller.selectTab(one)
            assertEquals(one, state.activeTabId)
            assertEquals(two, state.stageTabId)
            assertSame(first, controller.session.value)

            controller.reload()
            assertEquals("the bar acts on the page with the focus", 1, first.reloads)
        }

    @Test
    fun touchingTheWindowLeavesASplitViewUnderIt() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            val (three, _) = open("three")
            controller.openInSplit(two, SplitSlot.First)
            val pair = state.split
            float(one)
            assertEquals(pair, state.split)
            assertEquals(three, state.pairedTab?.id)
            assertEquals(two, state.stageTabId)
        }

    @Test
    fun theNextTabIsNeverTheFloatingOne() =
        runTest {
            start()
            controller.closeTabs(state.tabs.map { it.id })
            val (one, _) = open("one")
            val (two, _) = open("two")
            val (three, _) = open("three")
            controller.closeTabs(state.tabs.map { it.id } - setOf(one, two, three))
            float(two)
            assertEquals(three, state.stageTabId)

            assertTrue("counted from the stage", controller.selectAdjacentTab(-1))
            assertEquals(one, state.activeTabId)
            assertFalse(controller.selectAdjacentTab(-1))
            controller.selectAdjacentTab(1)
            controller.closeTab(three)
            assertEquals(one, state.stageTabId)
            assertEquals(two, state.floating?.tabId)
        }

    @Test
    fun aNewTabIsNeverTheFloatingOneThatWentBackToItsFirstPage() =
        runTest {
            start()
            val (one, session) = open("one")
            open("two")
            float(one)
            session.loadUrl("about:blank")
            session.finishLoading()

            val id = controller.openNewTabPage()
            assertFalse(id == one)
            assertEquals(id, state.stageTabId)
        }

    // Its window

    @Test
    fun parkedItIsATabInTheBackground() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, second) = open("two")
            float(one)
            settle()
            val drawn = first.thumbnailCaptures
            first.thumbnail = solidIcon(Color.RED)

            controller.parkFloating()
            assertTrue(state.floating!!.isParked)
            assertEquals(two, state.activeTabId)
            assertFalse(state.isOnScreen(one))
            assertNull(controller.floatingSession.value)
            assertSame(second, controller.session.value)
            settle()
            assertEquals("its picture is a copy of the screen's", drawn, first.thumbnailCaptures)
            assertTrue(controller.tabThumbnails.has(one))

            controller.showFloating()
            assertEquals(one, state.activeTabId)
            assertSame(first, controller.floatingSession.value)
        }

    @Test
    fun chosenAmongTheTabsAParkedOneComesOut() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            float(one)
            controller.parkFloating()
            controller.selectTab(one)
            assertEquals(FloatingTab(one, ScreenSide.Left, hasFocus = true), state.floating)
            assertEquals(two, state.stageTabId)
        }

    @Test
    fun expandedItIsTheStageAndAPairUnderItWaits() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            open("three")
            controller.openInSplit(two, SplitSlot.First)
            val pair = state.split
            float(one)

            controller.fillWithFloating()
            assertNull(state.floating)
            assertEquals(one, state.stageTabId)
            assertNull(state.split)
            assertEquals(pair, state.normalSplit)
        }

    @Test
    fun itsWindowGoesIntoAPane() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, _) = open("two")
            float(one)

            assertTrue(controller.openInSplit(one, SplitSlot.First))
            assertEquals(SplitPair(one, two), state.split)
            assertNull(state.floating)
            assertEquals(one, state.activeTabId)
            assertEquals("nothing loads again", 1, first.loadedUrls.size)
        }

    @Test
    fun chosenForSplitViewItLeavesItsWindow() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            open("three")
            float(one)
            assertTrue(controller.openPair(two, one))
            assertNull(state.floating)
            assertEquals(SplitPair(two, one), state.split)
        }

    @Test
    fun putBackAmongTheTabsItStaysOpen() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            float(one)
            controller.parkFloating()
            controller.unfloat()
            assertNull(state.floating)
            assertNotNull(state.find(one))
            assertEquals(two, state.activeTabId)
        }

    @Test
    fun withoutRoomItWaitsAndIsBackWithIt() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, second) = open("two")
            float(one)

            controller.onRoomToFloat(false)
            assertEquals(two, state.activeTabId)
            assertNull(controller.floatingSession.value)
            assertSame(second, controller.session.value)
            assertFalse("nor can another float", float(two))

            controller.onRoomToFloat(true)
            assertEquals(one, state.activeTabId)
            assertSame(first, controller.floatingSession.value)

            controller.onRoomToFloat(false)
            controller.selectTab(one)
            assertEquals("chosen then, it fills the screen", one, state.stageTabId)
            assertNull(state.floating)
        }

    // Links and Back

    @Test
    fun aLinkItOpensComesUpOnTheStageAndBackLeadsToTheWindow() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            float(one)
            val (article, _) = open("article", parentId = one)
            assertEquals(article, state.activeTabId)
            assertEquals("the window stays", one, state.floatingOut?.tabId)

            controller.parkFloating()
            assertEquals(TabBack.ReturnToOpener, controller.backFromFirstPage())
            assertEquals("brought out if it was parked", one, state.floatingOut?.tabId)
            assertEquals(one, state.activeTabId)
            assertEquals("over the tab shown last", two, state.stageTabId)
            assertNull(state.find(article))
        }

    @Test
    fun aLinkBesideFromTheWindowOpensInTheOtherPaneAndLeavesTheFocus() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            float(one)
            assertTrue(controller.openLinkInSplit("https://three.example/"))
            assertEquals(two, state.split?.firstId)
            assertEquals(one, state.activeTabId)
        }

    @Test
    fun backNeverClosesIt() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two", parentId = one)
            float(two)
            assertNull(state.backFromFirstPage)
            assertNull(controller.backFromFirstPage())
            assertEquals(two, state.floating?.tabId)
        }

    // Closing

    @Test
    fun closedItComesBackAsAnOrdinaryTab() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            float(one)

            controller.closeTab(one)
            assertNull(state.floating)
            assertEquals(two, state.activeTabId)

            controller.reopenTab()
            assertEquals("on screen, as it was", one, state.stageTabId)
            assertNull(state.floating)
        }

    @Test
    fun aTabThatWasPairedWithItComesBackAlone() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            open("three")
            controller.openPair(one, two)
            controller.closeTab(two)
            float(one)
            controller.reopenTab()
            assertEquals(one, state.floating?.tabId)
            assertNull(state.normalSplit)
        }

    @Test
    fun withTheLastOtherTabGoneItFillsTheScreen() =
        runTest {
            start()
            val (one, first) = open("one")
            open("two")
            float(one)
            controller.parkFloating()

            controller.closeTabs(state.tabs.map { it.id } - one)
            assertNull(state.floating)
            assertEquals(one, state.activeTabId)
            assertSame(first, controller.session.value)
        }

    @Test
    fun aPinnedOneGoesOnFloatingAndFillsTheScreenWhenCloseAllLeavesNothingUnderIt() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            val (three, _) = open("three")
            float(three)

            fun closeAll() = controller.closeTabs(state.normalTabs.closedByCloseAll(isPrivate = false).map { it.id })
            assertTrue(controller.pinTabs(listOf(three, two)))
            assertEquals("still in its window", three, state.floating?.tabId)
            closeAll()
            assertEquals(listOf(two, three), state.normalTabs.map { it.id })
            assertEquals("over the other pinned one", two, state.stageTabId)
            assertEquals(three, state.floating?.tabId)

            controller.unpinTabs(listOf(two))
            closeAll()
            assertEquals(listOf(three), state.normalTabs.map { it.id })
            assertEquals(three, state.stageTabId)
            assertNull(state.floating)
            assertNull(state.find(one))
        }

    @Test
    fun allClosedTogetherLeaveANewTab() =
        runTest {
            start()
            val (one, _) = open("one")
            open("two")
            float(one)
            controller.closeTabs(state.tabs.map { it.id })
            assertNull(state.floating)
            assertTrue(state.stageTab!!.isBlank)
        }

    // Memory and restarts

    @Test
    fun openItIsNeverSuspendedAndParkedItIsAfterTheOthers() =
        runTest {
            start()
            val (one, first) = open("one")
            val (_, second) = open("two")
            val (_, third) = open("three")
            open("four")
            for (session in listOf(first, second, third)) session.thumbnail = solidIcon(Color.RED)
            float(one)
            controller.onTrimMemory(TRIM_MEMORY_UI_HIDDEN)
            settle()
            assertFalse(first.isClosed)

            controller.parkFloating()
            controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
            settle()
            assertTrue(second.isClosed)
            assertTrue(third.isClosed)
            assertEquals("its handle stays, whatever became of its page", one, state.floating?.tabId)

            controller.showFloating()
            assertNotNull(controller.floatingSession.value)
        }

    @Test
    fun aParkedOneCountsAsShownLast() =
        runTest {
            start()
            val (one, first) = open("one")
            float(one)
            controller.parkFloating()
            val others = List(MemoryPressure.of(TRIM_MEMORY_UI_HIDDEN)!!.sessionsKept + 2) { open("tab$it").second }
            controller.onTrimMemory(TRIM_MEMORY_UI_HIDDEN)
            settle()
            assertFalse(first.isClosed)
            assertTrue(others.first().isClosed)
        }

    @Test
    fun whatIsSavedIsTheTabOnTheStage() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            float(one)
            settle()
            assertEquals(
                listOf(two),
                savedTabs.state.value
                    .filter { it.isActive }
                    .map { it.id },
            )
            assertTrue(savedTabs.state.value.any { it.id == one })
        }
}
