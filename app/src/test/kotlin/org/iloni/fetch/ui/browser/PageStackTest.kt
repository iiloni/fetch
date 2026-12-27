package org.iloni.fetch.ui.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Which pages are on screen, frame by frame, as the active tab changes. */
@RunWith(AndroidJUnit4::class)
class PageStackTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var stack: PageStack
    private var content by mutableStateOf(page("a"))
    private var cut by mutableStateOf(false)
    private var arriving by mutableStateOf(false)
    private var beside by mutableStateOf<SplitBeside?>(null)
    private var floating by mutableStateOf<FloatingContent?>(null)

    /** The window is there for as long as it is on its way out. */
    private var windowInSight by mutableStateOf(true)

    private fun show(reducedMotion: Boolean = false) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                stack =
                    rememberPageStack(
                        content,
                        cut,
                        arriving,
                        beside = beside,
                        floating = floating,
                        floatingInSight = windowInSight,
                    )
            }
        }
        frames(2)
    }

    @Test
    fun theLastPageStaysUpUntilTheNextIsReadyThenTheNextFadesInOverIt() {
        show()
        select("b")
        frames(5)
        assertEquals("a", shown())
        assertEquals("the new page draws underneath", listOf("b", "a"), onScreen())
        assertEquals(1f, alpha("a"))

        ready("b")
        frames(2)
        assertEquals("b", shown())
        assertEquals(listOf("a", "b"), onScreen())
        val seen = mutableListOf<Float>()
        while (onScreen().size > 1 && seen.size < MANY) {
            seen += alpha("b")
            assertEquals("the page under the fade stays solid", 1f, alpha("a"))
            frames(1)
        }
        assertEquals("a fade never turns back", seen.sorted(), seen)
        assertTrue("it showed in between: $seen", seen.any { it > 0f && it < 1f })
        assertTrue("brief: ${seen.size} frames", seen.size * FRAME_MS <= 250)
        assertEquals(listOf("b"), onScreen())
        assertEquals(1f, alpha("b"))
    }

    @Test
    fun aPageThatIsNeverReadyIsShownAfterAMoment() {
        show()
        select("b")
        compose.mainClock.advanceTimeBy(PageStack.HOLD_MS - 50)
        assertEquals("a", shown())
        compose.mainClock.advanceTimeBy(100)
        assertEquals("b", shown())
    }

    @Test
    fun aPageBroughtInByWhatCoversItWaitsForThatAndIsThereAtOnce() {
        show()
        change { stack.isCovered = true }
        select("b")
        frames(1)
        ready("b")
        compose.mainClock.advanceTimeBy(PageStack.HOLD_MS * 3)
        assertEquals("however long it takes", "a", shown())
        assertEquals("it draws meanwhile", listOf("b", "a"), onScreen())
        change { stack.isCovered = false }
        frames(3)
        assertEquals("b", shown())
        assertEquals("nothing to fade under a cover", 1f, alpha("b"))
    }

    @Test
    fun tabsPassedOverNeverShow() {
        show()
        select("b")
        frames(1)
        select("c")
        frames(1)
        assertEquals("b is gone, a holds the screen", listOf("c", "a"), onScreen())
        ready("c")
        settle()
        assertEquals(listOf("c"), onScreen())
    }

    @Test
    fun aFadeUnderWayGoesOnWhileTheNextPageGetsReady() {
        show()
        fadeHalfwayTo("b")
        val before = alpha("b")

        select("c")
        frames(1)
        assertEquals("b", shown())
        assertTrue("no jump back", alpha("b") >= before)
        assertTrue("no jump to the end", alpha("b") < 1f)
        settleFade("b")
        assertEquals("a is covered now", listOf("c", "b"), onScreen())

        ready("c")
        settle()
        assertEquals(listOf("c"), onScreen())
    }

    @Test
    fun goingBackToAPageStillOnScreenOnlyTakesAwayWhatCameOverIt() {
        show()
        fadeHalfwayTo("b")
        val before = alpha("b")

        select("a")
        frames(1)
        assertEquals("no wait: it never left", "a", shown())
        assertEquals(1f, alpha("a"))
        // The spring turns around, keeping its momentum, rather than jumping.
        frames(4)
        assertTrue("b fades back out: ${alpha("b")}", alpha("b") < before)
        settle()
        assertEquals(listOf("a"), onScreen())
    }

    @Test
    fun goingBackBeforeTheNextPageWasReadyChangesNothingOnScreen() {
        show()
        select("b")
        frames(2)
        select("a")
        frames(1)
        assertEquals(listOf("a"), onScreen())
        assertEquals(1f, alpha("a"))
    }

    @Test
    fun aPageOnItsWayOutNeverTurnsSolidAgainForTabsThatFollow() {
        show()
        fadeHalfwayTo("b")
        select("a")
        frames(1)
        select("c")
        frames(1)
        ready("c")
        frames(1)
        select("d")
        frames(1)
        assertTrue("a stays under them: ${onScreen()}", "a" in onScreen() && alpha("a") == 1f)
        assertTrue("b came back: ${onScreen()}", "b" !in onScreen() || alpha("b") < 1f)
    }

    @Test
    fun howeverFastTabsChangeSomeSolidPageIsOnScreen() {
        show()
        val tabs = listOf("b", "c", "a", "c", "b", "d", "a", "b", "a", "d", "c")
        tabs.forEachIndexed { turn, tab ->
            select(tab)
            repeat(1 + turn * 3 % 7) { frame ->
                frames(1)
                // Some pages are ready at once, some late, some not before the next tab.
                if (frame == turn % 4) ready(tab)
                val solid = stack.layers.filter { it.isRevealed && it.alpha.value == 1f }
                assertTrue("nothing solid after $turn: ${onScreen()}", solid.isNotEmpty())
                assertTrue("too many pages: ${onScreen()}", onScreen().size <= PageStack.MAX_REVEALED + 1)
            }
        }
        compose.mainClock.advanceTimeBy(PageStack.HOLD_MS)
        settle()
        assertEquals(listOf("c"), onScreen())
    }

    @Test
    fun withReducedMotionThePageIsReplacedAtOnceOnceReady() {
        show(reducedMotion = true)
        select("b")
        frames(5)
        assertEquals("still never an empty surface", "a", shown())
        ready("b")
        val seen = mutableSetOf<Float>()
        repeat(6) {
            frames(1)
            if (shown() == "b") seen += alpha("b")
        }
        assertTrue("no frame in between: $seen", seen.none { it > 0f && it < 1f })
        assertEquals(listOf("b"), onScreen())
    }

    @Test
    fun aCutShowsTheNextPageAtOnce() {
        show()
        change { cut = true }
        select("b")
        frames(1)
        assertEquals(listOf("b"), onScreen())
        assertEquals("b", shown())
    }

    @Test
    fun aPrivatePageNeverStaysUpBesideRegularOnes() {
        content = page("a").copy(isPrivate = true)
        show()
        select("b")
        frames(1)
        assertEquals(listOf("b"), onScreen())
    }

    @Test
    fun oneNewTabPageTakesTheNextOnesPlaceWithoutAFade() {
        content = page("a").copy(showsNewTabPage = true)
        show()
        val before = stack.current
        change { content = page("b").copy(showsNewTabPage = true) }
        frames(1)
        assertEquals(listOf("b"), onScreen())
        assertSame("the page itself stays, not a copy of it", before, stack.current)
    }

    @Test
    fun aPageThatBringsItselfInKeepsTheLastOneUnderItUntilItHasArrived() {
        show()
        arrive("b")
        repeat(MANY) {
            frames(1)
            assertEquals(listOf("a", "b"), onScreen())
            assertEquals("no fade of the stack's own", 1f, alpha("b"))
        }
        change { arriving = false }
        settle()
        assertEquals(listOf("b"), onScreen())
    }

    @Test
    fun aSecondNewTabOnTheWayInTakesOverWithThePageStillUnderIt() {
        show()
        arrive("b")
        frames(3)
        arrive("c")
        frames(3)
        assertEquals(listOf("a", "c"), onScreen())
        change { arriving = false }
        settle()
        assertEquals(listOf("c"), onScreen())
    }

    @Test
    fun aNewTabStillOnItsWayOutComesInAgainOverThePageAboveIt() {
        content = page("a").copy(showsNewTabPage = true)
        show()
        fadeHalfwayTo("b")
        arrive("a")
        repeat(MANY) {
            frames(1)
            assertEquals(listOf("b", "a"), onScreen())
        }
        change { arriving = false }
        settle()
        assertEquals(listOf("a"), onScreen())
    }

    @Test
    fun leavingAPageOnItsWayInGoesBackToTheOneUnderIt() {
        show()
        arrive("b")
        frames(3)
        change {
            arriving = false
            content = page("a")
        }
        frames(1)
        assertEquals("a", shown())
        assertEquals(1f, alpha("a"))
        settle()
        assertEquals(listOf("a"), onScreen())
    }

    @Test
    fun theSameTabsPageFollowsItsTab() {
        show()
        change { content = page("a").copy(showsNewTabPage = true) }
        frames(1)
        assertEquals(listOf("a"), onScreen())
        assertTrue(stack.current!!.content.showsNewTabPage)
    }

    @Test
    fun aTabThatChangesSessionsChangesPages() {
        val engine = FakeBrowserEngine()
        val (first, second) = List(2) { engine.createSession(isPrivate = false, desktopMode = false) }
        content = page("a").copy(session = first)
        show()
        val before = stack.current
        change { stack.isCovered = true }
        change { content = page("a").copy(session = second) }
        settle()
        assertEquals("the last page stays while something covers the change", listOf("a", "a"), onScreen())
        assertSame(before, stack.shown)
        change { stack.current!!.isReady = true }
        change { stack.isCovered = false }
        frames(3)
        assertSame(second, stack.shown?.content?.session)
        settle()
        assertEquals(listOf("a"), onScreen())
    }

    private fun fadeHalfwayTo(tab: String) {
        select(tab)
        frames(1)
        ready(tab)
        var waited = 0
        while (!(shown() == tab && alpha(tab) > 0.2f) && waited++ < MANY) frames(1)
        assertTrue("caught mid-fade: ${alpha(tab)}", alpha(tab) in 0.2f..0.95f)
    }

    private fun settleFade(tab: String) {
        var waited = 0
        while (alpha(tab) < 1f && waited++ < MANY) frames(1)
        frames(2)
    }

    /** Makes a change and lets it reach composition; time does not move. */
    private fun change(action: () -> Unit) {
        compose.runOnUiThread(action)
        compose.waitForIdle()
    }

    private fun settle() = compose.mainClock.advanceTimeBy(500)

    /** One layer, and with it one view: the engine's surface goes along, so nothing of it is drawn anew. */
    @Test
    fun aPageKeepsItsLayerIntoAWindowAPaneAndBack() {
        val moving = page("a").copy(session = FakeBrowserEngine().createSession(isPrivate = false))
        content = moving
        show()
        ready("a")
        val layer = layer("a")

        change {
            content = page("b")
            floating = FloatingContent(moving, isOut = true)
        }
        frames(1)
        assertSame("into the window", layer, stack.floating)
        assertEquals("the stage is the next page's", listOf("b"), onScreen())
        ready("b")
        settle()

        change {
            beside = SplitBeside(moving, activeSide = SplitSlot.First, ratio = SplitPair.EVEN)
            floating = null
        }
        frames(1)
        assertEquals(null, stack.floating)
        assertSame("into the other pane", layer, layer("a"))
        settle()

        change {
            beside = null
            floating = FloatingContent(moving, isOut = true)
        }
        frames(1)
        assertSame("back into the window", layer, stack.floating)

        change {
            content = moving
            floating = null
        }
        frames(1)
        assertSame("and to the stage", layer, stack.current)
        settle()
        assertEquals(listOf("a"), onScreen())
    }

    @Test
    fun aParkedWindowShowsNoPage() {
        show()
        change { floating = FloatingContent(page("b"), isOut = true) }
        frames(1)
        assertEquals("b", stack.floating?.content?.tabId)
        change { floating = FloatingContent(page("b"), isOut = false) }
        frames(1)
        assertEquals("on its way out", "b", stack.floating?.content?.tabId)
        change { windowInSight = false }
        frames(1)
        assertEquals(null, stack.floating)
    }

    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame() }

    private fun select(tab: String) = change { content = page(tab) }

    /** A new tab's page, which comes in by itself. */
    private fun arrive(tab: String) =
        change {
            arriving = true
            content = page(tab).copy(showsNewTabPage = true)
        }

    private fun ready(tab: String) = change { layer(tab).isReady = true }

    private fun layer(tab: String) = stack.layers.single { it.content.tabId == tab }

    private fun alpha(tab: String) = layer(tab).alpha.value

    private fun shown() = stack.shown?.content?.tabId

    private fun onScreen() = stack.layers.map { it.content.tabId }

    private companion object {
        const val MANY = 100
        const val FRAME_MS = 16

        fun page(tab: String) =
            PageContent(tab, session = null, isPrivate = false, showsNewTabPage = false, opening = false)
    }
}
