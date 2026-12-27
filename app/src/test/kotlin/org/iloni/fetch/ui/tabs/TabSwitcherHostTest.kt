package org.iloni.fetch.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.BrowsingMode
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.bar.BarAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/** The switcher coming and going: the hero between the page and a card, or the pill when it cannot fly. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class TabSwitcherHostTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var open by mutableStateOf(false)
    private var showingPrivate by mutableStateOf(false)
    private var tabs by mutableStateOf(state(NORMAL, active = "two"))
    private val selected = mutableListOf<String>()
    private val closed = mutableListOf<String>()
    private var excluded = emptySet<String>()
    private var bar: BarAnchor? = null

    private val newTab = NewTabEntrance()

    private fun show(reducedMotion: Boolean = false) {
        newTab.fades = reducedMotion
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                Box(Modifier.fillMaxSize()) {
                    TabSwitcherHost(
                        open = open,
                        tabs = tabs,
                        showingPrivate = showingPrivate,
                        callbacks =
                            TabSwitcherCallbacks(
                                onSelect = { id ->
                                    selected += id
                                    tabs = tabs.copy(activeNormalTabId = id)
                                },
                                onClose = { ids ->
                                    closed += ids
                                    tabs = tabs.copy(normalTabs = tabs.normalTabs.filter { it.id !in ids })
                                },
                                onNewTab = { isPrivate, closing ->
                                    excluded = closing
                                    val new = tab("new", "", isPrivate)
                                    tabs = tabs.copy(normalTabs = tabs.normalTabs + new, activeNormalTabId = new.id)
                                    open = false
                                },
                                onShowPrivate = { showingPrivate = it },
                                onDismiss = { open = false },
                            ),
                        title = { it.title },
                        host = { it.url.removePrefix("https://").removeSuffix("/") },
                        bar = bar,
                        newTab = newTab,
                    )
                }
            }
        }
    }

    @Test
    fun thePageShrinksIntoItsCardAndTheCardShowsWhenItLands() {
        val rest = cardsAtRest()
        compose.mainClock.autoAdvance = false
        open = true
        advance(HALFWAY_MS)

        assertBetween(heroBounds(), page = bounds(TAB_SWITCHER_TAG), card = rest.getValue("Two"))
        assertSwitcherStaysTillSettled()

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertExists()
    }

    @Test
    fun theHeroLandsWithoutDippingUnderTheCard() {
        val card = cardsAtRest().getValue("Two")
        compose.mainClock.autoAdvance = false
        open = true
        advance(FRAME_MS * 2)

        // Frame by frame the hero only shrinks, and never past the card it lands on.
        var last = Float.MAX_VALUE
        var flown = 0
        repeat(SETTLE_FRAMES) {
            val hero = heroInFlight()
            advance(FRAME_MS)
            if (hero == null) return@repeat
            val width = hero.width
            assertTrue("the hero grew back, from $last to $width", width <= last + 0.5f)
            assertTrue("the hero ($width) dipped under the card (${card.width})", width >= card.width - 1f)
            last = width
            flown++
        }
        assertTrue("too few frames in flight: $flown", flown > MIN_FLIGHT_FRAMES)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun theGridZoomsOutOfTheTab() {
        val rest = cardsAtRest()
        compose.mainClock.autoAdvance = false
        open = true
        advance(FRAME_MS * 3)

        // Early on the camera is still close in: the cards around the tab are shown larger and
        // pushed out from it, then settle back to their places.
        val one = pictureOf("One")
        val restOne = rest.getValue("One")
        assertTrue("One ($one) is zoomed past its size at rest ($restOne)", one.width > restOne.width * 1.2f)
        assertTrue("One ($one) is pushed out to the left of where it rests ($restOne)", one.left < restOne.left)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val settled = pictureOf("One")
        assertEquals(restOne.width, settled.width, 1f)
        assertEquals(restOne.left, settled.left, 1f)
    }

    @Test
    fun theHeroMovesAsOneWithItsCard() {
        cardsAtRest()
        compose.mainClock.autoAdvance = false
        open = true
        advance(FRAME_MS * 2)

        // Frame by frame the hero sits in the same place on its card as the grid zooms, rather
        // than trailing it: across the card, from the card's top, as wide as its picture.
        val frames = mutableListOf<Triple<Float, Float, Float>>()
        repeat(SETTLE_FRAMES) {
            val bounds = heroInFlight()
            if (bounds != null) {
                val card = cardOf("Two")
                frames +=
                    Triple(
                        (bounds.left - card.left) / card.width,
                        (bounds.top - card.top) / card.width,
                        bounds.width / card.width,
                    )
            }
            advance(FRAME_MS)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        assertTrue("too few frames in flight: ${frames.size}", frames.size > MIN_FLIGHT_FRAMES)
        val (left, top, width) = frames.first()
        frames.forEach { (l, t, w) ->
            assertEquals("the hero drifted across its card", left, l, PLACE_TOLERANCE)
            assertEquals("the hero drifted down its card", top, t, PLACE_TOLERANCE)
            assertEquals("the hero changed width on its card", width, w, PLACE_TOLERANCE)
        }
    }

    @Test
    fun theZoomKeepsMovingToItsLastFrames() {
        val card = cardsAtRest().getValue("Two")
        compose.mainClock.autoAdvance = false
        open = true
        // Just before the end the hero is still on its way to the card, not parked short of it.
        advance(NEARLY_DONE_MS)
        val landing = heroBounds()
        assertTrue("the hero ($landing) is still landing on the card ($card)", landing.width > card.width + 0.5f)
        advance(LANDED_MS - NEARLY_DONE_MS)
        compose.onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true).assertDoesNotExist()

        compose.onNodeWithContentDescription("Done").performClick()
        advance(NEARLY_DONE_MS)
        val page = bounds(TAB_SWITCHER_TAG)
        val leaving = heroBounds()
        assertTrue("the hero ($leaving) is still growing into the page ($page)", leaving.width < page.width - 1f)
        // Then it is gone, right on time, the page in its place.
        advance(LANDED_MS - NEARLY_DONE_MS)
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun theToggleGrowsOutOfTheBarsPillAndGoesBack() {
        val pill = barAt(::pillAtTheBottom)
        show()
        compose.mainClock.autoAdvance = false
        open = true
        // One frame to lay the switcher out, one for the bar to lend its pill.
        advance(2 * FRAME_MS)

        // The switcher takes the bar's place on the pill itself, then narrows it into the toggle.
        assertTrue("the bar lends its pill as the switcher comes", pill.lent)
        assertSame(pill.bounds, shellBounds(), tolerance = 1f)
        advance(HALFWAY_MS)
        val toggle = bounds(TAB_SEGMENTS_TAG)
        val midway = shellBounds()
        assertTrue("the shell ($midway) narrows from the pill (${pill.bounds})", midway.width < pill.bounds.width - 1f)
        assertTrue("the shell ($midway) is still wider than the toggle ($toggle)", midway.width > toggle.width + 1f)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertSame(bounds(TAB_SEGMENTS_TAG), shellBounds(), tolerance = 1f)
        assertTrue("the pill stays lent while the switcher shows", pill.lent)

        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Done").performClick()
        advance(NEARLY_DONE_MS)
        val returning = shellBounds()
        assertTrue("the shell ($returning) is nearly the pill again", returning.width > midway.width)
        advance(LANDED_MS - NEARLY_DONE_MS)
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        assertFalse("the bar has its pill back as the switcher goes", pill.lent)
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun theTogglesSegmentsArriveInsideTheShellNotAheadOfIt() {
        barAt(::pillAtTheBottom)
        show()
        compose.mainClock.autoAdvance = false
        open = true
        advance(2 * FRAME_MS)
        advance(HALFWAY_MS)

        // Midway the shell is still between the pill and the toggle, and the segments are in it.
        val shell = shellBounds()
        val toggle = bounds(TAB_SEGMENTS_TAG)
        assertTrue("the shell ($shell) is not at the toggle ($toggle) yet", abs(shell.center.x - toggle.center.x) > 1f)
        for (segment in listOf(TAB_SEGMENT_REGULAR_TAG, TAB_SEGMENT_PRIVATE_TAG)) {
            val center = bounds(segment).center
            assertTrue("$segment ($center) rides in the shell ($shell)", abs(center.y - shell.center.y) <= 1f)
        }
        val regular = bounds(TAB_SEGMENT_REGULAR_TAG)
        val private = bounds(TAB_SEGMENT_PRIVATE_TAG)
        assertEquals("the segments are centered in the shell", shell.center.x, (regular.left + private.right) / 2f, 1f)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        // At rest they are simply the toggle's.
        val settled = bounds(TAB_SEGMENTS_TAG)
        assertEquals(
            settled.center.x,
            (bounds(TAB_SEGMENT_REGULAR_TAG).left + bounds(TAB_SEGMENT_PRIVATE_TAG).right) / 2f,
            1f,
        )
    }

    @Test
    fun newTabAndDoneGrowInOnceTheShellHasPassedThemAndGoAsItSetsOff() {
        val pill = barAt(::pillAtTheBottom)
        show()
        open = true
        compose.waitForIdle()
        val rest = listOf(TAB_NEW_TAG, TAB_DONE_TAG).associateWith(::bounds)
        // As the Expanded tier's URL pill: on the right, level with the dock, so the shell
        // narrowing from it into the toggle sweeps across where New tab and Done sit.
        val toggle = bounds(TAB_SEGMENTS_TAG)
        val right = rest.getValue(TAB_DONE_TAG).right
        pill.bounds = Rect(right - with(compose.density) { 240.dp.toPx() }, toggle.top, right, toggle.bottom)
        open = false
        compose.waitForIdle()

        /** Each frame's shell and how wide each control is drawn (half its width before it grows). */
        fun frames(): List<Pair<Rect, Map<String, Float>>> {
            val seen = mutableListOf<Pair<Rect, Map<String, Float>>>()
            repeat(40) {
                compose.mainClock.advanceTimeByFrame()
                // Not there yet on the way in; gone at the end of the way out.
                if (!present(TAB_DOCK_SHELL_TAG) || !present(TAB_NEW_TAG)) {
                    if (seen.isNotEmpty()) return seen
                } else {
                    seen += shellBounds() to rest.keys.associateWith { bounds(it).width }
                }
            }
            return seen
        }

        fun assertGrowsInClearOfTheShell(frames: List<Pair<Rect, Map<String, Float>>>) {
            for ((tag, at) in rest) {
                // The pill spans the row, so the shell does cross each control on its way.
                assertTrue("the shell crosses $tag", frames.any { (shell, _) -> shell.overlaps(at) })
                for ((shell, widths) in frames) {
                    val growing = widths.getValue(tag) > at.width / 2f + 1f
                    assertFalse("$tag grows in under the shell ($shell)", growing && shell.overlaps(at))
                }
                // At a calm pace, not squeezed into the end of the morph: still growing ten
                // frames after it starts.
                val start = frames.indexOfFirst { (_, widths) -> widths.getValue(tag) > at.width / 2f + 1f }
                assertTrue("$tag grows in", start >= 0)
                assertTrue("$tag grows in calmly", frames[start + 10].second.getValue(tag) < at.width - 1f)
            }
        }

        fun assertGoesAsTheShellSetsOff(frames: List<Pair<Rect, Map<String, Float>>>) {
            for ((tag, at) in rest) {
                val reached = frames.indexOfFirst { (shell, _) -> shell.overlaps(at) }
                assertTrue("the shell crosses $tag", reached >= 0)
                // Already more than half gone (its scale runs from 1/2 to 1 as it fades) by the
                // time the glass gets to it, so it fades away under the glass, not in its way.
                val width = frames[reached].second.getValue(tag)
                assertTrue("$tag is $width wide as the shell reaches it", width < at.width * 0.75f)
            }
        }

        compose.mainClock.autoAdvance = false
        open = true
        assertGrowsInClearOfTheShell(frames())
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        open = false
        assertGoesAsTheShellSetsOff(frames())
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun theToggleGrowsOutOfThePillEveryTime() {
        val pill = barAt(::pillAtTheBottom)
        show()
        repeat(3) { time ->
            compose.mainClock.autoAdvance = false
            open = true
            // One frame to lay the switcher out, one for the bar to lend its pill.
            advance(2 * FRAME_MS)
            assertTrue("the bar lends its pill (open ${time + 1})", pill.lent)
            assertSame(pill.bounds, shellBounds(), tolerance = 1f)
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            assertSame(bounds(TAB_SEGMENTS_TAG), shellBounds(), tolerance = 1f)

            compose.mainClock.autoAdvance = false
            open = false
            advance(NEARLY_DONE_MS)
            assertTrue(
                "the shell goes back to the pill (close ${time + 1})",
                shellBounds().width > pill.bounds.width * 0.9f,
            )
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            assertFalse(pill.lent)
        }
    }

    @Test
    fun withTheBarOffScreenTheToggleRisesFromBelow() {
        barAt { _, _ -> Rect.Zero }
        show()
        compose.mainClock.autoAdvance = false
        open = true
        advance(FRAME_MS)
        val root = bounds(TAB_SWITCHER_TAG)
        assertTrue("the shell starts below the screen: ${shellBounds()}", shellBounds().top >= root.bottom - 1f)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertSame(bounds(TAB_SEGMENTS_TAG), shellBounds(), tolerance = 1f)
    }

    @Test
    fun withoutABarTheDockHasNoShell() {
        show()
        open = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_DOCK_SHELL_TAG, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(TAB_SEGMENTS_TAG).assertExists()
    }

    @Test
    fun doneGrowsTheActiveCardBackIntoThePage() {
        show()
        open = true
        compose.waitForIdle()
        val card = pictureOf("Two")

        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Done").performClick()
        advance(HALFWAY_MS)
        assertBetween(heroBounds(), page = bounds(TAB_SWITCHER_TAG), card = card)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        compose.onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aPickedTabGrowsFromItsOwnCard() {
        show()
        open = true
        compose.waitForIdle()
        val one = pictureOf("One")

        compose.mainClock.autoAdvance = false
        compose.onNode(hasText("One") and hasAnyAncestor(hasTestTag(TAB_GRID_TAG))).performClick()
        advance(FRAME_MS * 2)
        // It leaves from where the picked card is, not the one that was on screen.
        val start = heroBounds()
        assertTrue("the hero starts at One's card: $start vs $one", start.overlaps(one))
        advance(HALFWAY_MS)
        assertBetween(heroBounds(), page = bounds(TAB_SWITCHER_TAG), card = one)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(listOf("one"), selected)
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
    }

    @Test
    fun theOtherSetShowingClosesThroughThePill() {
        tabs = state(NORMAL, active = "two", private = PRIVATE)
        show()
        open = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SEGMENT_PRIVATE_TAG).performClick()
        compose.waitForIdle()

        // The tab on screen has no card in view, so no hero: the switcher scales into the pill.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Done").performClick()
        advance(HALFWAY_MS)
        compose.onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertExists()

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
    }

    @Test
    fun anActiveCardScrolledAwayClosesThroughThePill() {
        val many = (1..16).map { tab("t$it", "Tab $it") }
        tabs = state(many, active = "t16")
        show()
        open = true
        compose.waitForIdle()
        // The newest is at the bottom.
        compose.onNodeWithTag(TAB_GRID_TAG).scrollFar(down = false)
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Done").performClick()
        advance(HALFWAY_MS)
        compose.onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true).assertDoesNotExist()

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        // Opening again starts from the active tab, back in view, and flies.
        compose.mainClock.autoAdvance = false
        open = true
        advance(HALFWAY_MS)
        heroBounds()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun aTabClosedWithUndoPendingClosesAsTheSwitcherGoes() {
        show()
        open = true
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close One").performClick()
        compose.onNodeWithTag(TAB_UNDO_TAG).assertExists()
        assertTrue(closed.isEmpty())

        compose.onNodeWithContentDescription("Done").performClick()
        compose.waitForIdle()
        assertEquals(listOf("one"), closed)
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
    }

    @Test
    fun aNewTabIsToldOfTheTabsThatCanStillComeBack() {
        show()
        open = true
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Close One").performClick()
        compose.onNodeWithContentDescription("New tab").performClick()
        compose.waitForIdle()
        assertEquals("it was hidden, not gone", setOf("one"), excluded)
        assertEquals(listOf("one"), closed)
    }

    @Test
    fun aNewTabsPageGrowsOutOfTheButtonOverTheGridAsItWas() {
        show()
        open = true
        compose.waitForIdle()
        val button = bounds(TAB_NEW_TAG)
        val stage = bounds(TAB_SWITCHER_TAG)

        // Its card is not there to grow from; the tab that was on screen must not stand in for it.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("New tab").performClick()
        assertSame(button, newTab.bounds()!!, tolerance = 1f)
        var last = newTab.bounds()!!
        repeat(HALFWAY_MS.toInt() / FRAME_MS.toInt()) {
            advance(FRAME_MS)
            compose.onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true).assertDoesNotExist()
            assertEquals("the new tab's card stays out of the grid", NORMAL.size, cardCount())
            val now = newTab.bounds()!!
            assertTrue("the page only grows, from $last to $now", now.width >= last.width && now.height >= last.height)
            last = now
        }
        assertTrue("on its way ($last)", last.width > button.width + 1f && last.width < stage.width - 1f)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        assertFalse("nothing is left of the entrance", newTab.isRunning)

        // The new tab has its card the next time.
        open = true
        compose.waitForIdle()
        assertEquals(NORMAL.size + 1, cardCount())
    }

    @Test
    fun aNewTabWithReducedMotionFadesInPlace() {
        show(reducedMotion = true)
        open = true
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("New tab").performClick()
        advance(HALFWAY_MS)
        assertTrue(newTab.isRunning)
        assertNull("the page does not grow", newTab.bounds())
        assertTrue("it fades in: ${newTab.surfaceAlpha}", newTab.surfaceAlpha in 0.05f..0.95f)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        assertFalse(newTab.isRunning)
    }

    @Test
    fun reopeningWhileANewTabGrowsLeavesTheSwitcherWhole() {
        show()
        open = true
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("New tab").performClick()
        advance(HALFWAY_MS)
        open = true
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertFalse("the page lets go of the switcher", newTab.isRunning)
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertExists()

        open = false
        compose.waitForIdle()
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
    }

    @Test
    fun aLeavingSwitcherIgnoresTaps() {
        show()
        open = true
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Done").performClick()
        advance(HALFWAY_MS)
        compose.onNode(hasText("One") and hasAnyAncestor(hasTestTag(TAB_GRID_TAG))).performClick()
        compose.onNodeWithContentDescription("Close Three").performClick()
        advance(FRAME_MS)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        assertTrue(selected.isEmpty())
        assertTrue(closed.isEmpty())
        assertEquals("two", tabs.activeNormalTabId)
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
    }

    @Test
    fun theHeroAddsNothingForTalkBack() {
        show()
        compose.mainClock.autoAdvance = false
        open = true
        advance(HALFWAY_MS)
        heroBounds()
        // What accessibility services read: the card's merged text, and nothing from the hero.
        val inFlight = compose.onAllNodes(hasText("two.example")).fetchSemanticsNodes().size
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val settled = compose.onAllNodes(hasText("two.example")).fetchSemanticsNodes().size
        assertEquals(1, settled)
        assertEquals(settled, inFlight)
    }

    @Test
    fun reopeningMidwayTurnsBackWithoutGettingStuck() {
        show()
        open = true
        compose.waitForIdle()

        compose.mainClock.autoAdvance = false
        open = false
        advance(HALFWAY_MS)
        open = true
        advance(HALFWAY_MS)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertExists()
        compose.onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true).assertDoesNotExist()

        open = false
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
    }

    private fun present(tag: String): Boolean =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Lets the last change reach composition, then runs [ms] of frames. */
    private fun advance(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    /** The switcher is still there mid-flight, taps and all. */
    private fun assertSwitcherStaysTillSettled() {
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertExists()
    }

    /** Where the cards show their pictures once the switcher has settled, by title. */
    private fun cardsAtRest(): Map<String, Rect> {
        show()
        open = true
        compose.waitForIdle()
        val rest = NORMAL.associate { it.title to pictureOf(it.title) }
        open = false
        compose.waitForIdle()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        return rest
    }

    /** The hero's bounds, while it is laid out: on the frame it leaves it may linger unplaced. */
    private fun heroInFlight(): Rect? =
        compose
            .onAllNodes(hasTestTag(TAB_HERO_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .singleOrNull { it.layoutInfo.isPlaced }
            ?.boundsInRoot

    private fun heroBounds(): Rect =
        compose
            .onNodeWithTag(TAB_HERO_TAG, useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot

    /** A bar whose pill is at [where] in the root, given the root's size. */
    private fun barAt(where: (width: Float, height: Float) -> Rect): BarAnchor {
        val anchor = BarAnchor()
        val (width, height) = with(compose.density) { 411.dp.toPx() to 914.dp.toPx() }
        anchor.bounds = where(width, height)
        bar = anchor
        return anchor
    }

    /** Where the Compact bar's pill sits: across the bottom, inside the gutters and margin. */
    private fun pillAtTheBottom(
        width: Float,
        height: Float,
    ): Rect =
        with(compose.density) {
            val gutter = 16.dp.toPx()
            val bottom = height - 12.dp.toPx()
            Rect(gutter, bottom - 56.dp.toPx(), width - gutter, bottom)
        }

    private fun shellBounds(): Rect =
        compose
            .onNodeWithTag(TAB_DOCK_SHELL_TAG, useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot

    private fun assertSame(
        expected: Rect,
        actual: Rect,
        tolerance: Float,
    ) {
        listOf(
            expected.left to actual.left,
            expected.top to actual.top,
            expected.right to actual.right,
            expected.bottom to actual.bottom,
        ).forEach { (e, a) -> assertEquals("$actual is not $expected", e, a, tolerance) }
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun cardCount(): Int =
        compose.onAllNodes(hasTestTag(TAB_CARD_TAG), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun cardOf(title: String): Rect =
        compose
            .onNode(hasTestTag(TAB_CARD_TAG) and hasAnyDescendant(hasText(title)), useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot

    /** Where [title]'s card shows its picture: below its title row, inset by the card's margin. */
    private fun pictureOf(title: String): Rect {
        val card = cardOf(title)
        val (titleRow, margin) = with(compose.density) { 48.dp.toPx() to 4.dp.toPx() }
        return Rect(card.left + margin, card.top + titleRow, card.right - margin, card.bottom - margin)
    }

    /** Mid-flight, the hero is smaller than the page and larger than the card, between them. */
    private fun assertBetween(
        hero: Rect,
        page: Rect,
        card: Rect,
    ) {
        assertTrue("the hero ($hero) is narrower than the page ($page)", hero.width < page.width - 1f)
        assertTrue("the hero ($hero) is wider than the card ($card)", hero.width > card.width + 1f)
        assertTrue("the hero ($hero) has left the page's top", hero.top > page.top)
        assertTrue("the hero ($hero) contains the card's center", hero.contains(card.center))
    }

    private companion object {
        const val FRAME_MS = 16L

        /** Long enough for the zoom and the switcher's springs to settle, frame by frame. */
        const val SETTLE_FRAMES = 90

        /** Into the zoom, well before it lands. */
        const val HALFWAY_MS = FetchMotion.ZOOM_DURATION_MILLIS / 2L

        /** A few frames before the zoom lands. */
        const val NEARLY_DONE_MS = FetchMotion.ZOOM_DURATION_MILLIS - 3 * FRAME_MS

        /**
         * Past the zoom's last frame: opening first waits up to two frames for the grid's
         * layout, and each way starts on the frame after the change.
         */
        const val LANDED_MS = FetchMotion.ZOOM_DURATION_MILLIS + 5 * FRAME_MS

        /** How far, as a share of its card's width, the hero may stray from its place on it. */
        const val PLACE_TOLERANCE = 0.01f

        /** A flight lasts well over this many frames. */
        const val MIN_FLIGHT_FRAMES = 4

        fun tab(
            id: String,
            title: String,
            isPrivate: Boolean = false,
        ) = TabModel(id, isPrivate, url = "https://$id.example/", title = title)

        val NORMAL = listOf(tab("one", "One"), tab("two", "Two"), tab("three", "Three"))
        val PRIVATE = listOf(tab("secret", "Secret", isPrivate = true))

        fun state(
            normal: List<TabModel>,
            active: String,
            private: List<TabModel> = emptyList(),
        ) = BrowserTabsState(
            normalTabs = normal,
            privateTabs = private,
            activeNormalTabId = active,
            activePrivateTabId = private.firstOrNull()?.id,
            mode = BrowsingMode.Normal,
            isRestored = true,
        )
    }
}
