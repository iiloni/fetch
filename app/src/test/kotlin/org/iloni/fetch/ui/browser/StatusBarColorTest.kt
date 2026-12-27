package org.iloni.fetch.ui.browser

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.PreviewExpansion
import org.iloni.fetch.core.design.DarkFetchColors
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.MENU_BUTTON_TAG
import org.iloni.fetch.ui.devconsole.DEV_CONSOLE_CLOSE_TAG
import org.iloni.fetch.ui.devconsole.MENU_DEV_CONSOLE_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.iloni.fetch.ui.peek.PEEK_PROMOTE_TAG
import org.iloni.fetch.ui.window.PARK_HANDLE_TAG
import org.iloni.fetch.ui.window.PARK_SHELF_TAG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * At the very top of a page the status bar takes the page's own color, read once the top has
 * settled, with icons to suit it; once the page's content scrolls under it, both follow the page's
 * background there.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp")
class StatusBarColorTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)
    private val settings = FakeSettingsRepository()
    private lateinit var host: View
    private var covered by mutableStateOf(false)

    @After
    fun stopController() {
        scope.cancel()
    }

    private val session: FakeEngineSession get() = engine.session

    @Test
    fun atTheTopTheStatusBarTakesThePagesColor() {
        show()
        load(color = DARK)

        assertTrue("the page was never read", session.pageEdgeSamples > 0)
        assertColor(Color(DARK), edgeColor())
        assertFalse("dark icons over a dark page", darkStatusIcons())
    }

    @Test
    fun darkeningThePageInPlaceIsReadAtOnce() {
        show()
        load(color = LIGHT)
        assertTrue(darkStatusIcons())

        compose.runOnIdle {
            session.pageTopColor = DARK
            controller.toggleDarkPage()
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertColor(Color(DARK), edgeColor())
        assertFalse("dark icons over a darkened page", darkStatusIcons())
    }

    @Test
    fun overALightPageTheIconsTurnDark() {
        show()
        load(color = LIGHT)
        assertColor(Color(LIGHT), edgeColor())
        assertTrue("light icons over a light page", darkStatusIcons())
    }

    @Test
    fun scrolledDownTheIconsSuitWhatThePageShowsThereNotTheTheme() {
        show(darkTheme = true)
        load(color = LIGHT)
        scrollTo(STATUS_BAR_CSS_PX * 3)
        assertTrue("dark icons over a light page in the dark theme", darkStatusIcons())
        assertTrue("dark navigation icons over a light page", darkNavigationIcons())

        // Further down, the page turns dark at the top and stays light at the bottom.
        session.pageTopColor = DARK
        session.pageBottomColor = LIGHT
        scrollTo(STATUS_BAR_CSS_PX * 30)
        assertFalse(darkStatusIcons())
        assertTrue(darkNavigationIcons())
    }

    @Test
    fun withoutLiveBlurTheStatusBarTakesTheColorAtThePagesTopAsItIsScrolled() {
        settings.current.value = BrowserSettings(preferLiveBlur = false)
        show(darkTheme = true)
        load(color = DARK)
        session.pageTopColor = LIGHT
        scrollTo(STATUS_BAR_CSS_PX * 3)
        val flat = Color(LIGHT).copy(alpha = DarkFetchColors.glassFallbackTint.alpha)
        assertColor(flat.compositeOver(Color(DARK)), edgeColor())
    }

    @Test
    fun backAtTheTopThePagesColorReturnsAtOnce() {
        show()
        load(color = DARK)
        scrollTo(STATUS_BAR_CSS_PX * 3)
        val samples = session.pageEdgeSamples

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { session.scrollTo(0) }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertEquals("not read again yet", samples, session.pageEdgeSamples)
        assertColor(Color(DARK), edgeColor())
        assertFalse(darkStatusIcons())
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun aLongScrollIsReadAFewTimesASecondNotEveryFrame() {
        show(darkTheme = true)
        load(color = DARK)
        val samples = session.pageEdgeSamples

        compose.mainClock.autoAdvance = false
        session.pageTopColor = LIGHT
        repeat(SCROLL_FRAMES) { frame ->
            compose.runOnUiThread { session.scrollTo((frame + 1) * 100) }
            compose.mainClock.advanceTimeByFrame()
        }
        val reads = session.pageEdgeSamples - samples
        assertTrue("$reads reads over about a second", reads in 3..8)
        assertTrue("the icons keep up while it moves", darkStatusIcons())
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun aButtonAtTheTopOfAScrolledPageIsNotItsBackground() {
        settings.current.value = BrowserSettings(preferLiveBlur = false)
        show(darkTheme = true)
        load(color = LIGHT)
        session.pageTopColor = DARK
        session.pageBackground = LIGHT
        scrollTo(STATUS_BAR_CSS_PX * 3)
        assertTrue("the icons suit the background", darkStatusIcons())
        val flat = Color(LIGHT).copy(alpha = DarkFetchColors.glassFallbackTint.alpha)
        assertColor(flat.compositeOver(Color(LIGHT)), edgeColor())
    }

    @Test
    fun aNewPageIsNotGivenTheLastPagesColor() {
        show()
        load(color = DARK)
        assertFalse(darkStatusIcons())

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            session.pageTopColor = LIGHT
            session.loadUrl("https://www.example.org/")
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertTrue("the theme's icons until the new page is read", darkStatusIcons())
        compose.mainClock.autoAdvance = true

        settle()
        assertTrue(darkStatusIcons())
        assertColor(Color(LIGHT), edgeColor())
    }

    @Test
    fun eachTabKeepsItsPagesColor() {
        show()
        load(color = DARK)
        val first = compose.runOnIdle { controller.tabs.value.activeTabId!! }
        compose.runOnIdle {
            controller.openTab("https://two.example/")
            session.pageTopColor = LIGHT
            session.finishLoading(title = "Two")
        }
        settle()
        assertTrue(darkStatusIcons())

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { controller.selectTab(first) }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertFalse("the first tab's dark color, known at once", darkStatusIcons())
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun theNewTabPageAndFullscreenHandTheIconsBackToTheTheme() {
        show()
        load(color = DARK)
        assertFalse(darkStatusIcons())

        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        compose.waitForIdle()
        assertTrue("the light theme's icons in fullscreen", darkStatusIcons())

        compose.runOnIdle { session.update { it.copy(isFullScreen = false) } }
        // Robolectric hands the window its own insets, without a status bar, as the bars return.
        giveTheWindowAStatusBar()
        settle()
        assertFalse(darkStatusIcons())

        compose.runOnIdle { controller.openTab() }
        compose.waitForIdle()
        assertTrue("the light theme's icons over the new tab page", darkStatusIcons())
    }

    /** Its glass is the theme's, so the page has no say in the icons on it. */
    @Test
    fun aDevConsoleParkedThereHasTheIconsSuitItselfAndGivesThemBack() {
        settings.current.value = BrowserSettings(developerMode = true, devConsoleEnabled = true)
        engine.devConsole.setEnabled(true)
        show(darkTheme = true)
        load(color = LIGHT)
        tap(MENU_BUTTON_TAG)
        tap(MENU_DEV_CONSOLE_TAG)
        assertTrue("the page's, under an open one", darkStatusIcons())
        parkTheConsole()
        assertFalse("dark icons on dark glass", darkStatusIcons())

        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        settle()
        compose.onNodeWithTag(PARK_SHELF_TAG).assertDoesNotExist()
        compose.runOnIdle { session.update { it.copy(isFullScreen = false) } }
        giveTheWindowAStatusBar()
        settle()
        assertFalse(darkStatusIcons())

        tap(PARK_HANDLE_TAG)
        compose.onNodeWithTag(PARK_SHELF_TAG).assertDoesNotExist()
        assertTrue("the page's again", darkStatusIcons())
    }

    @Test
    fun theParkedConsolesGlassStaysThroughWhatLeavesTheStatusBarInSight() {
        settings.current.value = BrowserSettings(developerMode = true, devConsoleEnabled = true)
        engine.devConsole.setEnabled(true)
        show(darkTheme = true)
        load(color = LIGHT)
        tap(MENU_BUTTON_TAG)
        tap(MENU_DEV_CONSOLE_TAG)
        parkTheConsole()

        fun assertStrip(
            isThere: Boolean,
            where: String,
        ) {
            settle()
            val strips = compose.onAllNodesWithTag(PARK_SHELF_TAG).fetchSemanticsNodes().size
            assertEquals(where, if (isThere) 1 else 0, strips)
            assertFalse("light icons $where", darkStatusIcons())
        }
        assertStrip(true, "over a page")
        scrollTo(400, 900, 1_600)
        assertStrip(true, "over a page scrolled down, with the bar small")
        scrollTo(900, 400, 0)
        tap(MENU_BUTTON_TAG)
        assertStrip(true, "beside the menu")
        tap(MENU_BOOKMARKS_TAG)
        assertStrip(true, "over a sheet")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.runOnIdle { covered = true }
        assertStrip(false, "under Settings")
        compose.runOnIdle { covered = false }
        assertStrip(true, "back from Settings")
        val first = checkNotNull(controller.tabs.value.activeTabId)
        compose.runOnIdle { controller.openTab() }
        assertStrip(true, "over the new tab page")
        load(color = LIGHT)
        compose.runOnIdle { controller.openInSplit(first, SplitSlot.First) }
        assertStrip(true, "over split view")
    }

    /** The strip has an edge of its own, which the page's fade under it would double. */
    @Test
    fun thePagesFadeBelowTheStatusBarGoesWithTheParkedConsoleAndComesBackAfterIt() {
        fun below(): Float {
            compose.runOnUiThread { host.invalidate() }
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            val density = compose.density.density
            return pixels[(4 * density).toInt(), ((STATUS_BAR.value + 2) * density).toInt()].luminance()
        }
        settings.current.value = BrowserSettings(developerMode = true, devConsoleEnabled = true)
        engine.devConsole.setEnabled(true)
        show(darkTheme = true)
        load(color = LIGHT)
        // Down and a little up again, which has the bar whole.
        scrollTo(400, 1_600, 900, 400)
        val faded = below()
        assertTrue("$faded", faded > 0.3f)
        tap(MENU_BUTTON_TAG)
        tap(MENU_DEV_CONSOLE_TAG)
        parkTheConsole()
        assertTrue("${below()}", below() < 0.05f)

        // What needs its place has it fade away there, still parked.
        compose.runOnIdle { covered = true }
        settle()
        compose.runOnIdle { covered = false }
        settle()
        assertTrue("${below()}", below() < 0.05f)
        tap(MENU_BUTTON_TAG)
        tap(MENU_DEV_CONSOLE_TAG)
        tap(DEV_CONSOLE_CLOSE_TAG)
        assertEquals(faded, below(), 0.01f)
    }

    private class Moment(
        val strip: Color,
        val hasDarkIcons: Boolean,
    )

    /** Expands a preview of a [color] page, and returns the status bar in every frame until it is over. */
    private fun expandPreview(
        color: Int,
        scrolled: Boolean = false,
        frames: Int = EXPAND_FRAMES,
    ): List<Moment> {
        compose.runOnIdle { controller.peekAt("https://link.example/", Rect(100f, 700f, 200f, 740f)) }
        compose.waitForIdle()
        val preview = checkNotNull(controller.peek.value).session as FakeEngineSession
        compose.runOnIdle {
            preview.pageTopColor = color
            preview.finishLoading(title = "Previewed")
            if (scrolled) preview.scrollTo(STATUS_BAR_CSS_PX * 5)
        }
        settle()
        val samples = preview.pageEdgeSamples
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(PEEK_PROMOTE_TAG).performClick()
        val moments =
            List(frames) {
                compose.mainClock.advanceTimeByFrame()
                Moment(statusBarColor(), darkStatusIcons())
            }
        assertTrue("it was read on the way", preview.pageEdgeSamples > samples)
        compose.mainClock.autoAdvance = true
        settle()
        assertSame(preview, controller.session.value)
        return moments
    }

    /** What is on screen in the middle of the status bar, whatever draws it. */
    private fun statusBarColor(): Color {
        compose.runOnUiThread { host.invalidate() }
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        return pixels[pixels.width / 2, (STATUS_BAR.value / 2 * compose.density.density).roundToInt()]
    }

    private fun isNear(
        a: Color,
        b: Color,
    ) = listOf(a.red - b.red, a.green - b.green, a.blue - b.blue).all { abs(it) < 0.05f }

    /** Once the window has reached the icons, both are the coming page's for good, and before that the last one's. */
    private fun assertGoesOverOnce(
        moments: List<Moment>,
        to: Int,
    ) {
        val from = moments.indexOfFirst { isNear(it.strip, Color(to)) }
        assertTrue("it never came", from > 0)
        moments.drop(from).forEachIndexed { index, it ->
            assertTrue("frame ${from + index}: ${it.strip}", isNear(it.strip, Color(to)))
        }
        val isLight = to == LIGHT
        val turned = moments.indexOfFirst { it.hasDarkIcons == isLight }
        assertTrue("the icons turned at $turned, the strip at $from", abs(turned - from) <= 2)
        assertTrue("and stayed so", moments.drop(turned).all { it.hasDarkIcons == isLight })
    }

    @Test
    fun anExpandingPreviewTakesTheStatusBarAlongOnce() {
        show(darkTheme = true)
        load(color = LIGHT)
        assertGoesOverOnce(expandPreview(DARK), DARK)
        assertColor(Color(DARK), edgeColor())
        assertGoesOverOnce(expandPreview(LIGHT), LIGHT)
        assertColor(Color(LIGHT), edgeColor())
    }

    @Test
    fun soDoesOneThatIsScrolledOrReplacesItsPage() {
        settings.current.value =
            BrowserSettings(preferLiveBlur = false, previewExpansion = PreviewExpansion.CurrentTab)
        show()
        load(color = DARK)
        scrollTo(STATUS_BAR_CSS_PX * 3)
        assertGoesOverOnce(expandPreview(LIGHT, scrolled = true), LIGHT)
        assertEquals(
            1,
            controller.tabs.value.tabs
                .count { !it.isBlank },
        )
    }

    private fun parkTheConsole() {
        compose.onNodeWithContentDescription("Dev console options").performClick()
        compose.onNodeWithText("Park at the edge").performClick()
        settle()
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        settle()
    }

    private fun show(darkTheme: Boolean = false) {
        val library = fakeLibrary()
        compose.setContent {
            FetchTheme(darkTheme = darkTheme) {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = PHONE,
                    shortcuts = FakeShortcutRepository(),
                    library = library,
                    covered = covered,
                )
            }
        }
        compose.waitForIdle()
        host = compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        giveTheWindowAStatusBar()
    }

    private fun load(color: Int?) {
        compose.runOnIdle {
            controller.openSession().loadUrl("https://www.example.com/")
            session.pageTopColor = color
            session.finishLoading(title = "A page")
        }
        settle()
    }

    private fun scrollTo(vararg positions: Int) {
        positions.forEach { y -> compose.runOnIdle { session.scrollTo(y) } }
        settle()
    }

    /** Past the page's settle and its second look, and the status bar's fades. */
    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(SETTLE_MS + REPAINT_MS)
        compose.waitForIdle()
    }

    /** Robolectric's window has no status bar; this one is 32 dp. */
    private fun giveTheWindowAStatusBar() {
        compose.waitForIdle()
        compose.runOnUiThread {
            val height = (STATUS_BAR.value * compose.activity.resources.displayMetrics.density).roundToInt()
            val statusBars = WindowInsetsCompat.Type.statusBars()
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(statusBars, Insets.of(0, height, 0, 0))
                    .setInsetsIgnoringVisibility(statusBars, Insets.of(0, height, 0, 0))
                    .build()
            ViewCompat.dispatchApplyWindowInsets(host, insets)
        }
        compose.waitForIdle()
    }

    private fun darkStatusIcons(): Boolean =
        compose.runOnUiThread {
            WindowCompat.getInsetsController(compose.activity.window, host).isAppearanceLightStatusBars
        }

    private fun darkNavigationIcons(): Boolean =
        compose.runOnUiThread {
            WindowCompat.getInsetsController(compose.activity.window, host).isAppearanceLightNavigationBars
        }

    /** The middle of the status bar. Robolectric can hand back a stale picture until a redraw. */
    private fun edgeColor(): Color {
        compose.runOnUiThread { host.invalidate() }
        val pixels = compose.onNodeWithTag(STATUS_BAR_EDGE_TAG).captureToImage().toPixelMap()
        val y = (STATUS_BAR.value / 2 * compose.activity.resources.displayMetrics.density).roundToInt()
        return pixels[pixels.width / 2, y]
    }

    private fun assertColor(
        expected: Color,
        actual: Color,
    ) {
        val channels = { c: Color -> listOf(c.red, c.green, c.blue).map { (it * 255).roundToInt() } }
        val distance = channels(expected).zip(channels(actual)).maxOf { (a, b) -> abs(a - b) }
        assertTrue("expected ${channels(expected)}, drew ${channels(actual)}", distance <= 4)
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val STATUS_BAR = 32.dp

        // Page scrolls are CSS pixels, about a dp each.
        const val STATUS_BAR_CSS_PX = 32
        const val DARK = 0xFF1F2A44.toInt()
        const val LIGHT = 0xFFF4EBD0.toInt()
        const val SETTLE_MS = 200L
        const val REPAINT_MS = 1_000L

        /** Until the page is long in its tab, but not until its colors are read there. */
        const val EXPAND_FRAMES = 60

        /** About a second of frames. */
        const val SCROLL_FRAMES = 60
    }
}
