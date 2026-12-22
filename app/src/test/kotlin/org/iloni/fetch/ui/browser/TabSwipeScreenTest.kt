package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.ENGINE_SURFACE_TAG
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_LABEL_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.COMING_ADDRESS_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/** Tabs sliding under a swipe on the Compact pill, on the screen and with time standing still. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h914dp")
class TabSwipeScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)

    @After
    fun stopController() {
        scope.cancel()
    }

    @Test
    fun thePageAndTheNextTabMoveWithTheFinger() {
        show()
        open("one")
        open("two")
        select(0)

        hold(-150f)
        assertEquals(-150f, surfaceLeft(), 1f)
        assertTrue("the next tab stands beside it: ${faceLeft()}", faceLeft() in width - 150f..width)
        hold(-100f)
        assertEquals("it keeps to the finger", -250f, surfaceLeft(), 1f)
    }

    @Test
    fun aSwipeHandsTheNextTabsFaceOverToItsPage() {
        show()
        open("one")
        val two = open("two")
        select(0)

        compose.runOnUiThread { two.emptySurface() }
        hold(-250f)
        letGo()
        frame()
        assertEquals("two", activeHost())
        // The page on its way out says nothing any more: this is the new tab's, behind its face.
        compose.onAllNodesWithTag(ENGINE_SURFACE_TAG).assertCountEquals(1)
        assertTrue("on its way in: ${surfaceLeft()}", surfaceLeft() > 0f)
        assertEquals(surfaceLeft(), faceLeft(), 1f)

        compose.mainClock.advanceTimeBy(450)
        assertEquals("in place, its surface still empty", 0f, faceLeft(), 1f)
        compose.runOnUiThread { two.paintSurface() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag(PAGE_FACE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PAGE_COVER_TAG).assertDoesNotExist()
        compose.onAllNodesWithTag(ENGINE_SURFACE_TAG).assertCountEquals(1)
        assertEquals(0f, surfaceLeft())
    }

    @Test
    fun aShortDragSpringsBackToTheSamePage() {
        show()
        val one = open("one")
        open("two")
        select(0)

        hold(-40f)
        assertEquals(-40f, surfaceLeft(), 1f)
        // Held still, so it is no flick.
        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            advanceEventTime(500)
            move()
        }
        letGo()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(one, controller.session.value)
        assertEquals(0f, surfaceLeft())
        compose.onNodeWithTag(PAGE_FACE_TAG).assertDoesNotExist()
    }

    @Test
    fun aGestureTheSystemTakesAwaySpringsBackHoweverFarItWent() {
        show()
        open("one")
        open("two")
        select(0)

        hold(-250f)
        compose.onNodeWithTag(BAR_TAG).performTouchInput { cancel() }
        isDown = false
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("one", activeHost())
        assertEquals(0f, surfaceLeft())
        compose.onNodeWithTag(PAGE_FACE_TAG).assertDoesNotExist()
    }

    @Test
    fun theStatusBarSlidesWithThePageItBelongsTo() {
        show()
        open("one")
        open("two")
        select(0)

        hold(-250f)
        assertEquals(-250f, left(STATUS_BAR_EDGE_TAG), 1f)
        letGo()
        frame()
        assertTrue("still the first page's: ${left(STATUS_BAR_EDGE_TAG)}", left(STATUS_BAR_EDGE_TAG) <= -249f)
        compose.mainClock.advanceTimeBy(1_500)
        assertEquals(0f, left(STATUS_BAR_EDGE_TAG))
    }

    @Test
    fun thePagesDrawBackIntoCardsOnTheWayAndFillTheScreenInPlace() {
        show()
        open("one")
        open("two")
        select(0)
        val top = top(ENGINE_SURFACE_TAG)
        assertEquals(1f, scale(ENGINE_SURFACE_TAG))

        hold(-200f)
        val card = scale(ENGINE_SURFACE_TAG)
        assertTrue("a little smaller: $card", card in 0.95f..0.98f)
        assertEquals("both alike", card, scale(PAGE_FACE_TAG), 0.001f)
        assertEquals("the status bar with its page", card, scale(STATUS_BAR_EDGE_TAG), 0.001f)
        assertEquals("about the same point", top(PAGE_FACE_TAG), top(STATUS_BAR_EDGE_TAG), 0.1f)
        assertTrue("space between them", faceLeft() - surfaceLeft() - width * card >= 16f)

        letGo()
        compose.mainClock.advanceTimeBy(1_500)
        assertEquals("two", activeHost())
        assertEquals(1f, scale(ENGINE_SURFACE_TAG))
        assertEquals(top, top(ENGINE_SURFACE_TAG))
        assertEquals(1f, scale(STATUS_BAR_EDGE_TAG))
    }

    @Test
    fun aSecondFlickIsNeverTakenForATapHoweverSoonItComes() {
        show()
        open("one")
        open("two")
        open("three")
        select(0)
        for (gap in 0..20) {
            compose.runOnUiThread {
                controller.selectTab(
                    controller.tabs.value.tabs[0]
                        .id,
                )
            }
            compose.mainClock.advanceTimeBy(1_500)
            flick()
            repeat(gap) { frame() }
            flick()
            compose.mainClock.advanceTimeBy(1_500)
            assertEquals("$gap frames apart", "three", activeHost())
            compose.onNodeWithTag(EDITING_SCRIM_TAG).assertDoesNotExist()
        }
    }

    @Test
    fun thePillStaysPutWhileTheAddressesSlideThroughIt() {
        show()
        open("one")
        open("two")
        select(0)
        val pill = left(BAR_TAG)
        val rest = left(ADDRESS_LABEL_TAG)

        hold(-150f)
        val slid = left(ADDRESS_LABEL_TAG)
        assertTrue("the address goes with the finger: $slid", slid < rest)
        assertTrue("the next one comes in after it", left(COMING_ADDRESS_TAG) > rest)
        assertEquals(pill, left(BAR_TAG))
        hold(-150f)
        assertTrue(left(ADDRESS_LABEL_TAG) < slid)

        // Let go, the next tab's address becomes the pill's own where it is.
        val coming = left(COMING_ADDRESS_TAG)
        letGo()
        frame()
        assertEquals("two", activeHost())
        val taken = left(ADDRESS_LABEL_TAG)
        assertTrue("no jump: from $coming to $taken", taken in rest..coming && coming - taken < 60f)
        assertTrue("the last one goes on out", left(COMING_ADDRESS_TAG) < rest)
        var before = taken
        repeat(60) {
            frame()
            assertTrue("straight into place", left(ADDRESS_LABEL_TAG) in rest - 1f..before + 1f)
            assertEquals(pill, left(BAR_TAG))
            before = left(ADDRESS_LABEL_TAG)
        }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(rest, left(ADDRESS_LABEL_TAG))
        compose.onNodeWithTag(COMING_ADDRESS_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun anAddressFromTheLeftShowsAsSoonAsTheSwipeStarts() {
        show()
        open("one")
        open("two")
        select(1)
        val rest = left(ADDRESS_LABEL_TAG)

        // Under half of the way.
        hold(170f)
        val coming = compose.onNodeWithTag(COMING_ADDRESS_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val end = coming.positionInRoot.x + coming.size.width
        assertTrue("its end is in the pill: $end", end > rest + 20f)
        assertTrue("clear of the one going out", end <= left(ADDRESS_LABEL_TAG) + 1f)
    }

    @Test
    fun pastTheLastTabOnlyTheAddressGivesALittle() {
        show()
        open("one")
        open("two")
        select(1)
        val rest = left(ADDRESS_LABEL_TAG)

        hold(-250f)
        assertTrue(left(ADDRESS_LABEL_TAG) in rest - 90f..rest - 1f)
        compose.onNodeWithTag(COMING_ADDRESS_TAG, useUnmergedTree = true).assertDoesNotExist()
        letGo()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(rest, left(ADDRESS_LABEL_TAG))
    }

    @Test
    fun atTheLastTabThePageStretchesAndNothingComesIn() {
        show()
        open("one")
        open("two")
        select(1)

        hold(-250f)
        assertTrue("held, not stuck: ${surfaceLeft()}", surfaceLeft() < 0f && abs(surfaceLeft()) < 90f)
        compose.onNodeWithTag(PAGE_FACE_TAG).assertDoesNotExist()
        letGo()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("two", activeHost())
        assertEquals(0f, surfaceLeft())
    }

    @Test
    fun aNewTabPageSlidesInAndOut() {
        show()
        open("one")
        compose.runOnIdle { controller.openTab() }
        select(0)

        hold(-250f)
        letGo()
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithTag(NEW_TAB_TAG).assertExists()
        compose.onAllNodesWithTag(ENGINE_SURFACE_TAG).assertCountEquals(0)

        hold(250f)
        compose.onNodeWithTag(PAGE_FACE_TAG).assertExists()
        letGo()
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithTag(NEW_TAB_TAG).assertDoesNotExist()
        assertEquals("one", activeHost())
        assertEquals(0f, surfaceLeft())
    }

    @Test
    fun privateTabsSlideOnlyAmongThemselves() {
        show()
        open("regular")
        open("secret", isPrivate = true)
        open("hidden", isPrivate = true)
        select(0)

        hold(250f)
        compose.onNodeWithTag(PAGE_FACE_TAG).assertDoesNotExist()
        letGo()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("secret", activeHost())

        hold(-250f)
        compose.onNodeWithTag(PAGE_FACE_TAG).assertExists()
        letGo()
        compose.mainClock.advanceTimeBy(1_500)
        assertEquals("hidden", activeHost())
        assertTrue(controller.tabs.value.isPrivate)
    }

    @Test
    fun withReducedMotionThePageStaysAndIsReplaced() {
        show(reducedMotion = true)
        open("one")
        open("two")
        select(0)

        hold(-250f)
        assertEquals(0f, surfaceLeft())
        compose.onNodeWithTag(PAGE_FACE_TAG).assertDoesNotExist()
        letGo()
        compose.mainClock.advanceTimeBy(500)
        assertEquals("two", activeHost())
        assertEquals(0f, surfaceLeft())
    }

    @Test
    fun aSurfaceViewCannotSlideSoItsPageIsReplaced() {
        show(renderBackend = RenderBackend.SurfaceView)
        open("one")
        open("two")
        select(0)

        hold(-250f)
        assertEquals(0f, surfaceLeft())
        letGo()
        compose.mainClock.advanceTimeBy(500)
        assertEquals("two", activeHost())
        compose.onAllNodesWithTag(ENGINE_SURFACE_TAG).assertCountEquals(1)
    }

    private val width get() =
        compose.activity.window.decorView.width
            .toFloat()

    private fun show(
        reducedMotion: Boolean = false,
        renderBackend: RenderBackend = RenderBackend.Default,
    ) {
        compose.setContent {
            FetchTheme(reducedMotion = reducedMotion) {
                BrowserScreen(
                    controller = controller,
                    settings = FakeSettingsRepository(),
                    window = WindowGeometry(widthDp = 411f, heightDp = 914f),
                    renderBackend = renderBackend,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                )
            }
        }
    }

    private fun open(
        name: String,
        isPrivate: Boolean = false,
    ): FakeEngineSession {
        lateinit var session: FakeEngineSession
        compose.runOnIdle {
            controller.openTab("https://$name.example/", isPrivate = isPrivate)
            session = engine.session
            session.finishLoading(title = name)
            // The tab the browser starts with is not part of these.
            controller.tabs.value.normalTabs
                .filter { it.isBlank }
                .forEach { controller.closeTab(it.id) }
        }
        return session
    }

    /** Shows the tab at [index] of the set showing; from here time only moves when told to. */
    private fun select(index: Int) {
        compose.runOnIdle {
            controller.selectTab(
                controller.tabs.value.tabs[index]
                    .id,
            )
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private var isDown = false

    /** Drags the pill [dx] pixels further, without letting go. */
    private fun hold(dx: Float) {
        compose.onNodeWithTag(BAR_TAG).performTouchInput {
            if (!isDown) down(center)
            repeat(HOLD_MOVES) {
                moveBy(
                    Offset(dx / HOLD_MOVES, 0f),
                )
            }
        }
        isDown = true
        frame()
        frame()
    }

    /** A quick swipe to the next tab, with a frame between its moves. */
    private fun flick() {
        val bar = compose.onNodeWithTag(BAR_TAG)
        bar.performTouchInput { down(center) }
        repeat(4) {
            frame()
            bar.performTouchInput {
                moveBy(
                    Offset(-60f, 0f),
                )
            }
        }
        frame()
        bar.performTouchInput { up() }
    }

    private fun letGo() {
        compose.onNodeWithTag(BAR_TAG).performTouchInput { up() }
        isDown = false
    }

    private fun frame() = compose.mainClock.advanceTimeByFrame()

    private fun activeHost() =
        controller.tabs.value.activeTab
            ?.url
            ?.removePrefix("https://")
            ?.substringBefore(".example")

    private fun surfaceLeft() = left(ENGINE_SURFACE_TAG)

    private fun faceLeft() = left(PAGE_FACE_TAG)

    /** Where the element's left edge is drawn, off screen or not, but for how much smaller a card is. */
    private fun left(tag: String): Float {
        val drawn = coordinates(tag)
        return drawn.localToRoot(Offset(drawn.size.width / 2f, 0f)).x - drawn.size.width / 2f
    }

    /** How large the element is drawn, 1 being its own size. */
    private fun scale(tag: String): Float {
        val drawn = coordinates(tag)
        return (drawn.localToRoot(Offset(drawn.size.width.toFloat(), 0f)).x - drawn.localToRoot(Offset.Zero).x) /
            drawn.size.width
    }

    private fun top(tag: String) = coordinates(tag).localToRoot(Offset.Zero).y

    private fun coordinates(tag: String) =
        compose
            .onNodeWithTag(tag, useUnmergedTree = tag == ADDRESS_LABEL_TAG || tag == COMING_ADDRESS_TAG)
            .fetchSemanticsNode()
            .layoutInfo.coordinates

    private companion object {
        const val HOLD_MOVES = 5
    }
}
