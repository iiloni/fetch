package org.iloni.fetch.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.rememberFetchPageEdge
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.ui.split.PanePose
import org.iloni.fetch.ui.split.SPLIT_FIRST_TAG
import org.iloni.fetch.ui.split.SPLIT_SECOND_TAG
import org.iloni.fetch.ui.split.SplitAxis
import org.iloni.fetch.ui.split.SplitRoom
import org.iloni.fetch.ui.split.SplitView
import org.iloni.fetch.ui.tabs.TabPictures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Which page has a tap while the active tab changes. */
@RunWith(AndroidJUnit4::class)
class PageStageTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var stack: PageStack
    private var content by mutableStateOf(tapped("a"))
    private val taps = mutableListOf<String?>()

    private fun show(first: PageContent) {
        content = first
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FetchTheme {
                stack = rememberPageStack(content, cut = false)
                PageStage(
                    stack = stack,
                    pictures = NoPictures,
                    backend = RenderBackend.Default,
                    edge = rememberFetchPageEdge(),
                    pictureInPicture = false,
                    onPull = { false },
                    onPullEnd = {},
                    onCover = {},
                    newTabPage = { page, _ -> Box(Modifier.fillMaxSize().clickable { taps += page.tabId }) },
                )
            }
        }
        frames(2)
    }

    @Test
    fun aPageGoneBackToHasItsTapsWhileTheOtherStillFadesOverIt() {
        show(tapped("a"))
        fadeHalfwayTo(plain("b"))
        select(tapped("a"))
        frames(1)
        assertEquals("b is still over it", listOf("a", "b"), onScreen())
        tap()
        assertEquals(listOf("a"), taps)
    }

    @Test
    fun aPageFadingOutOverAnotherHasNoTaps() {
        show(plain("a"))
        fadeHalfwayTo(tapped("b"))
        select(plain("a"))
        frames(1)
        assertEquals("b is still over it", listOf("a", "b"), onScreen())
        tap()
        assertTrue("$taps", taps.isEmpty())
    }

    /** What the user would tap is not in sight yet, and what is in sight is no longer theirs to tap. */
    @Test
    fun noPageHasATapWhileTheNextWaitsUnderTheLast() {
        show(tapped("a"))
        select(plain("b").copy(opening = true))
        frames(2)
        assertEquals("b waits", listOf("b", "a"), onScreen())
        tap()
        assertTrue("$taps", taps.isEmpty())
    }

    // Two panes

    private val split = SplitView()

    private fun showPanes(focused: SplitSlot) {
        val pages = listOf(tapped("a"), tapped("b"))
        val (active, other) = if (focused == SplitSlot.First) pages else pages.reversed()
        compose.setContent {
            FetchTheme {
                val beside = SplitBeside(other, activeSide = focused, ratio = split.ratio)
                stack = rememberPageStack(active, cut = false, beside = beside)
                PageStage(
                    stack = stack,
                    pictures = NoPictures,
                    backend = RenderBackend.Default,
                    edge = rememberFetchPageEdge(),
                    pictureInPicture = false,
                    onPull = { false },
                    onPullEnd = {},
                    onCover = {},
                    newTabPage = { page, _ -> Box(Modifier.fillMaxSize().clickable { taps += page.tabId }) },
                    split = split,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun pane(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    @Test
    fun oneAboveTheOtherThePagesAreAsWideAsEachOtherAndEachHasItsTaps() {
        split.room = UPRIGHT
        showPanes(SplitSlot.First)
        val upper = pane(SPLIT_FIRST_TAG)
        val lower = pane(SPLIT_SECOND_TAG)
        assertEquals(upper.width, lower.width, 1f)
        assertTrue("$upper $lower", upper.bottom < lower.top)
        compose.onRoot().performTouchInput { click(upper.center) }
        compose.onRoot().performTouchInput { click(lower.center) }
        compose.waitForIdle()
        assertEquals(listOf("a", "b"), taps)
    }

    @Test
    fun aDraggedDividerLaysNoPageOutUntilItIsLetGo() {
        split.room = UPRIGHT
        showPanes(SplitSlot.First)
        val before = pane(SPLIT_FIRST_TAG)
        compose.runOnIdle { split.divide(0.7f) }
        compose.waitForIdle()
        assertEquals("only cut off elsewhere", before, pane(SPLIT_FIRST_TAG))
        compose.runOnIdle {
            split.settle(0.7f)
            split.follow(0.7f)
        }
        compose.waitForIdle()
        assertTrue(pane(SPLIT_FIRST_TAG).height > before.height)
        assertTrue("without the haze of a page that changes its lines", stack.layers.all { it.pane.haze == 0f })
    }

    @Test
    fun aTurnPutsThePagesInPlaceAtOnce() {
        split.room = UPRIGHT
        showPanes(SplitSlot.First)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            split.room = SplitRoom()
            split.follow(0.6f)
        }
        compose.waitForIdle()
        frames(2)
        val left = pane(SPLIT_FIRST_TAG)
        assertTrue("$left", left.right < pane(SPLIT_SECOND_TAG).left)
        for (layer in stack.layers) {
            val target = split.targetOf(layer.side, isActive = layer === stack.current, isClosing = false)
            assertEquals("its share changed too, but it does not travel", target, layer.pane.poseIn(split, target))
            assertTrue(layer.pane.isAtRest && layer.pane.haze == 0f)
        }
    }

    /** The lower pane is over the upper one, for the keyboard, and still fills the screen as the two set off. */
    @Test
    fun aPageFromTheWindowIsOverTheOtherUntilItIsInItsPane() {
        split.room = UPRIGHT
        val moving = tapped("a").copy(session = FakeEngineSession())
        var isOut by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FetchTheme {
                stack =
                    rememberPageStack(
                        tapped("b"),
                        cut = false,
                        beside = SplitBeside(moving, SplitSlot.Second, split.ratio).takeUnless { isOut },
                        floating = FloatingContent(moving, isOut = true).takeIf { isOut },
                        floatingInSight = true,
                        landsFrom = { PanePose.pane(SplitSlot.First, 0.6f) },
                    )
                PageStage(
                    stack = stack,
                    pictures = NoPictures,
                    backend = RenderBackend.Default,
                    edge = rememberFetchPageEdge(),
                    pictureInPicture = false,
                    onPull = { false },
                    onPullEnd = {},
                    onCover = {},
                    newTabPage = { page, _ -> Box(Modifier.fillMaxSize().clickable { taps += page.tabId }) },
                    split = split,
                )
            }
        }
        frames(2)
        compose.runOnUiThread { isOut = false }
        compose.waitForIdle()
        frames(2)
        compose.onRoot().performTouchInput { click(Offset(centerX, height * 0.3f)) }
        compose.waitForIdle()
        assertEquals("the page that was in the window", listOf("a"), taps)
        assertTrue(stack.layers.single { it.content.tabId == "a" }.isLanding)
        compose.mainClock.advanceTimeBy(2_000)
        assertTrue("both are in their place", stack.layers.none { it.isLanding })
    }

    private fun fadeHalfwayTo(page: PageContent) {
        select(page)
        frames(1)
        val layer = stack.layers.single { it.content.tabId == page.tabId }
        var waited = 0
        while (!(layer.isRevealed && layer.alpha.value > 0.2f) && waited++ < MANY) frames(1)
        assertTrue("caught mid-fade: ${layer.alpha.value}", layer.alpha.value in 0.2f..0.95f)
    }

    private fun tap() {
        compose.onRoot().performTouchInput { click() }
        compose.waitForIdle()
    }

    private fun select(page: PageContent) {
        compose.runOnUiThread { content = page }
        compose.waitForIdle()
    }

    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame() }

    private fun onScreen() = stack.layers.map { it.content.tabId }

    private object NoPictures : TabPictures {
        override val changes: StateFlow<Long> = MutableStateFlow(0L)

        override suspend fun load(tabId: String): ImageBitmap? = null
    }

    private companion object {
        const val MANY = 100
        val UPRIGHT = SplitRoom(axis = SplitAxis.Down, leastShare = 0.25f, margin = 4f, gap = 12f, foot = 40f)

        /** Fetch's own page, which tells of its taps. */
        fun tapped(tab: String) = plain(tab).copy(showsNewTabPage = true)

        fun plain(tab: String) =
            PageContent(tab, session = null, isPrivate = false, showsNewTabPage = false, opening = false)
    }
}
