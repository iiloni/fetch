package org.iloni.fetch.ui.bar

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.chrisbanes.haze.rememberHazeState
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchColors
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LightFetchColors
import org.iloni.fetch.core.design.LocalFetchGlassBlurEnabled
import org.iloni.fetch.core.design.LocalFetchGlassState
import org.iloni.fetch.core.design.fetchGlassSource
import org.iloni.fetch.tier.LayoutTier
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The pill keeps its glass as it morphs between Browsing, the collapsed mini-pill and Editing
 * (FET-23). Before the fix, every morph that settled left the pill's text over the bare page:
 * glass drew in a layer that the settling `AnimatedContent` handed to another layer without a
 * redraw.
 *
 * Rendered through Android's hardware pipeline, which keeps layer recordings between frames as
 * a device does (see `FetchGlassMorphTest` in `:core:design`), over a black page the glass blurs.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h914dp")
class BarGlassTest {
    @get:Rule
    val compose = createComposeRule()

    private var mode by mutableStateOf(BarMode.Browsing)
    private lateinit var host: View

    @Before
    fun renderInHardware() {
        System.setProperty(RENDER_MODE, "hardware")
    }

    @After
    fun restoreRenderMode() {
        System.clearProperty(RENDER_MODE)
    }

    @Test
    fun thePillKeepsItsGlassThroughEveryMorph() {
        show()
        awaitGlass()
        for (next in listOf(
            BarMode.Collapsed,
            BarMode.Browsing,
            BarMode.Editing,
            BarMode.Browsing,
            BarMode.Collapsed,
            BarMode.Browsing,
        )) {
            mode = next
            repeat(MORPH_FRAMES) { frame ->
                compose.mainClock.advanceTimeByFrame()
                if (frame % CAPTURE_EVERY == 0) capture()
            }
            repeat(SETTLED_FRAMES) {
                compose.mainClock.advanceTimeByFrame()
                assertGlass(capture())
            }
        }
    }

    private fun show() {
        compose.setContent {
            FetchTheme(darkTheme = false, reducedMotion = false) {
                host = LocalView.current
                CompositionLocalProvider(
                    LocalFetchGlassState provides rememberHazeState(),
                    LocalFetchGlassBlurEnabled provides true,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().fetchGlassSource(FetchTheme.glass).background(PAGE_COLOR))
                        BrowserBar(
                            tier = LayoutTier.Compact,
                            mode = mode,
                            strategy = CollapseStrategy.Center,
                            side = UrlPillSide.Right,
                            page = PageChrome(label = AddressLabel.Host("a.io"), security = PageSecurity.Secure),
                            editor = TextFieldValue(),
                            actions = BarActions(),
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    /** Waits out Robolectric's first pictures, which can come back empty (see `FetchGlassMorphTest`). */
    private fun awaitGlass() {
        compose.runOnUiThread { host.invalidate() }
        repeat(WARM_UP_FRAMES) {
            val pixels = capture()
            if (expectedFills(COLORS).any { it.distanceTo(pixels.fill()) <= TOLERANCE }) return
            compose.mainClock.advanceTimeByFrame()
        }
        error("the pill never drew its glass")
    }

    private fun assertGlass(pixels: PixelMap) {
        val fill = pixels.fill()
        val expected = expectedFills(COLORS)
        assertTrue(
            "the $mode pill drew ${fill.hex()} where its glass should be, expected ${expected.joinToString {
                it.hex()
            }}",
            expected.any { it.distanceTo(fill) <= TOLERANCE },
        )
    }

    /** Thin glass while browsing or collapsed, thick while editing, or the fallback tint. */
    private fun expectedFills(colors: FetchColors): List<Color> {
        val tint = if (mode == BarMode.Editing) colors.glassThickTint else colors.glassTint
        return listOf(tint, colors.glassFallbackTint).map { it.compositeOver(PAGE_COLOR) }
    }

    /**
     * A point of the pill that only glass covers: right of the short address and left of the
     * tab count while browsing; inside the right end of the mini-pill and the editing pill, which
     * show no trailing control with nothing typed.
     */
    private fun PixelMap.fill(): Color {
        val pill = pillBounds()
        val inset = if (mode == BarMode.Browsing) BROWSING_GLASS_INSET else END_GLASS_INSET
        val x = pill.right - with(compose.density) { inset.toPx() }
        return this[x.toInt(), pill.center.y.toInt()]
    }

    private fun pillBounds(): Rect =
        compose
            .onNodeWithTag(BAR_TAG, useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot

    private fun capture(): PixelMap = compose.onRoot().captureToImage().toPixelMap()

    private fun Color.channels() = listOf(red, green, blue).map { (it * 255).toInt() }

    private fun Color.distanceTo(other: Color) = channels().zip(other.channels()).maxOf { (a, b) -> abs(a - b) }

    private fun Color.hex() = channels().joinToString("", "#") { "%02X".format(it) }

    private companion object {
        const val RENDER_MODE = "robolectric.pixelCopyRenderMode"
        const val TOLERANCE = 6
        const val WARM_UP_FRAMES = 30

        // The bar spring settles in about 40 frames; the quick fades in about 20.
        const val MORPH_FRAMES = 60
        const val CAPTURE_EVERY = 4
        const val SETTLED_FRAMES = 3
        val COLORS = LightFetchColors
        val PAGE_COLOR = Color.Black

        // The menu and tab count buttons (48 dp each) inside the pill's 4 dp inset, and a gap.
        val BROWSING_GLASS_INSET: Dp = 4.dp + 48.dp + 48.dp + 8.dp
        val END_GLASS_INSET: Dp = 10.dp
    }
}
