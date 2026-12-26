package org.iloni.fetch.ui.peek

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EnginePromptRequest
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
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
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

    @After
    fun stopController() {
        scope.cancel()
    }

    private val tabs get() = controller.tabs.value

    private fun show(
        geometry: WindowGeometry = PHONE,
        settings: BrowserSettings = BrowserSettings(),
        reducedMotion: Boolean = false,
    ) {
        window = geometry
        val repository = FakeSettingsRepository(settings)
        val shortcuts = FakeShortcutRepository()
        val library = fakeLibrary()
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BrowserScreen(controller, repository, window, shortcuts = shortcuts, library = library)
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
        assertEquals(listOf("Close preview"), actions.map { it.label })
        compose.runOnIdle { actions.single().action() }
        compose.waitForIdle()
        assertNull(controller.parkedPeek.value)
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
        compose.runOnUiThread { controller.closeTab(tabs.activeTabId!!) }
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
    fun aMiniPillAtItsSideMovesInForIt() {
        show(settings = BrowserSettings(collapseStrategy = CollapseStrategy.Side, urlPillSide = UrlPillSide.Right))
        open("One")
        collapse()
        val alone = bounds(BAR_TAG)
        peek()
        tap(PEEK_PARK_TAG)
        val mini = assertBesideTheMiniPill()
        assertEquals(alone.width, mini.width, 1f)
        assertTrue("$mini of $alone", mini.right < alone.right)
        swipePill(-250f)
        assertEquals(alone, bounds(BAR_TAG))
    }

    @Test
    fun aMiniPillAcrossFromItStaysPut() {
        show(settings = BrowserSettings(collapseStrategy = CollapseStrategy.Side, urlPillSide = UrlPillSide.Left))
        open("One")
        collapse()
        val alone = bounds(BAR_TAG)
        peek()
        tap(PEEK_PARK_TAG)
        assertEquals(alone, assertBesideTheMiniPill())
    }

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
    fun unfoldedOnTheLeftItIsLeftOfTheMiniPill() {
        show(TABLET, BrowserSettings(collapseStrategy = CollapseStrategy.Side, urlPillSide = UrlPillSide.Left))
        open("One")
        peek()
        tap(PEEK_PARK_TAG)
        assertEquals(bounds(BAR_TAG).left, bounds(PARKED_PILL_TAG).left, 1f)
        collapse()
        assertBesideTheMiniPill(onRight = false)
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

    @Test
    fun aPrivateOneNeverShowsOutsidePrivateBrowsing() {
        show()
        open("One")
        val one = tabs.activeTabId!!
        open("Secret", isPrivate = true)
        val secret = tabs.activeTabId!!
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
