package org.iloni.fetch.ui.browser

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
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
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.design.FetchGlassEdgeDefaults
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LightFetchColors
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.ADDRESS_TAG
import org.iloni.fetch.ui.bar.BAR_EDGE_TAG
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.bar.FIND_CLOSE_TAG
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.bar.TAB_STRIP_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.tabs.TAB_SWITCHER_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

/** The feathered glass behind the full bar: over a page being browsed, and nowhere else. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp")
class BarEdgeScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private var pictureInPicture by mutableStateOf(false)
    private var covered by mutableStateOf(false)
    private var reducedTransparency by mutableStateOf(false)

    private val session: FakeEngineSession get() = engine.session

    @After
    fun stopController() {
        scope.cancel()
    }

    @Test
    fun inCompactItSpansTheBottomBehindThePill() {
        show()
        load()
        assertSpansTheBottom(PHONE)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun inExpandedItSpansTheBottomBehindTheWholeRow() {
        show(TABLET)
        load()
        compose.onNodeWithTag(TAB_STRIP_TAG).assertIsDisplayed()
        assertSpansTheBottom(TABLET)
    }

    @Test
    fun theNewTabPageHasNone() {
        show()
        assertHidden()
        load()
        assertShown()
        compose.runOnIdle { controller.openTab() }
        assertHidden()
    }

    @Test
    fun itLeavesAsThePillCollapsesAndComesBackWithIt() {
        show()
        load()
        assertCollapseHidesIt()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun itLeavesAsTheExpandedRowCollapses() {
        show(TABLET)
        load()
        assertCollapseHidesIt()
    }

    @Test
    fun itLeavesWithABarThatHides() {
        show(browserSettings = BrowserSettings(collapseStrategy = CollapseStrategy.Hide))
        load()
        assertCollapseHidesIt()
    }

    @Test
    fun itFadesRatherThanVanishing() {
        show(browserSettings = BrowserSettings(preferLiveBlur = false))
        load()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            session.scrollTo(200)
            session.scrollTo(400)
        }
        compose.mainClock.advanceTimeBy(FADE_SAMPLE_MS)
        assertShown()
        compose.mainClock.autoAdvance = true
        assertHidden()
    }

    @Test
    fun editingAndFindInPageHideIt() {
        show()
        load()
        compose.onNodeWithTag(ADDRESS_TAG).performClick()
        assertHidden()
        back()
        assertShown()

        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_FIND_TAG).performClick()
        assertHidden()
        compose.onNodeWithTag(FIND_CLOSE_TAG).performClick()
        assertShown()
    }

    @Test
    fun thePagesKeyboardHidesIt() {
        show()
        load()
        giveTheWindowAKeyboard(shown = true)
        assertHidden()
        giveTheWindowAKeyboard(shown = false)
        assertShown()
    }

    @Test
    fun fullscreenAndPictureInPictureHideIt() {
        show()
        load()
        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        assertHidden()
        compose.runOnIdle { session.update { it.copy(isFullScreen = false) } }
        assertShown()

        compose.runOnIdle { pictureInPicture = true }
        assertHidden()
        compose.runOnIdle { pictureInPicture = false }
        assertShown()
    }

    @Test
    fun aScreenOverTheBrowserHidesIt() {
        show()
        load()
        compose.runOnIdle { covered = true }
        assertHidden()
        compose.runOnIdle { covered = false }
        assertShown()
    }

    @Test
    fun aSwipeUpOnThePillStillOpensTheSwitcherWhichHidesIt() {
        show()
        load()
        compose.onNodeWithTag(BAR_TAG).performTouchInput { swipeUp(startY = centerY, endY = centerY - 400f) }
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertExists()
        assertHidden()
        back()
        compose.onNodeWithTag(TAB_SWITCHER_TAG).assertDoesNotExist()
        assertShown()
    }

    @Test
    fun theMenuLeavesItInPlace() {
        show()
        load()
        compose.onNodeWithTag(MENU_BUTTON_TAG).performClick()
        compose.onNodeWithTag(MENU_TAG).assertIsDisplayed()
        assertShown()
    }

    @Test
    fun withoutLiveBlurItIsATintFeatheredUpward() {
        show(browserSettings = BrowserSettings(preferLiveBlur = false))
        load()
        val column = edgeColumn()
        val page = LightFetchColors.background
        assertColor(LightFetchColors.glassFallbackTint.compositeOver(page), column.last())
        assertColor(page, column.first())
        // No hard line anywhere on the way up.
        val steepest = column.zipWithNext { a, b -> distance(a, b) }.max()
        assertTrue("a step of $steepest between two rows", steepest <= MAX_STEP)
    }

    @Test
    fun withReducedTransparencyItIsTheSolidBackgroundWithoutAFeather() {
        reducedTransparency = true
        show()
        // Over a private tab's own background, which the band's differs from.
        compose.runOnIdle { controller.openTab(isPrivate = true) }
        load()
        compose.onNodeWithTag(BAR_EDGE_TAG).assertHeightIsEqualTo(BAR_BAND)
        val column = edgeColumn()
        assertColor(LightFetchColors.background, column.first())
        assertColor(LightFetchColors.background, column.last())
    }

    private fun assertCollapseHidesIt() {
        assertShown()
        scrollTo(200, 400)
        assertHidden()
        scrollTo(0)
        assertShown()
    }

    private fun assertSpansTheBottom(window: WindowGeometry) {
        compose
            .onNodeWithTag(BAR_EDGE_TAG)
            .assertWidthIsEqualTo(window.widthDp.dp)
            .assertHeightIsEqualTo(BAR_BAND + FetchGlassEdgeDefaults.Feather)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        val edge = compose.onNodeWithTag(BAR_EDGE_TAG).getBoundsInRoot()
        val pill = compose.onNodeWithTag(BAR_TAG).getBoundsInRoot()
        assertEquals(compose.onRoot().getBoundsInRoot().bottom, edge.bottom)
        assertTrue("the feather starts above the pill", edge.top + FetchGlassEdgeDefaults.Feather <= pill.top)
    }

    private fun assertShown() = compose.onNodeWithTag(BAR_EDGE_TAG).assertExists()

    private fun assertHidden() = compose.onNodeWithTag(BAR_EDGE_TAG).assertDoesNotExist()

    private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun show(
        window: WindowGeometry = PHONE,
        browserSettings: BrowserSettings = BrowserSettings(),
    ) {
        settings.current.value = browserSettings
        compose.setContent {
            FetchTheme(darkTheme = false, reducedTransparency = reducedTransparency) {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = window,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                    pictureInPicture = pictureInPicture,
                    covered = covered,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun load() {
        compose.runOnIdle {
            controller.openSession().loadUrl("https://www.example.com/")
            session.finishLoading(title = "A page")
        }
        compose.waitForIdle()
    }

    private fun scrollTo(vararg positions: Int) {
        positions.forEach { y -> compose.runOnIdle { session.scrollTo(y) } }
        compose.waitForIdle()
    }

    private fun giveTheWindowAKeyboard(shown: Boolean) {
        compose.waitForIdle()
        compose.runOnUiThread {
            val ime = WindowInsetsCompat.Type.ime()
            val height = if (shown) (KEYBOARD.value * compose.density.density).roundToInt() else 0
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(ime, Insets.of(0, 0, 0, height))
                    .setVisible(ime, shown)
                    .build()
            ViewCompat.dispatchApplyWindowInsets(host(), insets)
        }
        compose.waitForIdle()
    }

    private fun host(): View = compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)

    /** The band's pixels from top to bottom, along the screen's edge, where no pill floats over it. */
    private fun edgeColumn(): List<Color> {
        // Robolectric can hand back a stale picture until a redraw.
        compose.runOnUiThread { host().invalidate() }
        val pixels = compose.onNodeWithTag(BAR_EDGE_TAG).captureToImage().toPixelMap()
        return (0 until pixels.height).map { pixels[1, it] }
    }

    private fun assertColor(
        expected: Color,
        actual: Color,
    ) = assertTrue("expected $expected, drew $actual", distance(expected, actual) <= 4)

    private fun distance(
        a: Color,
        b: Color,
    ): Int {
        val channels = { c: Color -> listOf(c.red, c.green, c.blue).map { (it * 255).roundToInt() } }
        return channels(a).zip(channels(b)).maxOf { (x, y) -> abs(x - y) }
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val TABLET = WindowGeometry(widthDp = 1280f, heightDp = 800f)
        val KEYBOARD = 300.dp

        /** The pill (56 dp) and its margins, in a window with no navigation bar. */
        val BAR_BAND = 80.dp
        const val FADE_SAMPLE_MS = 48L
        const val MAX_STEP = 3
    }
}
