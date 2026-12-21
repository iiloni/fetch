package org.iloni.fetch.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.chrisbanes.haze.rememberHazeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FetchGlassTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var mode: FetchGlassMode

    @Test
    fun modeFollowsTheBackdropAndSettings() {
        assertEquals(
            FetchGlassMode.Blur,
            fetchGlassMode(hasBackdrop = true, blurEnabled = true, reducedTransparency = false),
        )
        assertEquals(
            FetchGlassMode.Tint,
            fetchGlassMode(hasBackdrop = true, blurEnabled = false, reducedTransparency = false),
        )
        assertEquals(
            FetchGlassMode.Tint,
            fetchGlassMode(hasBackdrop = false, blurEnabled = true, reducedTransparency = false),
        )
        for (backdrop in listOf(true, false)) {
            for (blur in listOf(true, false)) {
                assertEquals(FetchGlassMode.Solid, fetchGlassMode(backdrop, blur, reducedTransparency = true))
            }
        }
    }

    @Test
    fun withoutLiveBlurGlassIsACrispTint() {
        render(darkTheme = false, blurEnabled = false)
        assertEquals(FetchGlassMode.Tint, mode)
        val colors = LightFetchColors
        assertColor(
            colors.glassFallbackTint.compositeOver(colors.background),
            page().at(GLASS_CENTER_X, GLASS_CENTER_Y),
        )
    }

    @Test
    fun theSurfaceViewBackendNeverFakesABlur() {
        // Over a hard black and white edge, a tint keeps the edge crisp; a blur would smear it.
        render(darkTheme = false, blurEnabled = false, stripes = true)
        val pixels = page()
        val colors = LightFetchColors
        assertColor(colors.glassFallbackTint.compositeOver(Color.Black), pixels.at(STRIPE_EDGE - 2.dp, GLASS_CENTER_Y))
        assertColor(colors.glassFallbackTint.compositeOver(Color.White), pixels.at(STRIPE_EDGE + 2.dp, GLASS_CENTER_Y))
    }

    @Test
    fun thePageIsOnlyRecordedWhileGlassCanBlurIt() {
        lateinit var glass: FetchGlass
        compose.setContent {
            CompositionLocalProvider(LocalFetchGlassState provides rememberHazeState()) {
                FetchTheme(reducedTransparency = true) { glass = FetchTheme.glass }
            }
        }
        compose.runOnIdle { assertSame(Modifier, Modifier.fetchGlassSource(glass)) }
    }

    @Test
    fun reducedTransparencyMakesGlassSolid() {
        render(darkTheme = true, blurEnabled = true, reducedTransparency = true)
        assertEquals(FetchGlassMode.Solid, mode)
        assertColor(DarkFetchColors.surfaceElevated, page().at(GLASS_CENTER_X, GLASS_CENTER_Y))
    }

    @Test
    fun liveBlurTintsTheBlurredPage() {
        render(darkTheme = false, blurEnabled = true)
        assertEquals(FetchGlassMode.Blur, mode)
        // A blurred flat page is the page itself, so the glass shows the thin tint over it
        // (or, where Haze cannot blur, the equally legible fallback tint).
        val colors = LightFetchColors
        val center = page().at(GLASS_CENTER_X, GLASS_CENTER_Y)
        val expected = listOf(colors.glassTint, colors.glassFallbackTint).map { it.compositeOver(colors.background) }
        assertTrue("glass center is ${center.hex()}", expected.any { it.distanceTo(center) <= 4 })
    }

    @Test
    fun glassCarriesAHighlightAlongItsTopEdge() {
        render(darkTheme = true, blurEnabled = false)
        val pixels = page()
        val highlight = pixels.at(GLASS_CENTER_X, GLASS_TOP + 1.5.dp)
        val body = pixels.at(GLASS_CENTER_X, GLASS_CENTER_Y)
        assertTrue(
            "highlight ${highlight.hex()} over body ${body.hex()}",
            highlight.luminanceSum() > body.luminanceSum() + 0.02f,
        )
    }

    @Test
    fun glassCastsASoftShadow() {
        render(darkTheme = false, blurEnabled = false)
        val pixels = page()
        val underneath = pixels.at(GLASS_CENTER_X, GLASS_TOP + GLASS_HEIGHT + 4.dp)
        val clear = pixels.at(2.dp, 2.dp)
        assertTrue(
            "shadow ${underneath.hex()} on page ${clear.hex()}",
            underneath.luminanceSum() < clear.luminanceSum() - 0.01f,
        )
    }

    @Test
    fun theShadowFadesOutInsteadOfStoppingInALine() {
        render(darkTheme = false, blurEnabled = false)
        val pixels = page()
        val clear = pixels.at(2.dp, 2.dp).luminanceSum()
        // Thin glass casts a 30 dp blur, 10 dp down and drawn in by 10 dp. Compose's own drop
        // shadow cut it off in a straight line 30 dp below the glass; it reaches past that.
        val bottom = GLASS_TOP + GLASS_HEIGHT
        val column = (2..60).map { below -> pixels.at(GLASS_CENTER_X, bottom + below.dp).luminanceSum() }
        assertTrue("still shading past the old edge", pixels.at(GLASS_CENTER_X, bottom + 32.dp).luminanceSum() < clear)
        // It lightens steadily all the way, with no step where it ends.
        column.zipWithNext().forEach { (nearer, further) ->
            assertTrue(
                "$nearer then $further",
                further >= nearer - 0.005f,
            )
        }
        val steps = column.zipWithNext { nearer, further -> further - nearer }
        assertTrue("largest step ${steps.max()}", steps.max() <= 0.015f)
    }

    @Test
    fun thickGlassUsesTheThickTint() {
        render(darkTheme = true, blurEnabled = true, thick = true)
        val colors = DarkFetchColors
        val center = page().at(GLASS_CENTER_X, GLASS_CENTER_Y)
        val expected =
            listOf(
                colors.glassThickTint,
                colors.glassFallbackTint,
            ).map { it.compositeOver(colors.background) }
        assertTrue("thick glass center is ${center.hex()}", expected.any { it.distanceTo(center) <= 4 })
    }

    private fun render(
        darkTheme: Boolean,
        blurEnabled: Boolean,
        reducedTransparency: Boolean = false,
        thick: Boolean = false,
        stripes: Boolean = false,
    ) {
        compose.setContent {
            FetchTheme(darkTheme = darkTheme, reducedMotion = false, reducedTransparency = reducedTransparency) {
                val state = rememberHazeState()
                CompositionLocalProvider(
                    LocalFetchGlassState provides state,
                    LocalFetchGlassBlurEnabled provides blurEnabled,
                ) {
                    Box(Modifier.size(PAGE_WIDTH, PAGE_HEIGHT).testTag(PAGE)) {
                        val glass = FetchTheme.glass
                        Page(stripes, Modifier.matchParentSize().fetchGlassSource(glass))
                        mode = glass.mode
                        val shape = FetchTheme.shapes.pill
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = GLASS_TOP)
                                .size(GLASS_WIDTH, GLASS_HEIGHT)
                                .then(
                                    if (thick) {
                                        Modifier.fetchGlassThick(
                                            glass,
                                            shape,
                                        )
                                    } else {
                                        Modifier.fetchGlass(glass, shape)
                                    },
                                ),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Composable
    private fun Page(
        stripes: Boolean,
        modifier: Modifier = Modifier,
    ) {
        if (stripes) {
            Row(modifier) {
                Box(Modifier.width(STRIPE_EDGE).fillMaxHeight().background(Color.Black))
                Box(Modifier.width(PAGE_WIDTH - STRIPE_EDGE).fillMaxHeight().background(Color.White))
            }
        } else {
            Box(modifier.background(FetchTheme.colors.background))
        }
    }

    private fun page(): PixelMap =
        compose
            .onNodeWithTag(PAGE)
            .captureToImage()
            .toPixelMap()

    private fun PixelMap.at(
        x: Dp,
        y: Dp,
    ): Color = with(compose.density) { this@at[x.toPx().toInt(), y.toPx().toInt()] }

    private fun assertColor(
        expected: Color,
        actual: Color,
    ) {
        assertTrue("expected ${expected.hex()}, drew ${actual.hex()}", expected.distanceTo(actual) <= 3)
    }

    private fun Color.channels() = listOf(red, green, blue).map { (it * 255).toInt() }

    private fun Color.distanceTo(other: Color) = channels().zip(other.channels()).maxOf { (a, b) -> abs(a - b) }

    private fun Color.luminanceSum() = red + green + blue

    private fun Color.hex() = channels().joinToString("", "#") { "%02X".format(it) }

    private companion object {
        const val PAGE = "page"
        val PAGE_WIDTH = 240.dp
        val PAGE_HEIGHT = 160.dp
        val GLASS_WIDTH = 200.dp
        val GLASS_HEIGHT = 56.dp
        val GLASS_TOP = 40.dp
        val GLASS_CENTER_X = 120.dp
        val GLASS_CENTER_Y = GLASS_TOP + 28.dp
        val STRIPE_EDGE = 120.dp
    }
}
