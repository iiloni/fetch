package org.iloni.fetch.ui.peek

import android.os.Looper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.EnginePromptRequest
import org.iloni.fetch.core.engine.LinkTap
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.MINI_PILL_TAG
import org.iloni.fetch.ui.bar.NAV_PILL_TAG
import org.iloni.fetch.ui.bar.PARKED_ASKING_TAG
import org.iloni.fetch.ui.bar.PARKED_PILL_TAG
import org.iloni.fetch.ui.bar.REOPEN_PILL_TAG
import org.iloni.fetch.ui.browser.BrowserScreen
import org.iloni.fetch.ui.floating.FLOATING_ROW_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.split.SPLIT_SECOND_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.math.hypot

/** A preview put aside in the pill over the bar, and brought back out of it (spec: Links and peek previews). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class ParkedPeekScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private var window by mutableStateOf(PHONE)
    private var keyboardSentAway = 0
    private val softwareKeyboard =
        object : SoftwareKeyboardController {
            override fun show() = Unit

            override fun hide() {
                keyboardSentAway++
            }
        }

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value
    private lateinit var repository: FakeSettingsRepository

    private fun show(
        geometry: WindowGeometry = PHONE,
        settings: BrowserSettings = BrowserSettings(),
        reducedMotion: Boolean = false,
    ) {
        window = geometry
        repository = FakeSettingsRepository(settings)
        val shortcuts = FakeShortcutRepository()
        val library = fakeLibrary()
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                CompositionLocalProvider(LocalSoftwareKeyboardController provides softwareKeyboard) {
                    BrowserScreen(controller, repository, window, shortcuts = shortcuts, library = library)
                }
            }
        }
    }

    private fun open(
        name: String,
        isPrivate: Boolean = false,
    ): FakeEngineSession {
        compose.runOnIdle {
            controller.openTab("https://${name.lowercase()}.example/", isPrivate = isPrivate)
            engine.session.finishLoading(title = name)
        }
        compose.waitForIdle()
        return engine.session
    }

    private fun peek(url: String = LINK): FakeEngineSession {
        compose.runOnIdle {
            controller.peekAt(url)
            engine.session.finishLoading(title = "Peeked")
        }
        compose.waitForIdle()
        return engine.session
    }

    private fun exists(tag: String) =
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun bounds(tag: String): Rect =
        compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun dragSite(
        by: Offset,
        millis: Long = 200,
    ) {
        compose.onNodeWithTag(PEEK_HOST_TAG, useUnmergedTree = true).performTouchInput {
            swipe(center, center + by, durationMillis = millis)
        }
        compose.waitForIdle()
    }

    private fun swipePill(by: Float) {
        compose.onNodeWithTag(PARKED_PILL_TAG).performTouchInput {
            swipe(center, center + Offset(by, 0f), durationMillis = 300)
        }
        compose.waitForIdle()
    }

    @Test
    fun theButtonAndADragUpOrDownParkItAndATapBringsItBack() {
        show()
        open("One")
        val session = peek()
        val rest = bounds(PEEK_WINDOW_TAG)
        val ways =
            listOf<() -> Unit>(
                { tap(PEEK_PARK_TAG) },
                { dragSite(Offset(0f, -300f)) },
                { dragSite(Offset(0f, 60f), millis = 40) },
                { dragSite(Offset(200f, 220f)) },
            )
        for (park in ways) {
            park()
            assertNull(controller.peek.value)
            assertFalse(exists(PEEK_WINDOW_TAG))
            compose.onNodeWithTag(PARKED_PILL_TAG).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            compose.onNodeWithTag(PARKED_PILL_TAG).assertContentDescriptionEquals("Parked preview, link.example")
            compose.onNodeWithTag(BAR_TAG).assertIsDisplayed()

            tap(PARKED_PILL_TAG)
            assertSame(session, controller.peek.value?.session)
            assertEquals(rest, bounds(PEEK_WINDOW_TAG))
            assertFalse(exists(PARKED_PILL_TAG))
        }
        assertEquals(1, session.loadedUrls.size)
        assertEquals(0, session.reloads)
        assertFalse(session.isClosed)
    }

    @Test
    fun theWindowGoesIntoThePillAndComesOutOfIt() {
        show()
        open("One")
        peek()
        tap(PEEK_PARK_TAG)
        val pill = bounds(PARKED_PILL_TAG)
        tap(PARKED_PILL_TAG)

        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(PEEK_PARK_TAG).performClick()
        compose.mainClock.advanceTimeByFrame()
        val way = mutableListOf<Rect>()
        while (exists(PEEK_WINDOW_TAG)) {
            way += bounds(PEEK_WINDOW_TAG)
            assertTrue(way.size < 200)
            compose.mainClock.advanceTimeByFrame()
        }
        val last = way.last()
        assertTrue("$way", way.size > 5)
        // As wide as the pill and from its top on; what is longer than that is cut off, which its bounds don't say.
        assertEquals(pill.left, last.left, 12f)
        assertEquals(pill.top, last.top, 12f)
        assertEquals(pill.width, last.width, 12f)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(PARKED_PILL_TAG).performClick()
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        val early = bounds(PEEK_WINDOW_TAG)
        assertTrue("$early out of $pill", early.width < 700f && early.bottom > pill.top - 300f)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun broughtBackOnItsWayThereItTurnsAround() {
        show()
        open("One")
        val session = peek()
        val rest = bounds(PEEK_WINDOW_TAG)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(PEEK_PARK_TAG).performClick()
        repeat(9) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithTag(PARKED_PILL_TAG).performClick()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertSame(session, controller.peek.value?.session)
        assertEquals(rest, bounds(PEEK_WINDOW_TAG))
        assertFalse(exists(PARKED_PILL_TAG))
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertFalse(session.isShelved)
    }

    @Test
    fun aSwipeToEitherSideClosesThePill() {
        show()
        open("One")
        for (by in listOf(-250f, 250f)) {
            val session = peek()
            tap(PEEK_PARK_TAG)
            swipePill(by / 10)
            assertNotNull("too short", controller.parkedPeek.value)
            shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
            swipePill(by)
            assertNull(controller.parkedPeek.value)
            assertFalse(exists(PARKED_PILL_TAG))
            assertTrue(session.isClosed)
        }
        assertEquals(1, tabs.normalTabs.count { !it.isBlank })
    }

    @Test
    fun assistiveTechnologyHasEveryWayToo() {
        show()
        open("One")
        peek()
        compose.onNodeWithTag(PEEK_PARK_TAG).assertContentDescriptionEquals("Park preview")
        tap(PEEK_PARK_TAG)
        val config = compose.onNodeWithTag(PARKED_PILL_TAG).fetchSemanticsNode().config
        assertEquals("Bring back", config.getOrNull(SemanticsActions.OnClick)?.label)
        val actions = config[SemanticsActions.CustomActions]
        assertEquals("Preview options", config.getOrNull(SemanticsActions.OnLongClick)?.label)
        assertEquals(
            listOf("Open in floating window", "Open in split view", "Open in new tab", "Close preview"),
            actions.map { it.label },
        )
        compose.runOnIdle { actions.last().action() }
        compose.waitForIdle()
        assertNull(controller.parkedPeek.value)
    }

    private fun holdPill() {
        compose.onNodeWithTag(PARKED_PILL_TAG).performTouchInput { longClick() }
        compose.waitForIdle()
    }

    @Test
    fun heldItsMenuTurnsItIntoATabWhereverThatIsWanted() {
        show()
        open("One")
        val one = tabs.stageTabId!!
        val results =
            listOf<Pair<String, (FakeEngineSession) -> Unit>>(
                PARKED_FLOAT_TAG to { session ->
                    assertSame(session, controller.floatingSession.value)
                    assertEquals(one, tabs.stageTabId)
                    compose.onNodeWithTag(FLOATING_ROW_TAG).assertIsDisplayed()
                },
                PARKED_SPLIT_TAG to { session ->
                    assertSame(session, controller.pairedSession.value)
                    assertEquals(one, tabs.split?.firstId)
                },
                PARKED_NEW_TAB_TAG to { session -> assertSame(session, controller.session.value) },
            )
        for ((row, check) in results) {
            val session = peek()
            tap(PEEK_PARK_TAG)
            holdPill()
            assertNull("only its menu opens", controller.peek.value)
            val pill = bounds(PARKED_PILL_TAG)
            val menu = bounds(PEEK_MENU_TAG)
            assertTrue("$menu over $pill", menu.bottom <= pill.top && menu.left >= 0f && menu.right <= 411f)
            tap(row)
            assertFalse(exists(PEEK_MENU_TAG) || exists(PARKED_PILL_TAG))
            assertEquals("nothing loads again", 1 to 0, session.loadedUrls.size to session.reloads)
            check(session)
            compose.runOnIdle { tabs.tabs.filter { it.id != one }.forEach { controller.closeTab(it.id) } }
            compose.waitForIdle()
        }
    }

    @Test
    fun itsMenuClosesItOrGoesByItself() {
        show()
        open("One")
        val session = peek()
        tap(PEEK_PARK_TAG)
        val ways =
            listOf<() -> Unit>(
                { compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() } },
                { compose.onNodeWithTag(PEEK_MENU_SCRIM_TAG).performTouchInput { click(Offset(10f, 10f)) } },
            )
        for (leave in ways) {
            holdPill()
            assertTrue(exists(PEEK_MENU_TAG))
            leave()
            compose.waitForIdle()
            assertFalse(exists(PEEK_MENU_TAG))
            compose.onNodeWithTag(PARKED_PILL_TAG).assertIsDisplayed()
        }
        holdPill()
        tap(PARKED_CLOSE_TAG)
        assertNull(controller.parkedPeek.value)
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertTrue(session.isClosed)
        assertFalse(exists(PEEK_MENU_TAG) || exists(PARKED_PILL_TAG))
    }

    @Test
    fun aVerySmallWindowHasNoRoomToFloatOrSplitIt() {
        show(WindowGeometry(widthDp = 411f, heightDp = 330f))
        open("One")
        peek()
        tap(PEEK_PARK_TAG)
        holdPill()
        assertFalse(exists(PARKED_FLOAT_TAG) || exists(PARKED_SPLIT_TAG))
        assertTrue(exists(PARKED_NEW_TAB_TAG) && exists(PARKED_CLOSE_TAG))
    }

    @Test
    fun aQuestionOfItsPageWaitsWithADotToTell() {
        show()
        open("One")
        val session = peek()
        tap(PEEK_PARK_TAG)
        assertFalse(exists(PARKED_ASKING_TAG))
        compose.runOnIdle { session.showPrompt(EnginePromptRequest.Alert(title = "", message = "Hi", onDismiss = {})) }
        compose.waitForIdle()
        assertTrue(exists(PARKED_ASKING_TAG))
        val state =
            compose
                .onNodeWithTag(PARKED_PILL_TAG)
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription)
        assertEquals("Waiting for your answer", state)
    }

    @Test
    fun itStandsAcrossFromBackAndForward() {
        show()
        open("One")
        compose.runOnIdle { engine.session.followLink("https://one.example/next") }
        peek()
        tap(PEEK_PARK_TAG)
        val pill = bounds(PARKED_PILL_TAG)
        val nav = bounds(NAV_PILL_TAG)
        val bar = bounds(BAR_TAG)
        assertTrue("$nav $pill", nav.right < pill.left)
        assertEquals("on the same row", nav.bottom, pill.bottom, 1f)
        assertEquals("at the bar's end", bar.right, pill.right, 1f)
        assertTrue(pill.bottom < bar.top)
    }

    @Test
    fun aClosedTabIsStillOfferedBesideIt() {
        show()
        open("One")
        open("Two")
        peek()
        tap(PEEK_PARK_TAG)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { controller.closeTab(tabs.stageTabId!!) }
        repeat(60) { compose.mainClock.advanceTimeByFrame() }
        val reopen = bounds(REOPEN_PILL_TAG)
        val pill = bounds(PARKED_PILL_TAG)
        assertTrue("$reopen $pill", reopen.right <= pill.left)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertNotNull("it outlives the tab it is from", controller.parkedPeek.value)
    }

    private fun collapse() {
        compose.runOnIdle {
            val session = controller.session.value as FakeEngineSession
            for (y in listOf(200, 400, 800, 1_200)) session.scrollTo(y)
        }
        compose.waitForIdle()
    }

    private fun expand() {
        compose.runOnIdle {
            val session = controller.session.value as FakeEngineSession
            for (y in listOf(1_000, 700, 300)) session.scrollTo(y)
        }
        compose.waitForIdle()
    }

    /** On the mini-pill's row, with the same gap to it whatever its address, its place or the window. */
    private fun assertBesideTheMiniPill(onRight: Boolean = true): Rect {
        val mini = bounds(BAR_TAG)
        val pill = bounds(PARKED_PILL_TAG)
        assertTrue("the bar is collapsed", exists(MINI_PILL_TAG))
        assertEquals("on its row, $mini $pill", mini.bottom, pill.bottom, 1f)
        assertEquals("beside it, $mini $pill", 8f, if (onRight) pill.left - mini.right else mini.left - pill.right, 1f)
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$mini $pill in $screen", minOf(mini.left, pill.left) >= 0f)
        assertTrue("$mini $pill in $screen", maxOf(mini.right, pill.right) <= screen.right)
        return mini
    }

    @Test
    fun overACollapsedBarItIsAnIconBesideIt() {
        show()
        open("One")
        peek()
        tap(PEEK_PARK_TAG)
        val full = bounds(PARKED_PILL_TAG)
        collapse()
        val mini = assertBesideTheMiniPill()
        assertEquals("the address stays in the middle", 411f / 2, mini.center.x, 1f)
        val pill = bounds(PARKED_PILL_TAG)
        assertTrue("$pill of $full", pill.width < full.width && pill.width >= 48f)
        expand()
        assertEquals("back where it was", full, bounds(PARKED_PILL_TAG))
        collapse()
        tap(PARKED_PILL_TAG)
        assertNotNull(controller.peek.value)
    }

    @Test
    @Config(qualifiers = "w300dp-h640dp")
    fun aNarrowPhoneHasRoomForBothWithALongAddress() {
        show(WindowGeometry(widthDp = 300f, heightDp = 640f))
        // Without native graphics a letter is a pixel wide.
        open("a-long-name.".repeat(20) + "site")
        collapse()
        val alone = bounds(BAR_TAG)
        peek()
        tap(PEEK_PARK_TAG)
        val mini = assertBesideTheMiniPill()
        assertTrue("$mini of $alone", mini.width < alone.width)
        assertEquals(alone.center.x, mini.center.x, 1f)
        swipePill(250f)
        assertEquals("the row is the address's again", alone, bounds(BAR_TAG))
    }

    @Test
    fun aMiniPillAtASideStaysThereWithItOnItsInnerSide() {
        val atRight = BrowserSettings(collapseStrategy = CollapseStrategy.Side, urlPillSide = UrlPillSide.Right)
        show(settings = atRight)
        open("One")
        collapse()
        val alone = bounds(BAR_TAG)
        peek()
        tap(PEEK_PARK_TAG)
        assertEquals("in its corner", alone, assertBesideTheMiniPill(onRight = false))
        compose.runOnIdle { repository.current.value = atRight.copy(urlPillSide = UrlPillSide.Left) }
        compose.waitForIdle()
        val left = assertBesideTheMiniPill(onRight = true)
        assertEquals("in the other corner", 411f - alone.right, left.left, 1f)
    }

    /** What is between two pills, with their round ends. */
    private fun roomBetween(
        one: Rect,
        other: Rect,
    ): Float {
        fun ends(pill: Rect) = pill.left + pill.height / 2 to pill.right - pill.height / 2
        val (left, right) = ends(one)
        val (otherLeft, otherRight) = ends(other)
        val across = maxOf(0f, left - otherRight, otherLeft - right)
        return hypot(across, one.center.y - other.center.y) - (one.height + other.height) / 2
    }

    /** It goes along in one curve at the bar's own pace, and yet never passes over what is still the bar. */
    private fun assertCollapsesWithTheBar(
        strategy: CollapseStrategy,
        onRight: Boolean,
        link: String = LINK,
    ) {
        show(settings = BrowserSettings(collapseStrategy = strategy, urlPillSide = UrlPillSide.Right))
        open("One")
        peek(link)
        tap(PEEK_PARK_TAG)
        assertTrue(bounds(PARKED_PILL_TAG).right > 380f)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            val session = controller.session.value as FakeEngineSession
            for (y in listOf(200, 400, 800, 1_200)) session.scrollTo(y)
        }
        val places =
            List(60) {
                compose.waitForIdle()
                compose.mainClock.advanceTimeByFrame()
                bounds(BAR_TAG) to bounds(PARKED_PILL_TAG)
            }
        val path = places.joinToString("\n") { (bar, pill) -> "$bar $pill" }
        for ((bar, pill) in places) {
            // Shrunk, its glass is smaller than what can be touched, and at the mini-pill's end of that.
            val size = places.last().first.height
            val left = if (onRight) pill.left else pill.right - size
            val glass = if (pill.width > 50f) pill else Rect(left, pill.bottom - size, left + size, pill.bottom)
            assertTrue("$pill on $bar in\n$path", roomBetween(glass, bar) > -1f)
        }

        fun arrival(rects: List<Rect>) =
            rects.indexOfLast { (it.topLeft - rects.last().topLeft).getDistance() > 4f } + 1
        val bar = arrival(places.map { it.first })
        val pill = arrival(places.map { it.second })
        assertTrue("the bar is there in frame $bar, the pill in $pill:\n$path", pill <= bar + 5)
        val steps = places.map { it.second }.zipWithNext()
        val setsOff = steps.indexOfFirst { (from, to) -> to.bottom - from.bottom > 0.5f }
        for ((from, to) in steps.subList(setsOff, pill - 1)) {
            assertTrue("it goes down all the way, but from $from to $to:\n$path", to.bottom - from.bottom > 0.4f)
            assertTrue("and in small steps:\n$path", to.bottom - from.bottom < 12f)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertBesideTheMiniPill(onRight)
    }

    @Test
    fun itComesDownBesideAMiniPillAtItsSideAsFastAsThatShrinks() =
        assertCollapsesWithTheBar(CollapseStrategy.Side, onRight = false)

    @Test
    fun withALongNameItComesDownStraightToTheMiniPillAtItsSide() =
        assertCollapsesWithTheBar(
            CollapseStrategy.Side,
            onRight = false,
            // Without native graphics a letter is a pixel wide.
            link = "https://${"a-long-name.".repeat(12)}example/",
        )

    @Test
    fun itComesDownBesideAMiniPillInTheMiddleAsFastAsThatShrinks() =
        assertCollapsesWithTheBar(CollapseStrategy.Center, onRight = true)

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun unfoldedItIsBesideTheMiniPillToo() {
        show(TABLET)
        open("One")
        peek()
        tap(PEEK_PARK_TAG)
        collapse()
        assertBesideTheMiniPill()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun unfoldedOnTheLeftItIsRightOfTheMiniPill() {
        show(TABLET, BrowserSettings(collapseStrategy = CollapseStrategy.Side, urlPillSide = UrlPillSide.Left))
        open("One")
        peek()
        tap(PEEK_PARK_TAG)
        assertEquals(bounds(BAR_TAG).left, bounds(PARKED_PILL_TAG).left, 1f)
        collapse()
        assertBesideTheMiniPill(onRight = true)
    }

    @Test
    fun aBarThatHidesLeavesIt() {
        show(settings = BrowserSettings(collapseStrategy = CollapseStrategy.Hide))
        open("One")
        peek()
        tap(PEEK_PARK_TAG)
        val before = bounds(PARKED_PILL_TAG)
        collapse()
        val pill = bounds(PARKED_PILL_TAG)
        assertTrue(pill.bottom > before.bottom)
        compose.onNodeWithTag(PARKED_PILL_TAG).assertIsDisplayed()
    }

    @Test
    fun unfoldedItIsOverTheAddressAndAFoldKeepsIt() {
        show(TABLET)
        open("One")
        val session = peek()
        tap(PEEK_PARK_TAG)
        assertEquals(bounds(BAR_TAG).right, bounds(PARKED_PILL_TAG).right, 1f)
        window = PHONE
        compose.waitForIdle()
        compose.onNodeWithTag(PARKED_PILL_TAG).assertIsDisplayed()
        tap(PARKED_PILL_TAG)
        assertSame(session, controller.peek.value?.session)
    }

    private fun keyboard(height: Int) {
        compose.runOnUiThread {
            val ime = WindowInsetsCompat.Type.ime()
            val insets = WindowInsetsCompat.Builder().setInsets(ime, Insets.of(0, 0, 0, height)).build()
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            ViewCompat.dispatchApplyWindowInsets(content.getChildAt(0), insets)
        }
        compose.waitForIdle()
    }

    @Test
    fun parkedWithTheKeyboardUpItIsThereOnceThatIsGone() {
        show()
        open("One")
        val session = peek()
        tap(PEEK_PARK_TAG)
        val rest = bounds(PARKED_PILL_TAG)
        tap(PARKED_PILL_TAG)
        keyboard(300)
        assertTrue("above the keyboard", bounds(PEEK_PARK_TAG).bottom <= 914f - 300f)
        keyboardSentAway = 0
        tap(PEEK_PARK_TAG)
        assertTrue("the keyboard goes with it", keyboardSentAway > 0)
        assertFalse(exists(PEEK_WINDOW_TAG))
        assertFalse("it makes way for the page's keyboard", exists(PARKED_PILL_TAG))
        keyboard(0)
        assertEquals(rest, bounds(PARKED_PILL_TAG))
        tap(PARKED_PILL_TAG)
        assertSame(session, controller.peek.value?.session)
    }

    @Test
    fun aDragTakesTheKeyboardAlongToo() {
        show()
        open("One")
        peek()
        keyboard(300)
        keyboardSentAway = 0
        dragSite(Offset(0f, 200f))
        assertNotNull(controller.parkedPeek.value)
        assertTrue(keyboardSentAway > 0)
    }

    /** Has the last page on screen, the preview's while there is one, be typed in. */
    private fun typeInPage() {
        compose.onAllNodesWithTag(ENGINE_SURFACE_TAG, useUnmergedTree = true).onLast().requestFocus()
        keyboard(300)
        keyboardSentAway = 0
    }

    @Test
    fun howeverItClosesItTakesItsKeyboardAlong() {
        show()
        open("One")
        val ways =
            mapOf<String, () -> Unit>(
                "the button" to { tap(PEEK_CLOSE_TAG) },
                "a swipe to a side" to { dragSite(Offset(300f, 0f)) },
                "Back" to { compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() } },
                "its page going" to { compose.runOnIdle { controller.closePeek() } },
            )
        for ((way, close) in ways) {
            peek()
            typeInPage()
            close()
            compose.waitForIdle()
            assertNull(way, controller.peek.value)
            assertNull(way, controller.parkedPeek.value)
            assertTrue(way, keyboardSentAway > 0)
            keyboard(0)
        }
    }

    /** Previews a link for a new tab, whose page may close itself. */
    private fun peekAtWindow(from: FakeEngineSession): FakeEngineSession {
        compose.runOnIdle {
            from.tapLink(LinkTap(LINK, null, opensNewTab = true, sendsReferrer = true))
            engine.session.finishLoading(title = "Peeked")
        }
        compose.waitForIdle()
        return engine.session
    }

    @Test
    fun aPageThatClosesItselfTakesItsPreviewAndKeyboardAlong() {
        show()
        val first = open("One")
        val session = peekAtWindow(first)
        assertTrue(exists(PEEK_WINDOW_TAG))
        typeInPage()
        compose.runOnIdle { session.requestClose() }
        compose.waitForIdle()
        assertNull(controller.peek.value)
        assertFalse(exists(PEEK_WINDOW_TAG))
        assertTrue(keyboardSentAway > 0)
        assertSame(first, controller.session.value)
    }

    @Test
    fun aParkedPageThatClosesItselfTakesItsPillAlong() {
        show()
        val session = peekAtWindow(open("One"))
        tap(PEEK_PARK_TAG)
        compose.onNodeWithTag(PARKED_PILL_TAG).assertIsDisplayed()
        compose.runOnIdle { session.requestClose() }
        compose.waitForIdle()
        assertNull(controller.parkedPeek.value)
        assertFalse(exists(PARKED_PILL_TAG))
    }

    @Test
    fun expandedItKeepsItsKeyboard() {
        show()
        open("One")
        val session = peek()
        typeInPage()
        tap(PEEK_PROMOTE_TAG)
        assertSame(session, controller.session.value)
        assertEquals(0, keyboardSentAway)
    }

    @Test
    fun aKeyboardForThePageUnderItStays() {
        show()
        open("One")
        typeInPage()
        peek()
        tap(PEEK_CLOSE_TAG)
        assertNull(controller.peek.value)
        assertEquals(0, keyboardSentAway)
    }

    /** One above Two, with the focus in One. */
    private fun openPair(): Pair<String, String> {
        open("One")
        val one = tabs.stageTabId!!
        open("Two")
        val two = tabs.stageTabId!!
        compose.runOnIdle { controller.openPair(one, two) }
        compose.waitForIdle()
        return one to two
    }

    @Test
    fun overTwoPagesOneAboveTheOtherItIsWhereItAlwaysIs() {
        show()
        open("Zero")
        peek()
        tap(PEEK_PARK_TAG)
        val alone = bounds(PARKED_PILL_TAG)
        val (one, two) = openPair()
        assertEquals(alone, bounds(PARKED_PILL_TAG))
        assertTrue("over the lower page", alone.top > bounds(SPLIT_SECOND_TAG).top)

        // It comes back over the page with the focus, both staying where they are.
        compose.runOnIdle { controller.selectTab(two) }
        compose.waitForIdle()
        assertEquals(alone, bounds(PARKED_PILL_TAG))
        tap(PARKED_PILL_TAG)
        assertEquals(two, controller.peek.value?.sourceTabId)
        assertEquals(SplitPair(one, two), tabs.split)
        tap(PEEK_PARK_TAG)
        assertEquals(alone, bounds(PARKED_PILL_TAG))

        collapse()
        assertBesideTheMiniPill()
    }

    @Test
    fun broughtBackItCanOpenBelowThePage() {
        show()
        open("One")
        val one = tabs.stageTabId!!
        val session = peek()
        tap(PEEK_PARK_TAG)
        tap(PARKED_PILL_TAG)
        compose.onNodeWithTag(PEEK_FLOAT_TAG).performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals("the focus stays", one, tabs.stageTabId)
        assertEquals(one, tabs.split?.firstId)
        assertSame(session, controller.pairedSession.value)
        assertNull(controller.parkedPeek.value)
        assertEquals(0, session.reloads)
    }

    private fun assertEveryControlIsWhole(within: Float) {
        for (tag in listOf(PEEK_CLOSE_TAG, PEEK_PARK_TAG, PEEK_FLOAT_TAG, PEEK_PROMOTE_TAG)) {
            val button = bounds(tag)
            assertTrue("$tag $button", button.width >= 48f && button.height >= 48f && button.bottom <= within)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h700dp")
    fun aNarrowPhoneHasRoomForEveryControlAndTheSite() {
        show(WindowGeometry(widthDp = 320f, heightDp = 700f))
        open("One")
        peek()
        assertEveryControlIsWhole(700f)
        assertTrue("${bounds(PEEK_HOST_TAG)}", bounds(PEEK_HOST_TAG).width > 0f)
    }

    @Test
    @Config(qualifiers = "w740dp-h360dp-land")
    fun onItsSideThePhonesKeyboardLeavesRoomForEveryControl() {
        show(WindowGeometry(widthDp = 740f, heightDp = 360f))
        open("One")
        peek()
        assertEveryControlIsWhole(360f)
        keyboard(210)
        assertEveryControlIsWhole(150f)
        tap(PEEK_PARK_TAG)
        assertNotNull(controller.parkedPeek.value)
    }

    @Test
    fun aPrivateOneNeverShowsOutsidePrivateBrowsing() {
        show()
        open("One")
        val one = tabs.stageTabId!!
        open("Secret", isPrivate = true)
        val secret = tabs.stageTabId!!
        val session = peek()
        tap(PEEK_PARK_TAG)
        compose.onNodeWithTag(PARKED_PILL_TAG).assertIsDisplayed()
        compose.runOnIdle { controller.selectTab(one) }
        compose.waitForIdle()
        assertFalse(exists(PARKED_PILL_TAG))
        compose.runOnIdle { controller.selectTab(secret) }
        compose.waitForIdle()
        compose.onNodeWithTag(PARKED_PILL_TAG).assertIsDisplayed()
        compose.runOnIdle { controller.closeAllPrivateTabs() }
        compose.waitForIdle()
        assertTrue(session.isClosed)
        assertFalse(exists(PARKED_PILL_TAG))
    }

    @Test
    fun itMakesWayForWhatIsOverThePage() {
        show()
        open("One")
        peek()
        tap(PEEK_PARK_TAG)
        tap(MENU_BUTTON_TAG)
        assertFalse(exists(PARKED_PILL_TAG))
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithTag(PARKED_PILL_TAG).assertIsDisplayed()

        peek("https://other.example/")
        assertFalse("another preview is open", exists(PARKED_PILL_TAG))
        tap(PEEK_CLOSE_TAG)
        compose.onNodeWithTag(PARKED_PILL_TAG).assertContentDescriptionEquals("Parked preview, link.example")
    }

    @Test
    fun withReducedMotionItWorksTheSame() {
        show(reducedMotion = true)
        open("One")
        val session = peek()
        tap(PEEK_PARK_TAG)
        assertFalse(exists(PEEK_WINDOW_TAG))
        tap(PARKED_PILL_TAG)
        assertSame(session, controller.peek.value?.session)
        compose.onNodeWithTag(PEEK_WINDOW_TAG).assertIsDisplayed()
    }

    private companion object {
        const val LINK = "https://link.example/page"
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
    }
}
