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

/** Two tabs side by side (spec: Split view): what pairs, what has the focus, and what ends it. */
@RunWith(AndroidJUnit4::class)
class SplitTabsTest {
    private val engine = FakeBrowserEngine()
    private val savedTabs = FakeSavedTabRepository()
    private val thumbnailDirectory = temporaryDirectory()
    private lateinit var controller: BrowserController

    private fun TestScope.start(tier: LayoutTier = LayoutTier.Expanded) {
        val io = StandardTestDispatcher(testScheduler)
        controller =
            testBrowserController(
                engine = engine,
                scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
                savedTabs = savedTabs,
                thumbnails = TabThumbnailStore(thumbnailDirectory, io = io),
            )
        controller.onTierChanged(tier)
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

            assertTrue(controller.openInSplit(one, SplitSide.Right))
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
                    { controller.openInSplit(three, SplitSide.Right) },
                    { controller.openTab("https://new.example/") },
                    { controller.switchPrivateMode(true) },
                    { controller.exitSplit() },
                    { controller.onTierChanged(LayoutTier.Compact) },
                )
            leaves.forEachIndexed { index, leave ->
                controller.selectTab(two)
                controller.exitSplit()
                controller.openInSplit(one, SplitSide.Left)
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
            controller.openInSplit(one, SplitSide.Left)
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

            assertTrue(controller.openInSplit(three, SplitSide.Right))
            assertEquals(SplitPair(one, three), state.split)
            assertEquals(three, state.activeTabId)
        }

    @Test
    fun theOnlyTabGetsANewTabBesideIt() =
        runTest {
            start()
            val (one, _) = open("one")
            state.normalTabs.filter { it.id != one }.forEach { controller.closeTab(it.id) }

            assertTrue(controller.openInSplit(one, SplitSide.Left))
            assertEquals(2, state.normalTabs.size)
            assertEquals(one, state.split?.leftId)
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
            controller.openInSplit(one, SplitSide.Left)
            controller.setSplitRatio(0.6f)

            assertTrue(controller.openInSplit(two, SplitSide.Left))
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
            controller.openInSplit(one, SplitSide.Left)
            controller.setSplitRatio(0.3f)

            assertFalse(controller.openInSplit(one, SplitSide.Left))
            assertTrue(controller.openInSplit(one, SplitSide.Right))
            assertEquals(two, state.split?.leftId)
            assertEquals("each keeps its width", 0.7f, state.split!!.ratio, 0.001f)

            controller.swapSplit()
            assertEquals(one, state.split?.leftId)
            assertEquals(one, state.activeTabId)
        }

    @Test
    fun anotherTabShowsAloneAndThePairIsBackWithEitherOfItsTabs() =
        runTest {
            start()
            val (one, _) = open("one")
            val (two, _) = open("two")
            controller.openInSplit(one, SplitSide.Right)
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
            controller.openInSplit(one, SplitSide.Left)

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
            controller.openInSplit(one, SplitSide.Left)

            controller.closeTab(one)
            assertEquals("its partner, not its neighbor", two, state.activeTabId)
            assertNull(state.normalSplit)

            val (four, _) = open("four")
            controller.openInSplit(two, SplitSide.Left)
            controller.closeTab(four)
            assertEquals(two, state.activeTabId)
            assertNull(state.normalSplit)
        }

    @Test
    fun foldingLeavesTheFocusedTabOnScreenAndReloadsOrClosesNothing() =
        runTest {
            start()
            val (one, first) = open("one")
            val (two, second) = open("two")
            controller.openInSplit(one, SplitSide.Right)
            settle()

            controller.onTierChanged(LayoutTier.Compact)
            assertNull(state.split)
            assertEquals(one, state.activeTabId)
            assertSame(first, controller.session.value)
            assertNotNull(state.find(two))
            for (session in listOf(first, second)) {
                assertFalse(session.isClosed)
                assertEquals(0, session.reloads + session.desktopReloads)
                assertEquals(1, session.loadedUrls.size)
            }
            assertFalse("no room for two", controller.openInSplit(two, SplitSide.Left))
            assertFalse(controller.openLinkInSplit("https://link.example/"))
        }

    @Test
    fun regularAndPrivateTabsAreNeverSideBySide() =
        runTest {
            start()
            val (regular, _) = open("regular")
            open("other")
            controller.openInSplit(regular, SplitSide.Left)
            val pair = state.normalSplit

            val (secret, _) = open("secret", isPrivate = true)
            assertNull(state.split)
            assertFalse(controller.openInSplit(regular, SplitSide.Left))
            open("hidden", isPrivate = true)
            assertTrue(controller.openInSplit(secret, SplitSide.Left))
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
            controller.openInSplit(one, SplitSide.Left)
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
            assertEquals("https://back.example/", state.find(state.split!!.leftId)?.url)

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
            controller.openInSplit(one, SplitSide.Left)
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
            controller.openInSplit(one, SplitSide.Left)
            controller.setSplitRatio(3f)
            assertEquals(1f, state.split!!.ratio)
        }
}
