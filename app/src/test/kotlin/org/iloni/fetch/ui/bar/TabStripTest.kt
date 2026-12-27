package org.iloni.fetch.ui.bar

import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchColors
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The Expanded tier's tab strip on its own: no private switch, one surface per chip with its
 * close control laid over it, and a swipe up that opens the switcher without scrolling the
 * list or tapping a chip.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp")
class TabStripTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val selected = mutableListOf<String>()
    private val closed = mutableListOf<String>()
    private val floated = mutableListOf<Pair<String, ScreenSide>>()
    private var canFloat by mutableStateOf(false)
    private val pins = mutableListOf<Pair<String, Boolean>>()
    private var newTabs = 0
    private var swipesUp = 0
    private lateinit var list: LazyListState
    private lateinit var colors: FetchColors
    private var isPrivate by mutableStateOf(false)
    private var swipeable by mutableStateOf(true)
    private var shown by mutableStateOf(emptyList<TabStripItem>())

    /** Dark glass over the light window, so the active backing stands out from the strip. */
    private var dark = false
    private var direction = LayoutDirection.Ltr

    private fun show(tabs: List<TabStripItem>) {
        shown = tabs
        compose.setContent {
            FetchTheme(darkTheme = dark) {
                colors = FetchTheme.colors
                list = rememberLazyListState()
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    TabStrip(
                        tabs = shown,
                        isPrivate = isPrivate,
                        actions =
                            TabStripActions(
                                onSelect = { selected += it },
                                onClose = { closed += it },
                                onNewTab = { newTabs++ },
                                onSwipeUp = { swipesUp++ },
                                onFloat = { id: String, side: ScreenSide -> floated += id to side }.takeIf { canFloat },
                                onPin = { id, pin -> pins += id to pin },
                            ),
                        list = list,
                        modifier = Modifier.width(600.dp),
                        swipeable = swipeable,
                    )
                }
            }
        }
    }

    private fun tabs(
        count: Int,
        active: Int = 0,
    ) = (0 until count).map { TabStripItem("t$it", "Tab $it", isActive = it == active, host = "tab$it.example") }

    private fun chip(title: String) = compose.onNode(hasText(title) and hasTestTag(TAB_CHIP_TAG))

    // The strip

    @Test
    fun theStripHasNoPrivateSwitchOnlyItsTabsAndNewTab() {
        show(tabs(2))

        compose.onNode(isToggleable()).assertDoesNotExist()
        compose.onAllNodesWithTag(TAB_CHIP_TAG).assertCountEquals(2)
        val strip = compose.onNodeWithTag(TAB_STRIP_TAG).boundsPx()
        // The first chip starts the strip, just inside its glass.
        assertNear(strip.left + 4.dp.px(), chip("Tab 0").boundsPx().left)
        compose.onNodeWithTag(TAB_STRIP_NEW_TAG).performClick()
        assertEquals(1, newTabs)
    }

    @Test
    fun thePrivateSetsActiveChipKeepsThePrivateAccent() {
        isPrivate = true
        show(tabs(2))
        assertSameColor(colors.privateAccent, monogramFill())

        assertEquals(
            "Private",
            chip("Tab 0").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        compose.runOnIdle { isPrivate = false }
        assertSameColor(colors.accent, monogramFill())
        assertEquals(null, chip("Tab 0").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
    }

    // The chip

    @Test
    fun tappingAChipSelectsItAndItsCloseControlClosesItWithoutSelecting() {
        show(tabs(2))

        chip("Tab 1").performClick()
        assertEquals(listOf("t1"), selected)

        compose.onAllNodesWithTag(TAB_CHIP_CLOSE_TAG, useUnmergedTree = true)[1].performClick()
        assertEquals(listOf("t1"), closed)
        assertEquals(listOf("t1"), selected)
    }

    @Test
    fun aFloatingTabSaysSoAndAnyOtherPageCanBeOpenedInAWindowAtEitherSide() {
        fun actions(title: String) =
            chip(title)
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
        canFloat = true
        show(
            listOf(
                TabStripItem("page", "Page", isActive = true, url = "https://page.example/"),
                TabStripItem("float", "Float", isActive = false, url = "https://float.example/", isFloating = true),
                TabStripItem("new", "New", isActive = false),
            ),
        )
        assertEquals(
            "In a floating window",
            chip("Float").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val left = "Open in floating window on the left"
        val right = "Open in floating window on the right"
        assertEquals("it is in one already", listOf("Close Float", "Pin tab"), actions("Float").map { it.label })
        assertEquals("nothing to see in one", listOf("Close New", "Pin tab"), actions("New").map { it.label })
        for (label in listOf(left, right)) compose.runOnIdle { actions("Page").single { it.label == label }.action() }
        assertEquals(listOf("page" to ScreenSide.Left, "page" to ScreenSide.Right), floated)

        canFloat = false
        assertEquals("without room", listOf("Close Page", "Pin tab"), actions("Page").map { it.label })
    }

    // Pinned tabs

    private fun pinned(
        asIcon: Boolean,
        inSplit: Boolean = false,
        isActive: Boolean = false,
    ) = TabStripItem(
        "pin",
        "Mail",
        isActive = isActive,
        host = "mail.example",
        isPinned = true,
        asIcon = asIcon,
        inSplit = inSplit,
    )

    private fun icon() = compose.onNode(hasContentDescription("Mail") and hasTestTag(TAB_CHIP_TAG))

    @Test
    fun aPinnedTabIsOnlyItsIconWithNothingThatClosesItByAccident() {
        show(listOf(pinned(asIcon = true, isActive = true)) + tabs(2, active = -1))
        val chip = icon().boundsPx()
        assertNear(48.dp.px(), chip.width)
        // In the middle of it.
        assertNear(
            chip.center.x,
            compose
                .onAllNodesWithTag(TAB_MONOGRAM_TAG, true)[0]
                .boundsPx()
                .center.x,
        )
        compose.onNodeWithText("Mail").assertDoesNotExist()
        compose.onAllNodesWithTag(TAB_CHIP_CLOSE_TAG, useUnmergedTree = true).assertCountEquals(2)
        assertEquals(
            "Pinned",
            icon().fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        icon().performClick()
        assertEquals(listOf("pin"), selected)

        val actions = icon().fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.single { it.label == "Unpin tab" }.action() }
        assertEquals(listOf("pin" to false), pins)
    }

    @Test
    fun inSplitViewThePinnedTabsChipHasRoomForTheWayOut() {
        show(listOf(pinned(asIcon = true, inSplit = true)) + tabs(2))
        assertNear(84.dp.px(), icon().boundsPx().width)
        val exit = compose.onNodeWithTag(TAB_CHIP_EXIT_SPLIT_TAG, useUnmergedTree = true).boundsPx()
        assertTrue(exit.left >= compose.onAllNodesWithTag(TAB_MONOGRAM_TAG, true)[0].boundsPx().right)
        assertNear(icon().boundsPx().right, exit.right)
    }

    @Test
    fun aPinnedTabWithItsTitleIsAChipLikeTheOthers() {
        show(listOf(pinned(asIcon = false)) + tabs(2))
        assertNear(chip("Tab 0").boundsPx().width, chip("Mail").boundsPx().width)
        compose.onAllNodesWithTag(TAB_CHIP_CLOSE_TAG, useUnmergedTree = true).assertCountEquals(3)

        shown = listOf(pinned(asIcon = true)) + tabs(2)
        compose.waitForIdle()
        assertNear(48.dp.px(), icon().boundsPx().width)
    }

    // The active tab

    @Test
    fun theActiveBackingSlidesAsAGlassLensThatSettlesBackIntoTheBacking() {
        dark = true
        show(tabs(3, active = 0))
        val backed = backingSample(0)
        val bare = backingSample(2)
        assertTrue("the backing shows", distance(backed, bare) > 0.02f)
        val edgeAtRest = edgeSample(1)

        compose.mainClock.autoAdvance = false
        shown = tabs(3, active = 2)
        val middle = mutableListOf<Color>()
        val edge = mutableListOf<Color>()
        repeat(60) {
            compose.mainClock.advanceTimeByFrame()
            middle += backingSample(1)
            edge += edgeSample(1)
        }
        // On its way from the first tab to the last, it passes over the middle one, swollen
        // out to the strip's own edge as a lens.
        assertTrue("it slides through", middle.any { distance(it, bare) > 0.02f })
        assertTrue("it swells while it moves", edge.any { distance(it, edgeAtRest) > 0.02f })

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        // At rest it is the backing again, behind the new tab only.
        assertSameColor(backed, backingSample(2))
        assertSameColor(bare, backingSample(0))
        assertSameColor(bare, backingSample(1))
        assertSameColor(edgeAtRest, edgeSample(1))
    }

    @Test
    fun pressingAChipTintsNothing() {
        dark = true
        show(tabs(3, active = 0))
        val before = backingSample(1)
        chip("Tab 1").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(300)
        assertSameColor(before, backingSample(1))
        chip("Tab 1").performTouchInput { up() }
        assertEquals(listOf("t1"), selected)
    }

    /** The strip's color in the inset between [index]'s chip and the strip's top edge. */
    private fun edgeSample(index: Int): Color {
        val chip = chips()[index]
        val strip = compose.onNodeWithTag(TAB_STRIP_TAG).fetchSemanticsNode().boundsInRoot
        val pixels = compose.onNode(hasTestTag(TAB_STRIP_TAG)).captureToImage().toPixelMap()
        return pixels[(chip.center.x - strip.left).toInt(), (strip.top + 2.dp.px() - strip.top).toInt()]
    }

    private fun chips() =
        compose
            .onAllNodesWithTag(TAB_CHIP_TAG)
            .fetchSemanticsNodes()
            .map { it.boundsInRoot }
            // One that has yet to get any room, or has none left, is nowhere.
            .filter { it.width > 0f }
            .sortedBy { it.left }

    /** The strip's color just inside [index]'s chip, clear of its monogram, title and close. */
    private fun backingSample(index: Int): Color {
        val strip = compose.onNodeWithTag(TAB_STRIP_TAG).fetchSemanticsNode().boundsInRoot
        val pixels = compose.onNode(hasTestTag(TAB_STRIP_TAG)).captureToImage().toPixelMap()
        val chip = chips()[index]
        return pixels[(chip.center.x - strip.left).toInt(), (chip.top + 4.dp.px() - strip.top).toInt()]
    }

    private fun distance(
        a: Color,
        b: Color,
    ) = maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue))

    // Tab groups

    private fun grouped(
        collapsed: Boolean,
        active: Int = 0,
    ): List<TabStripItem> {
        val group = TabStripGroup("g", "", TabGroupColor.Teal, collapsed, count = 3)
        return tabs(3, active).map { it.copy(group = group) }
    }

    @Test
    fun aGroupStandsOnOneUnbrokenTint() = assertUnbrokenTint()

    @Test
    fun soItDoesReadFromRightToLeft() {
        direction = LayoutDirection.Rtl
        assertUnbrokenTint()
    }

    /** Along the chips' top edge, clear of the label's tag and what is on the chips, from the label to the active tab. */
    private fun assertUnbrokenTint() {
        dark = true
        show(grouped(collapsed = false, active = 2))
        val strip = compose.onNodeWithTag(TAB_STRIP_TAG).fetchSemanticsNode().boundsInRoot
        val active = chip("Tab 2").boundsPx()
        val y = (active.top + 2.dp.px() - strip.top).toInt()
        val along =
            if (direction == LayoutDirection.Ltr) {
                24.dp.px().toInt()..(active.left - 6.dp.px() - strip.left).toInt()
            } else {
                (active.right + 6.dp.px() - strip.left).toInt()..(strip.width - 24.dp.px()).toInt()
            }
        assertTrue("it spans the label and two chips", along.count() > 300.dp.px())

        fun colors() =
            compose.onNodeWithTag(TAB_STRIP_TAG).captureToImage().toPixelMap().let { pixels ->
                along.map { pixels[it, y] }
            }
        val tint = colors()
        tint.forEachIndexed { x, color -> assertTrue("a seam at $x", distance(tint[0], color) < 0.02f) }
        compose.runOnIdle { shown = tabs(3, active = 2) }
        assertTrue("it is tinted", distance(tint[0], colors()[0]) > 0.02f)
    }

    @Test
    fun groupingTheFirstTabsOfALongStripShowsTheirLabel() {
        show(tabs(14))
        val group = TabStripGroup("g", "", TabGroupColor.Teal, isCollapsed = false, count = 2)
        compose.runOnIdle { shown = shown.mapIndexed { index, tab -> if (index < 2) tab.copy(group = group) else tab } }
        val strip = compose.onNodeWithTag(TAB_STRIP_TAG).boundsPx()
        assertNear(strip.left + 4.dp.px(), compose.onNodeWithTag(TAB_STRIP_GROUP_TAG).boundsPx().left)
    }

    @Test
    fun foldingAGroupResizesItsChipsWithoutAJump() {
        show(grouped(collapsed = false))
        val open = chips()[0].width
        compose.mainClock.autoAdvance = false
        for (collapsed in listOf(true, false)) {
            val from = chips()[0].width
            shown = grouped(collapsed)
            val widths = mutableListOf(from)
            repeat(60) {
                compose.mainClock.advanceTimeByFrame()
                widths += chips()[0].width
                // The close control keeps to the chip's end all the way.
                val close = compose.onAllNodesWithTag(TAB_CHIP_CLOSE_TAG, useUnmergedTree = true)[0].boundsPx()
                assertNear(chips()[0].right, close.right)
            }
            val whole = abs(widths.last() - from)
            assertTrue("it is resized", whole > 24.dp.px())
            val largest = widths.zipWithNext { a, b -> abs(b - a) }.max()
            assertTrue("$largest of $whole in one frame", largest < whole / 4)
        }
        assertNear(open, chips()[0].width)
    }

    @Test
    fun aChipFoldingAwayTakesNoTouch() {
        show(grouped(collapsed = false))
        compose.mainClock.autoAdvance = false
        shown = grouped(collapsed = true)
        compose.waitForIdle()
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        chip("Tab 1").assertIsNotEnabled()
        // Nor does it gain a close control as the chips around it get the room for one.
        compose.onAllNodesWithTag(TAB_CHIP_CLOSE_TAG, useUnmergedTree = true).assertCountEquals(1)
        repeat(60) { compose.mainClock.advanceTimeByFrame() }
        chip("Tab 1").assertDoesNotExist()
    }

    // The new tab end

    @Test
    fun newTabSitsAtTheStripsEndInsetAsTheChipsAre() {
        show(tabs(2))
        val strip = compose.onNodeWithTag(TAB_STRIP_TAG).boundsPx()
        val button = compose.onNodeWithTag(TAB_STRIP_NEW_TAG).boundsPx()

        assertNear(48.dp.px(), button.width)
        assertNear(48.dp.px(), button.height)
        // Inset as the chips are, so its highlight's curve follows the strip's end.
        assertNear(strip.right - 4.dp.px(), button.right)
        assertNear(strip.center.y, button.center.y)
    }

    @Test
    fun chipsAtRestStayClearOfTheFeatherAndScrollUnderTheButton() {
        show(tabs(14, active = 13))
        val button = compose.onNodeWithTag(TAB_STRIP_NEW_TAG).boundsPx()
        // Scrolled to the end, the active chip and its close control sit wholly before the feather.
        val active = chip("Tab 13").boundsPx()
        assertTrue(active.right <= button.left - NEW_TAB_FEATHER.px() + 1f)

        // Scrolled back a little, a chip runs on under the button instead of stopping at it.
        compose.runOnIdle { runBlocking { list.scrollBy(-60.dp.px()) } }
        val under =
            compose
                .onAllNodesWithTag(TAB_CHIP_TAG)
                .fetchSemanticsNodes()
                .map { it.boundsInRoot }
                .any { it.left < button.left && it.right > button.left + 24.dp.px() }
        assertTrue("a chip passes under the button", under)
        // And the strip still draws, blur and feather included.
        compose.onNodeWithTag(TAB_STRIP_TAG).captureToImage()
    }

    @Test
    fun theCloseControlIsACircleLaidOverTheChipsTrailingEnd() {
        show(tabs(2))
        val chip = chip("Tab 0").boundsPx()
        val close = compose.onAllNodesWithTag(TAB_CHIP_CLOSE_TAG, useUnmergedTree = true)[0].boundsPx()

        // One surface spans the whole chip, under the close control.
        assertTrue(close.left > chip.left && close.right <= chip.right + 1f)
        assertNear(chip.right, close.right)
        assertNear(48.dp.px(), close.width)
        assertNear(48.dp.px(), close.height)
        // The title stops short of the close control.
        val title =
            compose.onNode(
                hasText("Tab 0") and hasAnyAncestor(hasTestTag(TAB_CHIP_TAG)),
                useUnmergedTree = true,
            )
        assertTrue(title.boundsPx().right <= close.left + 1f)
    }

    // Swipes

    @Test
    fun swipingUpAnywhereOnTheStripOpensTheSwitcher() {
        show(tabs(3))

        compose.onNodeWithTag(TAB_STRIP_TAG).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
        chip("Tab 1").performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }
        compose.onNodeWithTag(TAB_STRIP_NEW_TAG).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }

        assertEquals(3, swipesUp)
        // None of them tapped what it started on.
        assertEquals(emptyList<String>(), selected)
        assertEquals(0, newTabs)
    }

    @Test
    fun aSwipeUpFromACloseControlNeitherClosesNorSelects() {
        show(tabs(2))
        compose.onAllNodesWithTag(TAB_CHIP_CLOSE_TAG, useUnmergedTree = true)[0].performTouchInput {
            swipeUp(startY = bottom, endY = top - 200f)
        }

        assertEquals(1, swipesUp)
        assertEquals(emptyList<String>(), closed)
        assertEquals(emptyList<String>(), selected)
    }

    @Test
    fun aSwipeCommitsOnlyWhenTheLastFingerLifts() {
        show(tabs(2))
        val strip = compose.onNodeWithTag(TAB_STRIP_TAG)
        strip.performTouchInput {
            down(0, Offset(width * 0.3f, centerY))
            moveBy(0, Offset(0f, -80.dp.toPx()))
            down(1, Offset(width * 0.6f, centerY))
            up(0)
        }
        // The second finger still holds the swipe, and can take it back.
        assertEquals(0, swipesUp)
        strip.performTouchInput {
            moveBy(1, Offset(0f, 60.dp.toPx()))
            up(1)
        }
        assertEquals(0, swipesUp)
        assertEquals(emptyList<String>(), selected)
    }

    @Test
    fun aStripOnItsWayOutTakesNoSwipe() {
        swipeable = false
        show(tabs(2))
        compose.onNodeWithTag(TAB_STRIP_TAG).performTouchInput { swipeUp(startY = bottom, endY = top - 200f) }

        assertEquals(0, swipesUp)
    }

    @Test
    fun aShortLiftDoesNothingAndDoesNotTapTheChip() {
        show(tabs(2))
        chip("Tab 1").performTouchInput {
            down(center)
            moveBy(Offset(0f, -12.dp.toPx()))
            moveBy(Offset(0f, -12.dp.toPx()))
            up()
        }

        assertEquals(0, swipesUp)
        assertEquals(emptyList<String>(), selected)
    }

    @Test
    fun aSidewaysDragScrollsTheListAndStaysAScrollWhenItDriftsUp() {
        show(tabs(14))
        val start = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset

        compose.onNodeWithTag(TAB_STRIP_TAG).performTouchInput {
            down(Offset(width * 0.8f, centerY))
            // Past the slop sideways first, then well up: still the list's.
            moveBy(Offset(-40.dp.toPx(), 0f))
            moveBy(Offset(-120.dp.toPx(), -10.dp.toPx()))
            moveBy(Offset(-20.dp.toPx(), -80.dp.toPx()))
            up()
        }

        assertEquals(0, swipesUp)
        assertEquals(emptyList<String>(), selected)
        assertTrue(list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset != start)
        assertTrue(list.firstVisibleItemIndex > 0)
    }

    @Test
    fun aFlingAcrossTheStripScrollsItWithoutOpeningTheSwitcher() {
        show(tabs(14))
        compose.onNodeWithTag(TAB_STRIP_TAG).performTouchInput {
            swipe(
                start = Offset(width * 0.8f, centerY),
                end = Offset(width * 0.1f, centerY - 20f),
                durationMillis = 300,
            )
        }

        assertEquals(0, swipesUp)
        assertTrue(list.firstVisibleItemIndex > 0)
    }

    /** The color just inside the edge of the active (first) chip's monogram, clear of its letter. */
    private fun monogramFill(): Color {
        compose.waitForIdle()
        val node =
            compose
                .onAllNodesWithTag(TAB_MONOGRAM_TAG, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .first()
        val pixels = compose.onNode(hasTestTag(TAB_STRIP_TAG)).captureToImage().toPixelMap()
        val strip = compose.onNodeWithTag(TAB_STRIP_TAG).fetchSemanticsNode().boundsInRoot
        val bounds = node.boundsInRoot
        val x = (bounds.left + bounds.width * 0.15f - strip.left).toInt()
        val y = (bounds.center.y - strip.top).toInt()
        return pixels[x, y]
    }

    private fun assertSameColor(
        expected: Color,
        actual: Color,
    ) {
        val close =
            abs(expected.red - actual.red) < 0.02f &&
                abs(expected.green - actual.green) < 0.02f &&
                abs(expected.blue - actual.blue) < 0.02f
        assertTrue("expected $expected, was $actual", close)
    }

    private fun SemanticsNodeInteraction.boundsPx() =
        getBoundsInRoot().let { Rect(it.left.px(), it.top.px(), it.right.px(), it.bottom.px()) }

    private fun Dp.px(): Float = value * compose.activity.resources.displayMetrics.density

    private fun assertNear(
        expected: Float,
        actual: Float,
    ) = assertTrue("expected $expected, was $actual", abs(expected - actual) <= 1.5f.dp.px())
}
