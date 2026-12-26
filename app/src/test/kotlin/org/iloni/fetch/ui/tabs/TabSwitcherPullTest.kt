package org.iloni.fetch.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.TabGroup
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.PagePull
import org.iloni.fetch.ui.bar.BarAnchor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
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

    @After
    fun forgetTheChoice() {
        OtherCardsTrial.choice = OtherCardsChoice.Grow
    }

    private fun show() {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                val screen = density?.let(::Density) ?: LocalDensity.current
                CompositionLocalProvider(LocalDensity provides screen) {
                    pull = rememberSwitcherPull()
                    Box(Modifier.fillMaxSize()) {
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
                            pull = pull,
                            bar = bar,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun px(dp: Int): Float = with(compose.density) { dp.dp.toPx() }

    /** The finger at [down] and [across], in dp, from where it took the page at [GRAB]. */
    private fun pullTo(
        down: Int,
        across: Int = 0,
        after: Long = 200,
    ) {
        now += after
        compose.runOnUiThread {
            pull.onPull(PagePull(px(down), px(across), px(GRAB_X), px(GRAB_Y), now))
        }
        advance(FRAME_MS)
    }

    /** A pull whose page has caught up with the finger. */
    private fun hold(
        down: Int,
        across: Int = 0,
    ) {
        pullTo(1)
        pullTo(down, across)
        advance(CAUGHT_UP_MS)
    }

    /** The finger [up] above and [across] from where it went down on the bar at [LIFT_X] and [LIFT_Y], in dp. */
    private fun liftTo(
        up: Int,
        across: Int = 0,
        after: Long = 200,
    ) {
        now += after
        compose.runOnUiThread {
            pull.lift(Offset(px(across), -px(up)), Offset(px(LIFT_X), px(LIFT_Y)), now, downMillis = 0L)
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

    private fun hero(): Rect? =
        compose
            .onAllNodes(hasTestTag(TAB_HERO_TAG), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .singleOrNull { it.layoutInfo.isPlaced }
            ?.boundsInRoot

    private fun present(tag: String) =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The point of the page the finger took, where the hero has it. */
    private fun grabbed(
        hero: Rect,
        page: Rect,
    ): Offset = hero.topLeft + Offset(px(GRAB_X), px(GRAB_Y)) * (hero.width / page.width)

    private fun page(): Rect = compose.onNodeWithTag(TAB_SWITCHER_TAG).fetchSemanticsNode().boundsInRoot

    @Test
    fun theGrabbedPointStaysUnderTheFingerAsThePageShrinks() {
        show()
        pullTo(1)
        var last = Float.MAX_VALUE
        for ((down, across) in listOf(60 to 0, 140 to 30, 240 to -60, 380 to 90)) {
            pullTo(down, across)
            advance(CAUGHT_UP_MS)
            val hero = hero()!!
            val point = grabbed(hero, page())
            assertEquals("across at $down", px(GRAB_X + across), point.x, 2f)
            assertEquals("down at $down", px(GRAB_Y + down), point.y, 2f)
            assertTrue("it shrinks", hero.width < last - 1f)
            last = hero.width
        }
        // Back up at the top it is the page again, wherever the finger is sideways.
        pullTo(0, across = 90)
        advance(CAUGHT_UP_MS)
        val hero = hero()!!
        assertEquals(page().left, hero.left, 1f)
        assertEquals(page().width, hero.width, 1f)
        assertFalse("not open", open)
    }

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

    @Test
    fun aLiftedPageGoesOnFromTheFingerBothWays() {
        show()
        liftTo(1)
        liftTo(70, across = 40)
        advance(CAUGHT_UP_MS)
        var held = hero()!!
        assertFalse(letGo())
        assertPathWithoutJumps(held)
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))

        liftTo(1)
        liftTo(200, across = 40)
        advance(CAUGHT_UP_MS)
        held = hero()!!
        assertTrue(letGo())
        assertPathWithoutJumps(held)
        settle()
        assertTrue(present(TAB_SWITCHER_TAG))
        assertFalse("the hero has landed", present(TAB_HERO_TAG))
    }

    @Test
    fun thePageCatchesUpWithAFingerThatIsAheadRatherThanJumping() {
        show()
        pullTo(1)
        pullTo(150)
        val first = hero()
        advance(FRAME_MS)
        val tops = mutableListOf((first ?: hero()!!).top)
        repeat(12) {
            advance(FRAME_MS)
            tops += hero()!!.top
        }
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
        hold(100, across = 40)
        val held = hero()!!
        assertFalse(letGo())
        assertPathWithoutJumps(held)
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
        assertFalse(open)
        assertEquals(SwitcherPull.Phase.Idle, pull.phase)

        // And can be pulled again.
        hold(200)
        assertTrue(letGo())
        settle()
        assertTrue(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun aFlickOverBeforeTheCardsAreLaidOutOpensAllTheSame() {
        show()
        val touched = now
        for (down in listOf(1, 30, 60)) {
            now += 10
            compose.runOnUiThread { pull.onPull(PagePull(px(down), timeMillis = now, downMillis = touched)) }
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
    fun aPrivateTabIsPulledIntoThePrivateTabs() {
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

    @Test
    fun inSplitViewTheSwitcherComesInUnderTheFingerWithoutThePage() {
        tabs = tabs.copy(normalSplit = SplitPair("t2", "t3"))
        show()
        hold(200)
        assertNull(hero())
        assertTrue(present(TAB_SWITCHER_TAG))
        assertTrue(letGo())
        settle()
        assertTrue(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun withReducedMotionNothingFollowsAndLettingGoStillOpens() {
        reducedMotion = true
        show()
        hold(100)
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
        pullTo(1)
        val first = cards()
        advance(FRAME_MS * 3)
        val then = cards()
        advance(CAUGHT_UP_MS)
        assertTrue("$first, then $then of ${cards()}", first in 1 until then && then < cards())
        assertEquals(8, cards())
    }

    @Test
    fun aTabJustOpenedFromTheSwitcherIsPulledToItsOwnCard() {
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
        hold(100)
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
        compose.onAllNodes(hasTestTag(TAB_CARD_TAG))[2].performClick()
        advance(FRAME_MS * 2)
        assertFalse(open)
        assertTrue("the picked tab's page grows", present(TAB_HERO_TAG))
        settle()
        assertFalse(present(TAB_SWITCHER_TAG))
    }

    @Test
    fun thePageIsSaidToBeAwayUntilItIsBack() {
        show()
        hold(100)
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
        for (choice in OtherCardsChoice.entries - OtherCardsChoice.Today) {
            OtherCardsTrial.choice = choice
            liftTo(1)
            liftTo(140)
            advance(CAUGHT_UP_MS)
            val before = others()
            val page = hero()!!
            liftTo(140, across = 90)
            advance(CAUGHT_UP_MS)
            assertTrue("the page does", hero()!!.left > page.left + px(80))
            assertStill("$choice", before, others(), within = 0.5f)
            letGo(released = false)
            settle()
        }
    }

    @Test
    fun theOtherCardsAreAtRestWellBeforeThePageIs() {
        show()
        for (choice in OtherCardsChoice.entries - OtherCardsChoice.Today) {
            OtherCardsTrial.choice = choice
            // 77% in.
            hold(490)
            val held = others()
            assertTrue(letGo())
            settle()
            assertStill("$choice", others(), held, within = 0.5f)
            compose.runOnUiThread { open = false }
            settle()
        }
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
        hold(100, across = 40)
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
    fun anotherMotionChosenMeanwhileWaitsForTheNextDrag() {
        show()
        hold(60)
        val before = others()
        compose.runOnUiThread { OtherCardsTrial.choice = OtherCardsChoice.Today }
        advance(FRAME_MS * 2)
        assertStill("this one", before, others(), within = 0.5f)
        letGo()
        settle()
        hold(60)
        val left = before.minOf { (id, at) -> abs(others().getValue(id).x - at.x) }
        assertTrue("the next one zooms with the page: $left", left > px(40))
    }

    @Test
    fun openedWithoutAFingerTheGridZoomsWithThePageWhateverTheChoice() {
        show()
        OtherCardsTrial.choice = OtherCardsChoice.Still
        compose.runOnUiThread { open = true }
        advance(FRAME_MS * 4)
        val early = others()
        settle()
        val rest = others()
        val way = early.maxOf { (id, at) -> (at - rest.getValue(id)).getDistance() }
        assertTrue("$way", way > px(60))
    }

    /** Let go to open, let go to return and turned back under the finger, with every choice. */
    private fun assertOthersNeverJump(isShown: Boolean = false) {
        if (!isShown) show()
        for (choice in OtherCardsChoice.entries - OtherCardsChoice.Today) {
            OtherCardsTrial.choice = choice
            for (up in listOf(70, 250)) {
                liftTo(1)
                liftTo(up, across = 60)
                advance(CAUGHT_UP_MS)
                val held = hero()
                assertNotNull("$choice from $up, ${tabs.activeTabId} in hand", held)
                assertTrue("it shrinks", held!!.width < page().width)
                assertEquals(up > 100, letGo())
                assertOthersMoveSmoothly("$choice from $up")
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
                last = others().also { assertStill("$choice back at $up", last, it, within = px(OTHERS_MAX_STEP)) }
            }
            letGo()
            settle()
            assertFalse(present(TAB_SWITCHER_TAG))
        }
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
    fun openedWithoutAPullTheCardsComeTogether() {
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
        val lefts = listOf(1, 40, 80, 120).map { pullTo(it).also { advance(CAUGHT_UP_MS) }.let { navigation()!!.left } }
        assertEquals("from its place", pill.left, lefts.first(), 2f)
        assertTrue("out with the finger: $lefts", lefts.zipWithNext().all { (a, b) -> b < a - 2f })
        pullTo(40)
        advance(CAUGHT_UP_MS)
        assertEquals("and back with it", lefts[1], navigation()!!.left, 1f)

        // Let go too early, it goes home from there.
        assertFalse(letGo())
        val home = navigationUntilGone()
        assertTrue("$home", home.zipWithNext().all { (a, b) -> b >= a - 1f && b - a < 60f })
        assertEquals(pill.left, home.last(), 2f)
        settle()

        // Let go further down, it goes on out.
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
        var last = held
        var frames = 0
        repeat(60) {
            advance(FRAME_MS)
            val now = hero() ?: return@repeat
            val limit = px(MAX_STEP)
            assertTrue("from $last to $now", abs(now.left - last.left) < limit && abs(now.top - last.top) < limit)
            assertTrue("from $last to $now", abs(now.width - last.width) < limit)
            if (frames == 0) assertTrue("from the hold: $held to $now", abs(now.top - held.top) < limit / 2)
            last = now
            frames++
        }
        assertTrue("too few frames: $frames", frames > 5)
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

    private companion object {
        const val FRAME_MS = 16L
        const val CAUGHT_UP_MS = 500L
        const val GRAB_X = 250
        const val GRAB_Y = 300
        const val LIFT_X = 200
        const val LIFT_Y = 860

        /** In dp, in a frame: the whole way is some 400. */
        const val MAX_STEP = 60

        /** The same for the other cards, whose whole way is some 60. */
        const val OTHERS_MAX_STEP = 12
    }
}
