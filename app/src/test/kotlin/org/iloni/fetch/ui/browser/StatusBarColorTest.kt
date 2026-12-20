package org.iloni.fetch.ui.browser

import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.core.engine.testing.FakeEngineSession
import org.iloni.fetch.testing.FakeSettingsRepository
import org.iloni.fetch.testing.testBrowserController
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.iloni.fetch.ui.library.fakeLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/**
 * The status bar over a page takes the color of the page's top edge, read once the page
 * settles, and its icons stay legible over that color.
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

    @After
    fun stopController() {
        scope.cancel()
    }

    private val session: FakeEngineSession get() = engine.session

    @Test
    fun theStatusBarTakesTheColorOfThePagesTopEdge() {
        show()
        load(color = DARK)

        assertTrue("the page was never read", session.pageTopColorSamples > 0)
        assertEquals(Color(DARK), edgeColor())
    }

    @Test
    fun itsIconsTurnLightOverADarkPageAndDarkOverALightOne() {
        show()
        load(color = DARK)
        assertFalse("dark icons over a dark page", darkStatusIcons())

        compose.runOnIdle { session.pageTopColor = LIGHT }
        scrollTo(400)
        assertTrue("light icons over a light page", darkStatusIcons())
        assertEquals(Color(LIGHT), edgeColor())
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
        settle()
        assertFalse(darkStatusIcons())

        compose.runOnIdle { controller.openTab() }
        compose.waitForIdle()
        assertTrue("the light theme's icons over the new tab page", darkStatusIcons())
    }

    @Test
    fun aScrollingPageIsReadOnlyOnceItStops() {
        show()
        load(color = DARK)
        val before = session.pageTopColorSamples

        compose.mainClock.autoAdvance = false
        repeat(SCROLL_FRAMES) { frame ->
            compose.runOnUiThread { session.scrollTo((frame + 1) * SCROLL_STEP) }
            compose.mainClock.advanceTimeByFrame()
        }
        assertEquals("read mid-scroll", before, session.pageTopColorSamples)

        compose.mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals("read once it stopped", before + 1, session.pageTopColorSamples)
        compose.mainClock.advanceTimeBy(REPAINT_MS)
        assertEquals("read again for a late header", before + 2, session.pageTopColorSamples)
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun nothingIsReadWhileThePageIsFullscreen() {
        show()
        load(color = DARK)
        compose.runOnIdle { session.update { it.copy(isFullScreen = true) } }
        settle()
        val before = session.pageTopColorSamples

        scrollTo(200, 600)
        assertEquals(before, session.pageTopColorSamples)
    }

    private fun show() {
        compose.setContent {
            FetchTheme(darkTheme = false) {
                BrowserScreen(
                    controller = controller,
                    settings = settings,
                    engine = engine.info,
                    channel = ReleaseChannel.Dev,
                    window = PHONE,
                    shortcuts = FakeShortcutRepository(),
                    library = fakeLibrary(),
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

    /** Past the page's settle and its second look, and the status bar's fade to the color. */
    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(SETTLE_MS + REPAINT_MS)
        compose.waitForIdle()
    }

    /** Robolectric's window has no status bar; this one is 32 dp. */
    private fun giveTheWindowAStatusBar() {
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

    /** The middle of the status bar. Robolectric can hand back a stale picture until a redraw. */
    private fun edgeColor(): Color {
        compose.runOnUiThread { host.invalidate() }
        val pixels = compose.onNodeWithTag(STATUS_BAR_EDGE_TAG).captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2]
    }

    private companion object {
        val PHONE = WindowGeometry(widthDp = 411f, heightDp = 914f)
        val STATUS_BAR = 32.dp
        const val DARK = 0xFF1F2A44.toInt()
        const val LIGHT = 0xFFF4EBD0.toInt()
        const val SETTLE_MS = 200L
        const val REPAINT_MS = 1_000L
        const val SCROLL_FRAMES = 20
        const val SCROLL_STEP = 40
    }
}
