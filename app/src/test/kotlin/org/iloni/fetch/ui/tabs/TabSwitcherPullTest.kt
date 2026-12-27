package org.iloni.fetch.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.browser.TabGroup
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.bar.BarAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The page under a finger on its way into the switcher, and what letting go makes of it. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class TabSwitcherPullTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var open by mutableStateOf(false)
    private var showingPrivate by mutableStateOf(false)
    private var tabs by mutableStateOf(state((1..4).map { "t$it" }, active = "t2"))
    private var reducedMotion by mutableStateOf(false)
    private lateinit var pull: SwitcherPull
    private var now = 1_000L
    private var bar: BarAnchor? = null
    private var density by mutableStateOf<Float?>(null)

    /** Where the split view's panes are, in dp. */
    private var panes = emptyMap<SplitSlot, Rect>()
    private val asked = AskedPictures()
    private val picker = TabPicker()

    private fun show() {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                val screen = density?.let(::Density) ?: LocalDensity.current
                CompositionLocalProvider(LocalDensity provides screen) {
                    pull = rememberSwitcherPull()
                    Box(Modifier.fillMaxSize().background(PAGE)) {
                        TabSwitcherHost(
                            open = open,
                            tabs = tabs,
                            showingPrivate = showingPrivate,
                            callbacks =
                                TabSwitcherCallbacks(
                                    onSelect = {},
                                    onClose = {},
                                    onNewTab = { _, _ ->
                                        tabs = state(tabs.normalTabs.map { it.id } + "new", active = "new")
                                        open = false
                                    },
                                    onShowPrivate = {},
                                    onDismiss = { open = false },
                                ),
                            title = { it.title },
                            host = { it.url },
                            pictures = asked,
                            pull = pull,
                            bar = bar,
                            panes = { slot -> panes[slot]?.let(::inPx) },
                            picker = picker,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun px(dp: Int): Float = with(compose.density) { dp.dp.toPx() }

    private fun inPx(dp: Rect): Rect {
        val scale = compose.density.density
        return Rect(dp.left * scale, dp.top * scale, dp.right * scale, dp.bottom * scale)
    }

    /** A lift whose page has caught up with the finger. */
    private fun hold(
        up: Int,
        across: Int = 0,
        from: Int = LIFT_Y,
    ) {
        liftTo(1, from = from)
        liftTo(up, across, from = from)
        advance(CAUGHT_UP_MS)
    }

    /** The finger [up] above and [across] from where it went down on the bar at [LIFT_X] and [from], in dp. */
    private fun liftTo(
        up: Int,
        across: Int = 0,
        after: Long = 200,
        from: Int = LIFT_Y,
    ) {
        now += after
        compose.runOnUiThread {
            pull.lift(Offset(px(across), -px(up)), Offset(px(LIFT_X), px(from)), now, downMillis = 0L)
        }
        advance(FRAME_MS)
    }

    private fun letGo(released: Boolean = true): Boolean {
        var opens = false
        compose.runOnUiThread {
            opens = pull.onPullEnd(released, now + 200)
            if (opens) open = true
        }
        return opens
    }

    private fun advance(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun hero(): Rect? = heroes().singleOrNull()

    /** The page in the finger's hold last. Not cut off by the screen's edges. */
    private fun heroes(): List<Rect> =
        compose
            .onAllNodes(hasTestTag(TAB_HERO_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced }
            .map { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    private fun present(tag: String) =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun page(): Rect = compose.onNodeWithTag(TAB_SWITCHER_TAG).fetchSemanticsNode().boundsInRoot

    @Test
    fun liftedByItsEndThePageKeepsItUnderTheFinger() {
        show()
        liftTo(1)
        var last = Float.MAX_VALUE
        for ((up, across) in listOf(60 to 0, 140 to 30, 300 to -60, 520 to 90)) {
            liftTo(up, across)
            advance(CAUGHT_UP_MS)
            val hero = hero()!!
            val page = page()
            // As far along the page as it was, though the card has cut the page's end off by then.
            val held = hero.topLeft.y + px(LIFT_Y) / page.height * hero.height
            assertEquals("up at $up", px(LIFT_Y - up), held, 2f)
            val sideways = hero.left + px(LIFT_X) * (hero.width / page.width)
            assertEquals("across at $up", px(LIFT_X + across), sideways, 2f)
            assertTrue("it shrinks", hero.width < last - 1f)
            last = hero.width
        }
        // Back down at the bar it is the page again, wherever the finger is sideways.
        liftTo(-10, across = 90)
        advance(CAUGHT_UP_MS)
        assertEquals(page().left, hero()!!.left, 1f)
        assertEquals(page().bottom, hero()!!.bottom, 1f)
        assertFalse("not open", open)
    }

    /** Its place opens in the switcher only as it gets there: any sooner, it is seen there and in flight at once. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aPageLetGoOverTheUpperHalfIsSeenOnceAllTheWayThere() {
        show()
        val whole = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val half = Rect(whole.left, whole.top, whole.right, whole.height * 0.45f)
        picker.pageFor = { _, _, madeRoom -> RoundRect(lerp(whole, half, madeRoom)) }
        pull.splitHeight = whole.height
        hold(up = 560)
        assertEquals(DropTarget.Split, pull.target)

        fun openings(): Int {
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            return (0 until pixels.height step 8).sumOf { y ->
                (0 until pixels.width step 8).count { x -> pixels[x, y] == PAGE }
            }
        }
        assertEquals("in hand", 0, openings())
        compose.runOnUiThread {
            assertFalse("the switcher stays shut", pull.onPullEnd(released = true, timeMillis = now + 200))
            picker.begin("t2")
        }
        val open = mutableListOf<Boolean>()
        while (hero() != null) {
            open += openings() > 0
            advance(FRAME_MS)
            assertTrue("it gets there", open.size < 200)
        }
        assertTrue("it flew there", open.size > 5)
        assertEquals("not before its last frame", emptyList<Boolean>(), open.dropLast(1).filter { it })
        assertTrue("now the page itself shows", openings() > 100)
    }

    @Test
    fun thePageCatchesUpWithAFingerThatIsAheadRatherThanJumping() {
        show()
        liftTo(1)
        liftTo(150)
        val first = hero()
        advance(FRAME_MS)
        val tops = mutableListOf((first ?: hero()!!).top)
        repeat(12) {
            advance(FRAME_MS)
            tops += hero()!!.top
        }
        // The page's foot is what the finger has, so its top goes down as it shrinks.
        val rest = tops.last()
        assertTrue("it starts near the top: $tops", tops.first() < rest * 0.7f)
        assertTrue("it only goes down: $tops", tops.zipWithNext().all { (a, b) -> b >= a - 0.5f })
    }

    @Test
    fun letGoItGoesOnFromWhereItIsAndLandsOnItsCard() {
        show()
        hold(200, across = 40)
        val held = hero()!!
        assertTrue(letGo())
        assertPathWithoutJumps(held)
        settle()
        assertTrue(present(TAB_SWITCHER_TAG))
        assertFalse("the hero has landed", present(TAB_HERO_TAG))
        assertEquals(SwitcherPull.Phase.Idle, pull.phase)
        assertFalse(pull.recordsPage)
    }

    @Test
    fun calledOffItGoesBackToThePageWithoutAJump() {
        show()
        hold(80, across = 40)
        val held = hero()!!
        assertFalse(letGo())
        assertPathWithoutJumps(held)
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
        assertFalse(open)
        assertEquals(SwitcherPull.Phase.Idle, pull.phase)

        // And can be taken again.
        hold(200)
        assertTrue(letGo())
        settle()
        assertTrue(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun aFlickOverBeforeTheCardsAreLaidOutOpensAllTheSame() {
        show()
        val touched = now
        for (up in listOf(1, 30, 60)) {
            now += 10
            compose.runOnUiThread { pull.lift(Offset(0f, -px(up)), Offset(px(LIFT_X), px(LIFT_Y)), now, touched) }
        }
        compose.runOnUiThread { open = pull.onPullEnd(released = true, timeMillis = now + 5) }
        assertTrue(open)
        settle()
        assertTrue(present(TAB_SWITCHER_TAG))
        assertEquals(SwitcherPull.Phase.Idle, pull.phase)
    }

    @Test
    fun anotherFingerCallsItOffAndTouchesNothing() {
        show()
        hold(200)
        compose.onNodeWithTag(TAB_SWITCHER_TAG).performTouchInput {
            down(center)
            up()
        }
        assertFalse("the finger that is left opens nothing", letGo())
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun droppedItIsGoneAtOnce() {
        show()
        hold(200)
        compose.runOnUiThread { pull.callOff(atOnce = true) }
        advance(FRAME_MS * 2)
        assertFalse(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun aFoldToAnotherDensityOnTheWayBackLeavesNothingBehind() {
        show()
        hold(200)
        letGo(released = false)
        advance(FRAME_MS * 3)
        assertTrue(present(TAB_HERO_TAG))
        val before = pull
        density = 3f
        advance(FRAME_MS * 3)
        assertEquals(before, pull)
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
        assertEquals(SwitcherPull.Phase.Idle, pull.phase)
    }

    @Test
    fun aCardFarDownALongListInAFoldedGroupIsStillFlownTo() {
        val many =
            state((1..30).map { "t$it" }, active = "t9").let { state ->
                state.copy(
                    normalTabs =
                        state.normalTabs.mapIndexed { i, tab ->
                            if (i in
                                6..11
                            ) {
                                tab.copy(groupId = "g")
                            } else {
                                tab
                            }
                        },
                    normalGroups = listOf(TabGroup("g", "Trip", TabGroupColor.entries.first(), isCollapsed = true)),
                )
            }
        tabs = many
        show()
        hold(200)
        assertTrue(hero()!!.width < page().width)
        assertTrue(letGo())
        settle()
        assertTrue(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun aPrivateTabIsTakenIntoThePrivateTabs() {
        tabs =
            tabs.copy(
                privateTabs = listOf(TabModel("p", isPrivate = true, url = "https://p.example/", title = "P")),
                activePrivateTabId = "p",
                mode = org.iloni.fetch.browser.BrowsingMode.Private,
            )
        showingPrivate = true
        show()
        hold(200)
        assertTrue(hero()!!.width < page().width)
        assertTrue(letGo())
        settle()
        assertTrue(present(PRIVATE_TAB_GRID_TAG))
    }

    private fun split(
        first: String,
        second: String,
        at: Map<SplitSlot, Rect>,
    ) {
        tabs = tabs.copy(normalSplit = SplitPair(first, second))
        panes = at
    }

    @Test
    fun inSplitViewBothPagesGoWithTheFingerOneAboveTheOther() {
        split("t2", "t3", ABOVE_EACH_OTHER)
        show()
        liftTo(1)
        val (upperPane, lowerPane) = panes.values.map(::inPx)
        var last = Float.MAX_VALUE
        for ((up, across) in listOf(60 to 0, 140 to 30, 300 to -60, 520 to 90)) {
            liftTo(up, across)
            advance(CAUGHT_UP_MS)
            val (upper, lower) = heroes()
            // The finger is over the lower page, though the upper one has the focus.
            val held = lower.top + (px(LIFT_Y) - lowerPane.top) / lowerPane.height * lower.height
            assertEquals("up at $up", px(LIFT_Y - up), held, 2f)
            val sideways = lower.left + (px(LIFT_X) - lowerPane.left) * (lower.width / lowerPane.width)
            assertEquals("across at $up", px(LIFT_X + across), sideways, 2f)
            assertTrue("it shrinks", lower.width < last - 1f)
            assertEquals("the other with it, at $up", lower.width, upper.width, 2f)
            assertEquals("right above it, at $up", lower.left, upper.left, 2f)
            assertTrue("still in sight at $up: $upper", upper.top >= upperPane.top - 1f)
            if (up < 300) {
                val gap = (lowerPane.top - upperPane.bottom) * lower.width / lowerPane.width
                assertEquals("as close at $up", gap, lower.top - upper.bottom, 2f)
            }
            last = lower.width
        }
        liftTo(-10, across = 90)
        advance(CAUGHT_UP_MS)
        assertInPanes(upperPane, lowerPane)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun orSideBySide() {
        split("t2", "t3", SIDE_BY_SIDE)
        show()
        val (left, right) = panes.values.map(::inPx)
        hold(200, across = 40)
        // The finger is on the left.
        val (other, held) = heroes()
        assertEquals(px(LIFT_X + 40), held.left + (px(LIFT_X) - left.left) * (held.width / left.width), 2f)
        assertEquals("beside it", (right.left - left.right) * held.width / left.width, other.left - held.right, 2f)
        assertTrue(letGo())
        assertPathWithoutJumps(listOf(other, held))
        settle()
        assertTrue(present(TAB_SWITCHER_TAG))
        assertFalse(present(TAB_HERO_TAG))
    }

    /** Where no card shows its whole picture between the screen's top and the dock. */
    @Test
    @Config(qualifiers = "w914dp-h411dp-land")
    fun onAPhoneOnItsSideTheyGoTooAndLandOnTheirCards() {
        split("t2", "t3", ON_ITS_SIDE)
        show()
        hold(60)
        val held = heroes()
        assertEquals("both are in hand", 2, held.size)
        val (left, right) = held.sortedBy { it.left }
        assertTrue("$left is beside $right", left.right < right.left)
        assertTrue("they shrink", left.width < inPx(ON_ITS_SIDE.getValue(SplitSlot.First)).width * 0.95f)
        hold(140)
        val higher = heroes()
        assertTrue(letGo())
        // The newer tab's card is at the left of the older one's, so the pages pass each other.
        val last = assertPathWithoutJumps(higher)
        settle()
        val cards = pictures()
        // The one the finger has comes last.
        for ((page, tab) in last zip listOf("t3", "t2")) {
            val card = cards.getValue(tab)
            assertTrue("$page to $card", (page.topLeft - card.topLeft).getDistance() < px(8))
        }
        assertFalse(present(TAB_HERO_TAG))
    }

    @Test
    fun letGoBothPagesOfASplitViewLandOnTheirOwnCards() {
        split("t2", "t3", ABOVE_EACH_OTHER)
        show()
        hold(200, across = 40)
        val held = heroes()
        assertEquals(2, held.size)
        assertTrue(letGo())
        val last = assertPathWithoutJumps(held)
        settle()
        assertFalse(present(TAB_HERO_TAG))
        assertFalse(pull.recordsPage)
        val cards = pictures()
        for ((page, tab) in last zip listOf("t2", "t3")) {
            val card = cards.getValue(tab)
            assertTrue("$tab from $page to $card", (page.topLeft - card.topLeft).getDistance() < px(8))
            assertEquals(tab, card.width, page.width, px(4))
        }
    }

    @Test
    fun letGoTooEarlyBothPagesOfASplitViewGoBackToTheirPanes() {
        split("t2", "t3", ABOVE_EACH_OTHER)
        show()
        hold(80, across = 40)
        assertFalse(letGo())
        val (upper, lower) = assertPathWithoutJumps(heroes())
        val (upperPane, lowerPane) = panes.values.map(::inPx)
        assertTrue("$upper", (upper.topLeft - upperPane.topLeft).getDistance() < px(4))
        assertTrue("$lower", (lower.topLeft - lowerPane.topLeft).getDistance() < px(4))
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
        assertEquals(SwitcherPull.Phase.Idle, pull.phase)
    }

    @Test
    fun thePairOfASplitViewComesOutOfAFoldedGroupToo() {
        tabs =
            tabs.copy(
                normalTabs = tabs.normalTabs.map { if (it.id in listOf("t2", "t3")) it.copy(groupId = "g") else it },
                normalGroups = listOf(TabGroup("g", "Trip", TabGroupColor.entries.first(), isCollapsed = true)),
            )
        split("t3", "t2", ABOVE_EACH_OTHER)
        show()
        hold(200)
        val held = heroes()
        assertEquals(2, held.size)
        assertTrue(letGo())
        assertPathWithoutJumps(held)
        settle()
        assertEquals(4, cards())
    }

    @Test
    fun aPageOfASplitViewLeavesTowardItsCardFarUpTheGrid() {
        val (page, card) = landWithACardOutOfSight(active = "t39", other = "t2")
        assertEquals("$page is all but off the top", 0f, page.bottom, px(8))
        assertEquals("in its card's column", card.left, page.left, px(8))
    }

    @Test
    fun orFarDownIt() {
        val (page, card) = landWithACardOutOfSight(active = "t2", other = "t39")
        assertEquals("$page is all but off the bottom", page().bottom, page.top, px(8))
        assertEquals("in its card's column", card.left, page.left, px(8))
    }

    /** Lets go of [active] and [other], and returns where the latter was last seen and a card of its column. */
    private fun landWithACardOutOfSight(
        active: String,
        other: String,
    ): Pair<Rect, Rect> {
        tabs = state((1..40).map { "t$it" }, active = active)
        split(active, other, ABOVE_EACH_OTHER)
        show()
        hold(140)
        val held = heroes()
        assertEquals("both are in hand", 2, held.size)
        assertEquals("as large as each other", held[1].width, held[0].width, 2f)
        assertTrue(letGo())
        // Further than to any card in sight, and so faster.
        val (led, last) = assertPathWithoutJumps(held, limit = px(MAX_STEP) * 1.25f)
        settle()
        val cards = pictures()
        assertFalse("its card is out of sight", other in cards)
        assertTrue("$led to its card", (led.topLeft - cards.getValue(active).topLeft).getDistance() < px(8))
        assertFalse(present(TAB_HERO_TAG))

        fun column(tab: String) = tab.drop(1).toInt() % 2
        // One laid out beyond the screen has no bounds to go by.
        return last to cards.entries.first { column(it.key) == column(other) && it.value.width > px(50) }.value
    }

    @Test
    fun aPageOfASplitViewWhoseCardIsOutOfSightComesBackWithItsPicture() {
        tabs = state((1..40).map { "t$it" }, active = "t39")
        split("t39", "t2", ABOVE_EACH_OTHER)
        show()
        compose.runOnUiThread { open = true }
        settle()
        assertFalse("it has a card to read it", "t2" in pictures())
        asked.tabs.clear()
        choose("t39")
        advance(FRAME_MS * 3)
        assertEquals("both are on their way back", 2, heroes().size)
        assertTrue("only ${asked.tabs} were read", "t2" in asked.tabs)
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land")
    fun aPageAloneFollowsTheFingerOnAPhoneOnItsSideToo() {
        show()
        hold(60, from = LIFT_Y_ON_ITS_SIDE)
        val early = hero()!!
        assertTrue("it shrinks: $early", early.width < page().width * 0.95f)
        hold(140, across = 30, from = LIFT_Y_ON_ITS_SIDE)
        val held = hero()!!
        val under = held.top + px(LIFT_Y_ON_ITS_SIDE) / page().height * held.height
        assertEquals("it stays under the finger", px(LIFT_Y_ON_ITS_SIDE - 140), under, 2f)
        assertTrue(letGo())
        val last = assertPathWithoutJumps(listOf(held)).single()
        settle()
        val card = pictures().getValue("t2")
        assertTrue("$last to $card", (last.topLeft - card.topLeft).getDistance() < px(8))
        assertFalse(present(TAB_HERO_TAG))
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land")
    fun andGoesBackThereToo() {
        show()
        hold(80, from = LIFT_Y_ON_ITS_SIDE)
        val held = hero()!!
        assertFalse(letGo())
        val last = assertPathWithoutJumps(listOf(held)).single()
        assertTrue("$last is back", last.topLeft.getDistance() < px(4))
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun aCardThatIsNotLaidOutIsWhereThePlanHasIt() {
        val metrics = SwitcherMetrics(width = 400, columns = 2, gap = 10, inset = 6, header = 48)
        val cards = (1..6).map { TabCard("t$it", "t$it", "", isActive = false, groupId = if (it > 4) "g" else null) }
        val group = TabGroup("g", "Trip", TabGroupColor.entries.first())
        val plan = switcherPlan(switcherEntries(cards, listOf(group), emptySet()), metrics)
        for (isRtl in listOf(false, true)) {
            // As the grid lays them out, 30 from the left and scrolled by 700, each with its picture inside.
            val all =
                plan.places.filterIsInstance<SwitcherPlace.Card>().associate { place ->
                    val bounds = place.bounds
                    val left = 30f + if (isRtl) metrics.width - bounds.right else bounds.left
                    val top = bounds.top - 700f
                    place.key to Rect(left + 4, top + 48, left + bounds.width - 4, top + bounds.height - 4)
                }
            val planned = PlannedCards(plan, isRtl)
            for ((known, bounds) in all) {
                val found = all.keys.associateWith { planned.pictureOf(it, mapOf(known to bounds)) }
                assertEquals("from $known, right to left: $isRtl", all, found)
            }
            assertNull(planned.pictureOf("gone", all))
            assertNull("nothing to go by", planned.pictureOf("t1", emptyMap()))
        }
    }

    @Test
    fun theFirstFrameOfASplitViewHasTheCardsOfBothPages() {
        tabs = state((1..8).map { "t$it" }, active = "t8")
        split("t8", "t3", ABOVE_EACH_OTHER)
        show()
        liftTo(1)
        assertTrue("${pictures().keys}", pictures().keys.containsAll(listOf("t3", "t8")))
        assertTrue("${cards()} at once", cards() < 8)
    }

    @Test
    fun openedAndLeftWithoutAFingerBothPagesOfASplitViewFly() {
        split("t2", "t3", ABOVE_EACH_OTHER)
        show()
        val inPanes = panes.values.map(::inPx)
        compose.runOnUiThread { open = true }
        advance(FRAME_MS * 5)
        val early = heroes()
        assertEquals(2, early.size)
        // The focused page is on top here, as no finger has either.
        for ((page, pane) in early.sortedBy { it.top } zip inPanes) {
            assertTrue("$page is on its way from $pane", (page.topLeft - pane.topLeft).getDistance() < px(90))
        }
        settle()
        assertFalse(present(TAB_HERO_TAG))
        choose("t3")
        advance(FRAME_MS * 3)
        assertFalse(open)
        val last = assertPathWithoutJumps(heroes()).sortedBy { it.top }
        for ((page, pane) in last zip inPanes) {
            assertTrue("$page is back in $pane", (page.topLeft - pane.topLeft).getDistance() < px(8))
        }
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun theOtherCardsOfASplitViewNeverJump() {
        split("t2", "t3", ABOVE_EACH_OTHER)
        assertOthersNeverJump()
    }

    private fun assertInPanes(vararg expected: Rect) {
        for ((page, pane) in heroes() zip expected) {
            assertEquals("$page in $pane", 0f, (page.topLeft - pane.topLeft).getDistance(), 2f)
            assertEquals("$page in $pane", 0f, (page.bottomRight - pane.bottomRight).getDistance(), 2f)
        }
    }

    private fun choose(tab: String) {
        compose.onAllNodes(hasTestTag(TAB_CARD_TAG))[pictures().keys.indexOf(tab)].performClick()
    }

    /** Where each card shows its picture, by its tab. */
    private fun pictures(): Map<String, Rect> =
        compose
            .onAllNodes(hasTestTag(TAB_CARD_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .associate { card ->
                val all =
                    generateSequence(listOf(card)) { nodes -> nodes.flatMap { it.children }.ifEmpty { null } }.flatten()
                val texts = all.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
                val tab = texts.first { it.matches(Regex("t[0-9]+")) }
                val bounds = card.boundsInRoot
                val inset = px(4)
                tab to Rect(bounds.left + inset, bounds.top + px(48), bounds.right - inset, bounds.bottom - inset)
            }

    @Test
    fun withReducedMotionNothingFollowsAndLettingGoStillOpens() {
        reducedMotion = true
        show()
        hold(80)
        assertFalse(present(TAB_SWITCHER_TAG))
        assertFalse(letGo())
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
        hold(200)
        assertFalse(present(TAB_SWITCHER_TAG))
        assertTrue(letGo())
        settle()
        assertTrue(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun theFirstFrameHasOnlyTheCardThePageGoesTo() {
        tabs = state((1..8).map { "t$it" }, active = "t7")
        show()
        liftTo(1)
        val first = cards()
        advance(FRAME_MS * 3)
        val then = cards()
        advance(CAUGHT_UP_MS)
        assertTrue("$first, then $then of ${cards()}", first in 1 until then && then < cards())
        assertEquals(8, cards())
    }

    @Test
    fun aTabJustOpenedFromTheSwitcherIsTakenToItsOwnCard() {
        show()
        compose.runOnUiThread { open = true }
        settle()
        compose.onNodeWithTag(TAB_NEW_TAG).performClick()
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
        hold(200)
        assertTrue("the page is in hand", hero()!!.width < page().width)
        assertEquals(5, cards())
    }

    @Test
    fun aTabJustOpenedFromTheSwitcherGoesBackToItsPageInSight() {
        show()
        compose.runOnUiThread { open = true }
        settle()
        compose.onNodeWithTag(TAB_NEW_TAG).performClick()
        settle()
        hold(80)
        val held = hero()!!
        assertFalse(letGo())
        assertPathWithoutJumps(held)
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun anotherTabPickedBeforeThePageHasLandedGrowsOutOfItsCard() {
        show()
        hold(200)
        assertTrue(letGo())
        advance(FRAME_MS * 4)
        assertTrue("still on its way", present(TAB_HERO_TAG))
        choose("t3")
        advance(FRAME_MS * 2)
        assertFalse(open)
        assertTrue("the picked tab's page grows", present(TAB_HERO_TAG))
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun thePageIsSaidToBeAwayUntilItIsBack() {
        show()
        hold(80)
        val held = pull.pageAway
        assertTrue(held > 0f)
        letGo()
        advance(FRAME_MS * 3)
        assertTrue("on its way back", pull.pageAway > 0f && pull.pageAway < held)
        settle()
        assertEquals(0f, pull.pageAway, 0f)
    }

    @Test
    fun theOtherCardsDoNotFollowTheFinger() {
        show()
        liftTo(1)
        liftTo(140)
        advance(CAUGHT_UP_MS)
        val before = others()
        val page = hero()!!
        liftTo(140, across = 90)
        advance(CAUGHT_UP_MS)
        assertTrue("the page does", hero()!!.left > page.left + px(80))
        assertStill("sideways", before, others(), within = 0.5f)
        letGo(released = false)
        settle()
    }

    @Test
    fun theOtherCardsAreAtRestWellBeforeThePageIs() {
        show()
        // 77% in.
        hold(490)
        val held = others()
        assertTrue(letGo())
        settle()
        assertStill("to rest", others(), held, within = 0.5f)
    }

    @Test
    fun theOtherCardsGoOnWithoutAJumpHoweverTheDragEnds() = assertOthersNeverJump()

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun norDoTheyJumpUnfolded() = assertOthersNeverJump()

    @Test
    fun norDoTheyJumpWithThePagesCardAtEitherEndOfALongGrid() {
        val ids = (1..30).map { "t$it" }
        tabs = state(ids, active = ids.first())
        show()
        for (id in listOf(ids.first(), ids.last())) {
            tabs = state(ids, active = id)
            // Composed before the finger comes down, as it always is.
            settle()
            assertOthersNeverJump(isShown = true)
        }
    }

    @Test
    fun theOnlyTabIsTakenInAndBackAsWell() {
        tabs = state(listOf("t1"), active = "t1")
        show()
        hold(80, across = 40)
        val held = hero()!!
        assertTrue(others().isEmpty())
        assertFalse(letGo())
        assertPathWithoutJumps(held)
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
        hold(200)
        assertTrue(letGo())
        settle()
        assertEquals(1, cards())
    }

    @Test
    fun openedWithoutAFingerTheGridZoomsWithThePage() {
        show()
        compose.runOnUiThread { open = true }
        advance(FRAME_MS * 4)
        val early = others()
        settle()
        val rest = others()
        val way = early.maxOf { (id, at) -> (at - rest.getValue(id)).getDistance() }
        assertTrue("$way", way > px(60))
    }

    /** Let go to open, let go to return and turned back under the finger. */
    private fun assertOthersNeverJump(isShown: Boolean = false) {
        if (!isShown) show()
        for (up in listOf(70, 250)) {
            liftTo(1)
            liftTo(up, across = 60)
            advance(CAUGHT_UP_MS)
            val held = heroes().lastOrNull()
            assertNotNull("from $up, ${tabs.activeTabId} in hand", held)
            assertTrue("it shrinks", held!!.width < page().width)
            assertEquals(up > 100, letGo())
            assertOthersMoveSmoothly("from $up")
            settle()
            if (open) {
                compose.runOnUiThread { open = false }
                settle()
            }
            assertFalse(present(TAB_SWITCHER_TAG))
        }
        liftTo(1)
        liftTo(250)
        advance(CAUGHT_UP_MS)
        var last = others()
        for (up in 240 downTo 0 step 10) {
            liftTo(up, after = 16)
            last = others().also { assertStill("back at $up", last, it, within = px(OTHERS_MAX_STEP)) }
        }
        letGo()
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
    }

    private fun assertOthersMoveSmoothly(what: String) {
        var last = others()
        assertTrue("$what: nothing to see", last.isNotEmpty())
        repeat(40) {
            advance(FRAME_MS)
            if (!present(TAB_HERO_TAG)) return
            last = others().also { assertStill("$what, frame $it", last, it, within = px(OTHERS_MAX_STEP)) }
        }
    }

    /** Where the cards of the tabs that are not on screen are, by what is on them. */
    private fun others(): Map<String, Offset> =
        compose
            .onAllNodes(hasTestTag(TAB_CARD_TAG))
            .fetchSemanticsNodes()
            .filter { it.config.getOrNull(SemanticsProperties.Selected) != true }
            .associate { it.config[SemanticsProperties.Text].joinToString { text -> text.text } to it.positionInRoot }

    /** None of the cards there both times is further than [within] from where it was. */
    private fun assertStill(
        what: String,
        before: Map<String, Offset>,
        after: Map<String, Offset>,
        within: Float,
    ) {
        for ((id, at) in after) {
            val step = (at - (before[id] ?: continue)).getDistance()
            assertTrue("$what: $id went $step", step <= within)
        }
    }

    /** Between two that both let some through, the page would show sharp under a finger that rests there. */
    @Test
    fun theBarsGlassIsWholeAllTheWayIntoTheDock() {
        val transition = TabSwitcherTransition()
        for (step in 0..100) {
            runBlocking { transition.progress.snapTo(step / 100f) }
            assertEquals("at $step%", 1f, maxOf(transition.shellThinness, transition.shellThickness), 0f)
        }
        assertEquals("the toggle's alone", 0f, transition.shellThinness, 0f)
    }

    @Test
    fun openedWithoutAFingerTheCardsComeTogether() {
        show()
        compose.runOnUiThread { open = true }
        advance(FRAME_MS)
        assertEquals(4, cards())
    }

    @Test
    fun theBackAndForwardPillLeavesWithTheFingerAndComesBackWithThePage() {
        val pill = Rect(20f, 600f, 220f, 696f)
        bar = pillBar(pill)
        show()
        assertNull(navigation())
        val lefts = listOf(1, 40, 80, 120).map { liftTo(it).also { advance(CAUGHT_UP_MS) }.let { navigation()!!.left } }
        assertEquals("from its place", pill.left, lefts.first(), 2f)
        assertTrue("out with the finger: $lefts", lefts.zipWithNext().all { (a, b) -> b < a - 2f })
        liftTo(40)
        advance(CAUGHT_UP_MS)
        assertEquals("and back with it", lefts[1], navigation()!!.left, 1f)

        // Let go too early, it goes home from there.
        assertFalse(letGo())
        val home = navigationUntilGone()
        assertTrue("$home", home.zipWithNext().all { (a, b) -> b >= a - 1f && b - a < 60f })
        assertEquals(pill.left, home.last(), 2f)
        settle()

        // Let go further up, it goes on out.
        hold(200)
        val held = navigation()!!.left
        assertTrue(letGo())
        val away = navigationUntilGone()
        assertTrue("on from $held: $away", held - away.first() in -1f..60f)
        assertTrue("$away", away.zipWithNext().all { (a, b) -> b <= a + 1f && a - b < 60f })
        settle()
        assertNull(navigation())
    }

    /** A bar with a Back / Forward pill at rest at [pill], which leaves past the left edge. */
    private fun pillBar(pill: Rect) =
        BarAnchor().apply {
            navigationBounds = pill
            navigationReach = -pill.right
        }

    private fun navigation(): Rect? =
        compose
            .onAllNodes(hasTestTag(TAB_NAVIGATION_STAND_IN_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .singleOrNull()
            ?.takeIf { it.size.width > 0 }
            ?.let { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    private fun navigationUntilGone(): List<Float> =
        buildList {
            repeat(60) {
                advance(FRAME_MS)
                navigation()?.let { add(it.left) }
            }
        }

    private fun cards() = compose.onAllNodes(hasTestTag(TAB_CARD_TAG)).fetchSemanticsNodes().size

    /** Frame by frame from [held], no step is more than a fair share of the way. */
    private fun assertPathWithoutJumps(held: Rect) {
        assertPathWithoutJumps(listOf(held))
    }

    /** The same for several pages. Returns where they were last seen. */
    private fun assertPathWithoutJumps(
        held: List<Rect>,
        limit: Float = px(MAX_STEP),
    ): List<Rect> {
        var before = held
        var frames = 0
        repeat(60) {
            advance(FRAME_MS)
            val pages = heroes().ifEmpty { return@repeat }
            assertEquals("none comes or goes on the way", held.size, pages.size)
            for ((last, now) in before zip pages) {
                assertTrue("from $last to $now", abs(now.left - last.left) < limit && abs(now.top - last.top) < limit)
                assertTrue("from $last to $now", abs(now.width - last.width) < limit)
                if (frames == 0) assertTrue("from the hold: $last to $now", abs(now.top - last.top) < limit / 2)
            }
            before = pages
            frames++
        }
        assertTrue("too few frames: $frames", frames > 5)
        return before
    }

    private fun settle() {
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun state(
        ids: List<String>,
        active: String,
    ) = BrowserTabsState(
        normalTabs = ids.map { TabModel(it, isPrivate = false, url = "https://$it.example/", title = it) },
        activeNormalTabId = active,
    )

    /** Has no pictures, and notes the [tabs] whose picture was asked for. */
    private class AskedPictures : TabPictures {
        val tabs = mutableSetOf<String>()
        override val changes = MutableStateFlow(0L)

        override suspend fun load(tabId: String): ImageBitmap? {
            tabs += tabId
            return null
        }
    }

    private companion object {
        /** What lies under the switcher. */
        val PAGE = Color.Magenta
        const val FRAME_MS = 16L
        const val CAUGHT_UP_MS = 500L
        const val LIFT_X = 200
        const val LIFT_Y = 860
        const val LIFT_Y_ON_ITS_SIDE = 380

        /** In dp, in a frame: the whole way is some 400. */
        const val MAX_STEP = 60

        /** The same for the other cards, whose whole way is some 60. */
        const val OTHERS_MAX_STEP = 12

        /** In dp, as on a phone held upright: the lower one runs on under the bar. */
        val ABOVE_EACH_OTHER =
            mapOf(SplitSlot.First to Rect(4f, 24f, 407f, 420f), SplitSlot.Second to Rect(4f, 432f, 407f, 910f))
        val ON_ITS_SIDE =
            mapOf(SplitSlot.First to Rect(8f, 24f, 451f, 407f), SplitSlot.Second to Rect(463f, 24f, 906f, 407f))
        val SIDE_BY_SIDE =
            mapOf(SplitSlot.First to Rect(8f, 24f, 632f, 792f), SplitSlot.Second to Rect(648f, 24f, 1272f, 792f))
    }
}
