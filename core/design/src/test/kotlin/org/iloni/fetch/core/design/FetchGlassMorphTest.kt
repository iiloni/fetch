package org.iloni.fetch.core.design

import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.chrisbanes.haze.rememberHazeState
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Glass on a container that morphs, as the bar's pill is on its `AnimatedContent` (FET-23).
 *
 * The pictures are rendered through Android's hardware pipeline, which keeps each layer's
 * recording until something invalidates it, as a device does. The default software capture
 * draws every layer afresh on each capture, which would hide a layer left with a stale
 * recording. A picture is taken every few frames, because on a device every frame is drawn.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FetchGlassMorphTest {
    @get:Rule
    val compose = createComposeRule()

    private var wide by mutableStateOf(false)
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
    fun liveBlurGlassStaysAfterTheMorphSettles() {
        val colors = LightFetchColors
        assertGlassSurvivesMorphs(
            FetchGlassMode.Blur,
            colors,
            listOf(colors.glassTint, colors.glassFallbackTint).map { it.compositeOver(PAGE_COLOR) },
        )
    }

    @Test
    fun tintGlassStaysAfterTheMorphSettles() {
        val colors = DarkFetchColors
        assertGlassSurvivesMorphs(
            FetchGlassMode.Tint,
            colors,
            listOf(colors.glassFallbackTint.compositeOver(PAGE_COLOR)),
        )
    }

    @Test
    fun solidGlassStaysAfterTheMorphSettles() {
        // Dark, where the highlight shows on the opaque surface; on light it is white on white.
        val colors = DarkFetchColors
        assertGlassSurvivesMorphs(FetchGlassMode.Solid, colors, listOf(colors.surfaceElevated))
    }

    /**
     * Morphs the glass's container back and forth with the bar's springs and checks the fill
     * and the top highlight once each morph has settled. Its content fades out on the quick
     * spring, well before the size settles on the bar spring. That frees the container's layer
     * while the size still animates, and is what left the glass with a stale recording.
     */
    private fun assertGlassSurvivesMorphs(
        mode: FetchGlassMode,
        colors: FetchColors,
        fills: List<Color>,
    ) {
        show(mode, colors)
        awaitFrame { pixels -> fills.any { it.distanceTo(pixels.fill()) <= TOLERANCE } }
        repeat(MORPHS) {
            wide = !wide
            repeat(MORPH_FRAMES) { frame ->
                compose.mainClock.advanceTimeByFrame()
                if (frame % CAPTURE_EVERY == 0) capture()
            }
            // Several settled frames: a lost fill would stay lost on every one of them.
            repeat(SETTLED_FRAMES) {
                compose.mainClock.advanceTimeByFrame()
                val pixels = capture()
                val fill = pixels.fill()
                val where = "$mode glass after morphing to ${if (wide) "wide" else "narrow"}"
                assertTrue(
                    "$where drew ${fill.hex()}, expected ${fills.joinToString { it.hex() }}",
                    fills.any { it.distanceTo(fill) <= TOLERANCE },
                )
                val highlight = pixels.at(GLASS_CENTER_X, GLASS_TOP + 1.5.dp)
                assertTrue(
                    "$where lost its highlight: ${highlight.hex()} over ${fill.hex()}",
                    highlight.luminanceSum() > fill.luminanceSum() + 0.02f,
                )
            }
        }
    }

    private fun show(
        mode: FetchGlassMode,
        colors: FetchColors,
    ) {
        compose.setContent {
            FetchTheme(
                darkTheme = colors.isDark,
                reducedMotion = false,
                reducedTransparency = mode == FetchGlassMode.Solid,
            ) {
                host = LocalView.current
                val state = rememberHazeState()
                CompositionLocalProvider(
                    LocalFetchGlassState provides state,
                    LocalFetchGlassBlurEnabled provides (mode == FetchGlassMode.Blur),
                ) {
                    val glass = FetchTheme.glass
                    check(glass.mode == mode)
                    val motion = FetchTheme.motion
                    Box(Modifier.size(PAGE_WIDTH, PAGE_HEIGHT).testTag(PAGE)) {
                        Box(Modifier.matchParentSize().fetchGlassSource(glass).background(PAGE_COLOR))
                        AnimatedContent(
                            targetState = wide,
                            modifier = Modifier.align(Alignment.Center).fetchGlass(glass, FetchTheme.shapes.pill),
                            transitionSpec = {
                                (fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()))
                                    .using(SizeTransform(clip = true) { _, _ -> motion.bar() })
                            },
                            label = "morph",
                        ) { isWide ->
                            Box(Modifier.size(if (isWide) WIDE else NARROW, GLASS_HEIGHT))
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun awaitFrame(ready: (PixelMap) -> Boolean) {
        // Robolectric draws in software between pictures, and after the first test it leaves the
        // host view's own recording empty until the view is invalidated. Only the view's own
        // recording is redone: every Compose layer keeps its recording until it is invalidated.
        compose.runOnUiThread { host.invalidate() }
        repeat(WARM_UP_FRAMES) {
            if (ready(capture())) return
            compose.mainClock.advanceTimeByFrame()
        }
        error("the glass never drew: ${capture().fill().hex()}")
    }

    private fun capture(): PixelMap =
        compose
            .onNodeWithTag(PAGE)
            .captureToImage()
            .toPixelMap()

    private fun PixelMap.fill(): Color = at(GLASS_CENTER_X, GLASS_CENTER_Y)

    private fun PixelMap.at(
        x: Dp,
        y: Dp,
    ): Color = with(compose.density) { this@at[x.toPx().toInt(), y.toPx().toInt()] }

    private fun Color.channels() = listOf(red, green, blue).map { (it * 255).toInt() }

    private fun Color.distanceTo(other: Color) = channels().zip(other.channels()).maxOf { (a, b) -> abs(a - b) }

    private fun Color.luminanceSum() = red + green + blue

    private fun Color.hex() = channels().joinToString("", "#") { "%02X".format(it) }

    private companion object {
        const val RENDER_MODE = "robolectric.pixelCopyRenderMode"
        const val PAGE = "page"
        const val TOLERANCE = 6
        const val MORPHS = 3
        const val WARM_UP_FRAMES = 30

        // The bar spring settles in about 40 frames; the quick fades in about 20.
        const val MORPH_FRAMES = 60
        const val CAPTURE_EVERY = 4
        const val SETTLED_FRAMES = 3
        val PAGE_COLOR = Color.Black
        val PAGE_WIDTH = 240.dp
        val PAGE_HEIGHT = 120.dp
        val NARROW = 120.dp
        val WIDE = 200.dp
        val GLASS_HEIGHT = 48.dp
        val GLASS_TOP = (PAGE_HEIGHT - GLASS_HEIGHT) / 2
        val GLASS_CENTER_X = PAGE_WIDTH / 2
        val GLASS_CENTER_Y = PAGE_HEIGHT / 2
    }
}
