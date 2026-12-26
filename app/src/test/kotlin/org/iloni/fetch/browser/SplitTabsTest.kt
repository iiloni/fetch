package org.iloni.fetch.browser

import android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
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
import org.iloni.fetch.tier.LayoutTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Two tabs on screen (spec: Split view): what pairs, what has the focus, what ends it and what only has it wait. */
@RunWith(AndroidJUnit4::class)
class SplitTabsTest {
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

    private val state get() = controller.tabs.value

    @Test
    fun aTabOpensBesideTheActiveOneAndTakesTheFocus() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, second) = open("two")

            assertTrue(controller.openInSplit(one, SplitSlot.Second))
            assertEquals(SplitPair(two, one), state.split)
            assertEquals(one, state.activeTabId)
            assertSame(first, controller.session.value)
            assertSame(second, controller.pairedSession.value)
            assertEquals("nothing loads again", 1, first.loadedUrls.size)
        }

    @Test
    fun aPageLeavingEitherPaneHasItsPictureTaken() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, second) = open("two")
            val (three, _) = open("three")
            controller.selectTab(two)
            val leaves: List<() -> Unit> =
                listOf(
                    { controller.selectTab(three) },
                    { controller.openInSplit(three, SplitSlot.Second) },
                    { controller.openTab("https://new.example/") },
                    { controller.switchPrivateMode(true) },
                    { controller.exitSplit() },
                    { controller.onRoomForTwo(false) },
                )
            leaves.forEachIndexed { index, leave ->
                controller.onRoomForTwo(true)
                controller.selectTab(two)
                controller.exitSplit()
                controller.openInSplit(one, SplitSlot.First)
                assertEquals(two, state.pairedTab?.id)
                settle()
                val before = second.thumbnailCaptures
                leave()
                assertFalse(state.isOnScreen(two))
                assertEquals("way $index", before + 1, second.thumbnailCaptures)
            }
        }

    @Test
    fun selectingTheOtherPaneMovesTheFocusAndNothingElse() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, second) = open("two")
            controller.openInSplit(one, SplitSlot.First)
            val pair = state.split

            controller.selectTab(two)
            assertEquals(pair, state.split)
            assertSame(second, controller.session.value)
            assertSame(first, controller.pairedSession.value)

            controller.reload()
            assertEquals("the bar acts on the pane with the focus", 1, second.reloads)
            assertEquals(0, first.reloads)
        }

    @Test
    fun theActiveTabGoesToASideBesideTheOneShownBeforeIt() =
        runTest {
            start()
            val (one, _) = open("one")
            open("two")
            val (three, _) = open("three")
            controller.selectTab(one)
            controller.selectTab(three)

            assertTrue(controller.openInSplit(three, SplitSlot.Second))
            assertEquals(SplitPair(one, three), state.split)
            assertEquals(three, state.activeTabId)
        }

    @Test
    fun theOnlyTabGetsANewTabBesideIt() =
        runTest {
            start()
            val (one, _) = open("one")
            state.normalTabs.filter { it.id != one }.forEach { controller.closeTab(it.id) }

            assertTrue(controller.openInSplit(one, SplitSlot.First))
            assertEquals(2, state.normalTabs.size)
            assertEquals(one, state.split?.firstId)
            assertTrue(state.pairedTab!!.isBlank)
            assertNull("a new tab needs no engine session", controller.pairedSession.value)
        }

    @Test
    fun aThirdTabTakesThePlaceOfThePaneOnItsSideAndThatTabStaysOpen() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, _) = open("two")
            val (three, _) = open("three")
            controller.openInSplit(one, SplitSlot.First)
            controller.setSplitRatio(0.6f)

            assertTrue(controller.openInSplit(two, SplitSlot.First))
            assertEquals(SplitPair(two, three, 0.6f), state.split)
            assertNotNull(state.find(one))
            assertFalse(first.isClosed)
        }

    @Test
    fun aPaneDroppedOnTheOtherSideSwapsThemAndOnItsOwnDoesNothing() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            controller.openInSplit(one, SplitSlot.First)
            controller.setSplitRatio(0.3f)

            assertFalse(controller.openInSplit(one, SplitSlot.First))
            assertTrue(controller.openInSplit(one, SplitSlot.Second))
            assertEquals(two, state.split?.firstId)
            assertEquals("each keeps its width", 0.7f, state.split!!.ratio, 0.001f)

            controller.swapSplit()
            assertEquals(one, state.split?.firstId)
            assertEquals(one, state.activeTabId)
        }

    @Test
    fun anotherTabShowsAloneAndThePairIsBackWithEitherOfItsTabs() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            controller.openInSplit(one, SplitSlot.Second)
            val pair = state.split

            val (three, _) = open("three")
            assertNull(state.split)
            assertNull(controller.pairedSession.value)
            assertEquals(three, state.activeTabId)

            controller.selectTab(two)
            assertEquals(pair, state.split)
            assertEquals(one, state.pairedTab?.id)
        }

    @Test
    fun exitingKeepsTheTabAskedForAndTheOtherOpen() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, second) = open("two")
            controller.openInSplit(one, SplitSlot.First)

            controller.exitSplit(keep = two)
            assertNull(state.split)
            assertNull(state.normalSplit)
            assertEquals(two, state.activeTabId)
            assertNotNull(state.find(one))
            assertFalse(first.isClosed)
            assertFalse(second.isClosed)
        }

    @Test
    fun closingEitherPaneLeavesTheOtherOnScreen() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            open("three")
            controller.selectTab(two)
            controller.openInSplit(one, SplitSlot.First)

            controller.closeTab(one)
            assertEquals("its partner, not its neighbor", two, state.activeTabId)
            assertNull(state.normalSplit)

            val (four, _) = open("four")
            controller.openInSplit(two, SplitSlot.First)
            controller.closeTab(four)
            assertEquals(two, state.activeTabId)
            assertNull(state.normalSplit)
        }

    @Test
    fun aFoldKeepsThePairAndReloadsOrClosesNothing() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, second) = open("two")
            controller.openInSplit(one, SplitSlot.Second)
            controller.setSplitRatio(0.6f)
            val before = state
            settle()

            controller.onTierChanged(LayoutTier.Compact)
            assertEquals(before, state)
            assertSame(first, controller.session.value)
            assertSame(second, controller.pairedSession.value)
            for (session in listOf(first, second)) {
                assertFalse(session.isClosed)
                assertEquals(0, session.reloads + session.desktopReloads)
                assertEquals(1, session.loadedUrls.size)
            }
        }

    @Test
    fun withoutRoomForTwoTheFocusedTabShowsAloneAndThePairWaits() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, second) = open("two")
            controller.openInSplit(one, SplitSlot.Second)
            controller.setSplitRatio(0.6f)
            val pair = state.split
            settle()

            controller.onRoomForTwo(false)
            assertNull(state.split)
            assertNull(state.pairedTab)
            assertNull(controller.pairedSession.value)
            assertFalse(state.isOnScreen(two))
            assertEquals(one, state.activeTabId)
            assertSame(first, controller.session.value)
            assertNotNull(state.find(two))
            for (session in listOf(first, second)) {
                assertFalse(session.isClosed)
                assertEquals(0, session.reloads + session.desktopReloads)
                assertEquals(1, session.loadedUrls.size)
            }
            assertFalse("no room for two", controller.openInSplit(two, SplitSlot.First))
            assertFalse(controller.openPair(two, one))
            assertFalse(controller.openLinkInSplit("https://link.example/"))

            // The other one of the pair can be looked at meanwhile, and has the focus when both are back.
            controller.selectTab(two)
            controller.onRoomForTwo(true)
            assertEquals(pair, state.split)
            assertEquals(two, state.activeTabId)
            assertEquals(one, state.pairedTab?.id)
            assertSame(first, controller.pairedSession.value)
        }

    @Test
    fun aTabOfAWaitingPairClosesAndTheOtherTakesItsPlace() =
        runTest {
            start()
            val (one, _) = open("one")
            open("other")
            val (two, _) = open("two")
            controller.openInSplit(one, SplitSlot.First)
            controller.onRoomForTwo(false)
            controller.closeTab(one)
            assertEquals(two, state.activeTabId)
            assertNull(state.normalSplit)
        }

    @Test
    fun twoChosenTabsOpenInTheOrderTheyWereChosen() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, second) = open("two")
            val (three, _) = open("three")
            controller.openInSplit(two, SplitSlot.First)
            val order = state.normalTabs

            assertTrue(controller.openPair(two, one))
            assertEquals("in the place of the pair there was", SplitPair(two, one), state.split)
            assertEquals("the first has the focus", two, state.activeTabId)
            assertSame(second, controller.session.value)
            assertEquals("no tab moves", order, state.normalTabs)
            assertNotNull(state.find(three))
        }

    @Test
    fun twoChosenPrivateTabsBringTheirSetWithThem() =
        runTest {
            start()
            val (regular, _) = open("regular")
            val (one, _) = open("one", isPrivate = true)
            val (two, _) = open("two", isPrivate = true)
            controller.switchPrivateMode(false)

            assertFalse("never one of each", controller.openPair(regular, one))
            assertFalse(controller.openPair(one, one))
            assertTrue(controller.openPair(one, two))
            assertTrue(state.isPrivate)
            assertEquals(SplitPair(one, two), state.split)
            assertNull(state.normalSplit)
        }

    @Test
    fun regularAndPrivateTabsAreNeverSideBySide() =
        runTest {
            start()
            val (regular, _) = open("regular")
            open("other")
            controller.openInSplit(regular, SplitSlot.First)
            val pair = state.normalSplit

            val (secret, _) = open("secret", isPrivate = true)
            assertNull(state.split)
            assertFalse(controller.openInSplit(regular, SplitSlot.First))
            open("hidden", isPrivate = true)
            assertTrue(controller.openInSplit(secret, SplitSlot.First))
            assertTrue(state.pairedTab!!.isPrivate)
            assertEquals("each set has its own", pair, state.normalSplit)

            controller.closeAllPrivateTabs()
            assertNull(state.privateSplit)
            assertEquals(pair, state.split)
        }

    @Test
    fun nothingOfAPrivateSplitIsWrittenToDisk() =
        runTest {
            start()
            val (one, first) = open("one", isPrivate = true)
            val (_, second) = open("two", isPrivate = true)
            first.thumbnail = solidIcon(Color.RED)
            second.thumbnail = solidIcon(Color.BLUE)
            controller.openInSplit(one, SplitSlot.First)
            controller.refreshActiveThumbnail()
            controller.onLeaving()
            controller.onBackground()
            settle()

            assertTrue(first.thumbnailCaptures > 0 && second.thumbnailCaptures > 0)
            assertEquals(
                emptyList<String>(),
                thumbnailDirectory
                    .walk()
                    .filter { it.isFile }
                    .map { it.name }
                    .toList(),
            )
            assertTrue(savedTabs.state.value.none { "one.example" in it.url || "two.example" in it.url })
        }

    @Test
    fun aLinkOpensInTheOtherPaneAndTheFocusStays() =
        runTest {
            start()
            val (one, first) = open("one")
            assertTrue(controller.openLinkInSplit("https://link.example/"))
            val beside = state.pairedTab!!
            assertEquals("https://link.example/", beside.url)
            assertEquals(SplitPair(one, beside.id), state.split)
            assertSame(first, controller.session.value)
            assertEquals(listOf("https://link.example/"), engine.session.loadedUrls)

            // The next one takes that pane's place; from the other pane, it opens on the left.
            controller.openLinkInSplit("https://next.example/")
            assertEquals("https://next.example/", state.pairedTab?.url)
            assertNotNull(state.find(beside.id))
            controller.selectTab(state.pairedTab!!.id)
            controller.openLinkInSplit("https://back.example/")
            assertEquals("https://back.example/", state.find(state.split!!.firstId)?.url)

            assertFalse(controller.openLinkInSplit("mailto:someone@example.com"))
        }

    @Test
    fun thePaneWithoutTheFocusIsOnScreenAndKeepsItsMemory() =
        runTest {
            start()
            val (one, first) = open("one")
            val (_, second) = open("two")
            val (_, third) = open("three")
            settle()
            controller.openInSplit(one, SplitSlot.First)
            controller.onTrimMemory(TRIM_MEMORY_BACKGROUND)
            settle()

            assertFalse(first.isClosed)
            assertFalse(third.isClosed)
            assertTrue(second.isClosed)
        }

    @Test
    fun aRatioOutsideThePageIsBroughtBackIntoIt() =
        runTest {
            start()
            val (one, _) = open("one")
            open("two")
            controller.setSplitRatio(0.7f)
            assertNull("nothing to resize", state.normalSplit)
            controller.openInSplit(one, SplitSlot.First)
            controller.setSplitRatio(3f)
            assertEquals(1f, state.split!!.ratio)
        }
}
