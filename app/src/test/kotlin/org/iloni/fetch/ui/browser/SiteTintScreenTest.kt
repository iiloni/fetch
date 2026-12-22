package org.iloni.fetch.ui.browser

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.design.BlackFetchColors
import org.iloni.fetch.core.design.DarkFetchColors
import org.iloni.fetch.core.design.FetchColors
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LightFetchColors
import org.iloni.fetch.core.design.fetchSiteWash
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.BAR_TAG
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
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

/** Site tint: the pill's glass over a regular page takes a hint of its color, and nowhere else. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp")
class SiteTintScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeBrowserEngine()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller: BrowserController = testBrowserController(engine, scope)

    // Without a live blur the pill's fill is one flat color, known exactly.
    private val settings = FakeSettingsRepository(BrowserSettings(preferLiveBlur = false, siteTint = true))
    private var colors by mutableStateOf(LightFetchColors)

    private val session: FakeEngineSession get() = engine.session

    @After
    fun stopController() {
        scope.cancel()
    }

    @Test
    fun aRegularPageTintsThePillInEveryTheme() {
        show()
        load(RED)
        for (theme in listOf(LightFetchColors, DarkFetchColors, BlackFetchColors)) {
            compose.runOnIdle { colors = theme }
            settle()
            assertPill(theme, RED)
        }
    }

    @Test
    fun itIsOffUnlessTurnedOnAndFollowsTheSettingLive() {
        settings.current.value = BrowserSettings(preferLiveBlur = false)
        show()
        load(RED)
        assertPill(LightFetchColors, null)

        compose.runOnIdle { settings.current.value = settings.current.value.copy(siteTint = true) }
        settle()
        assertPill(LightFetchColors, RED)
    }

    @Test
    fun aWhitePageLeavesTheGlassPlain() {
        show()
        load(Color.White)
        assertPill(LightFetchColors, null)
    }

    @Test
    fun theNewTabPageIsNotTinted() {
        show()
        load(RED)
        assertPill(LightFetchColors, RED)
        compose.runOnIdle { controller.openTab() }
        settle()
        assertPill(LightFetchColors, null)
    }

    @Test
    fun privateTabsAreNotTinted() {
        show()
        load(RED)
        compose.runOnIdle {
            controller.openTab("https://private.example/", isPrivate = true)
            session.pageTopColor = BLUE.toArgb()
            session.finishLoading(title = "Private")
        }
        settle()
        assertPill(LightFetchColors, null)
    }

    @Test
    fun eachTabBringsItsOwnColor() {
        show()
        load(RED)
        val first = compose.runOnIdle { controller.tabs.value.activeTabId!! }
        compose.runOnIdle {
            controller.openTab("https://two.example/")
            session.pageTopColor = BLUE.toArgb()
            session.finishLoading(title = "Two")
        }
        settle()
        assertPill(LightFetchColors, BLUE)

        compose.runOnIdle { controller.selectTab(first) }
        settle()
        assertPill(LightFetchColors, RED)
    }

    @Test
    fun scrollingPastOtherColorsKeepsTheSitesOwn() {
        show()
        load(RED)
        session.pageTopColor = BLUE.toArgb()
        // Up again a little, so the bar is back in full.
        for (y in listOf(300, 600, 900, 700, 500)) compose.runOnIdle { session.scrollTo(y) }
        settle()
        assertPill(LightFetchColors, RED)
    }

    @Test
    fun followingALinkKeepsTheTintUntilTheNextPagesColorIsKnown() {
        show()
        load(RED)
        val samples = session.pageEdgeSamples
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            session.pageTopColor = BLUE.toArgb()
            session.loadUrl("https://www.example.com/next")
        }
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        assertEquals("the next page is not read yet", samples, session.pageEdgeSamples)
        assertPill(LightFetchColors, RED)
        compose.mainClock.autoAdvance = true

        compose.runOnIdle { session.finishLoading(title = "Next") }
        settle()
        assertPill(LightFetchColors, BLUE)
    }

    private fun show() {
        compose.setContent {
            FetchTheme(darkTheme = colors.isDark, pureBlack = colors == BlackFetchColors) {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    window = PHONE,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
                )
            }
        }
        compose.waitForIdle()
    }

    private fun load(color: Color) {
        compose.runOnIdle {
            controller.openSession().loadUrl("https://a.io/")
            session.pageTopColor = color.toArgb()
            session.finishLoading(title = "A page")
        }
        settle()
    }

    /** Past the page's settle and its second look, and the tint's fade. */
    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.waitForIdle()
    }

    /** The pill's fill, over the empty page a fake session shows, with [site]'s wash or none. */
    private fun assertPill(
        theme: FetchColors,
        site: Color?,
    ) {
        val behind = if (controller.tabs.value.isPrivate) theme.privateSurface else theme.background
        val plain = theme.glassFallbackTint.compositeOver(behind)
        val expected = site?.let { fetchSiteWash(it, theme).compositeOver(plain) } ?: plain
        val drawn = pillFill()
        assertTrue("expected ${expected.channels()}, drew ${drawn.channels()}", distance(expected, drawn) <= 2)
    }

    /** Inside the pill's rounded end, left of the lock and the address, where only glass is. */
    private fun pillFill(): Color {
        compose.runOnUiThread {
            compose.activity.window.decorView
                .invalidate()
        }
        val bounds = compose.onNodeWithTag(BAR_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val pixels: PixelMap = compose.onRoot().captureToImage().toPixelMap()
        val inset = with(compose.density) { PILL_END.toPx() }
        return pixels[(bounds.left + inset).roundToInt(), bounds.center.y.roundToInt()]
    }

    private fun Color.channels() = listOf(red, green, blue).map { (it * 255).roundToInt() }

    private fun distance(
        a: Color,
        b: Color,
    ) = a.channels().zip(b.channels()).maxOf { (x, y) -> abs(x - y) }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val RED = Color(0xFFCC0000)
        val BLUE = Color(0xFF1A4FD0)
        val PILL_END = 5.dp
        const val SETTLE_MS = 2_000L
    }
}
