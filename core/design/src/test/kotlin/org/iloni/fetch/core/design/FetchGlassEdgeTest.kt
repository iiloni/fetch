package org.iloni.fetch.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The feathered glass that Fetch's own screens scroll under at the top and bottom. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FetchGlassEdgeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun withoutLiveBlurTheTopEdgeIsTintAtTheEdgeAndClearWhereItEnds() {
        render(FetchGlassEdge.Top, reducedTransparency = false)
        val colors = LightFetchColors
        val pixels = page()
        assertColor(colors.glassFallbackTint.compositeOver(Color.Black), pixels.at(EDGE_HEIGHT * 0.1f))
        assertColor(Color.Black, pixels.at(EDGE_HEIGHT - 1.dp))
        // In between it eases out, with no hard line.
        val middle = pixels.at(EDGE_HEIGHT * 0.7f)
        assertTrue(middle.luminanceSum() > 0.05f)
        assertTrue(middle.luminanceSum() < colors.glassFallbackTint.compositeOver(Color.Black).luminanceSum())
    }

    @Test
    fun theBottomEdgeFeathersUpward() {
        render(FetchGlassEdge.Bottom, reducedTransparency = false)
        val colors = LightFetchColors
        val pixels = page()
        assertColor(colors.glassFallbackTint.compositeOver(Color.Black), pixels.at(EDGE_HEIGHT * 0.9f))
        assertColor(Color.Black, pixels.at(1.dp))
    }

    @Test
    fun reducedTransparencyMakesTheEdgeTheScreensOwnBackground() {
        render(FetchGlassEdge.Top, reducedTransparency = true)
        val pixels = page()
        assertColor(LightFetchColors.background, pixels.at(1.dp))
        assertColor(LightFetchColors.background, pixels.at(EDGE_HEIGHT - 1.dp))
    }

    private fun render(
        edge: FetchGlassEdge,
        reducedTransparency: Boolean,
    ) {
        compose.setContent {
            FetchTheme(darkTheme = false, reducedMotion = false, reducedTransparency = reducedTransparency) {
                CompositionLocalProvider(
                    LocalFetchGlassState provides rememberHazeState(),
                    LocalFetchGlassBlurEnabled provides false,
                ) {
                    Box(Modifier.size(WIDTH, EDGE_HEIGHT).background(Color.Black).testTag(PAGE)) {
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(EDGE_HEIGHT)
                                .fetchGlassEdge(FetchTheme.glass, edge),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun page(): PixelMap =
        compose
            .onNodeWithTag(PAGE)
            .captureToImage()
            .toPixelMap()

    private fun PixelMap.at(y: Dp): Color =
        with(compose.density) { this@at[(WIDTH / 2).toPx().toInt(), y.toPx().toInt()] }

    private fun assertColor(
        expected: Color,
        actual: Color,
    ) {
        assertTrue("expected ${expected.hex()}, drew ${actual.hex()}", expected.distanceTo(actual) <= 4)
    }

    private fun Color.channels() = listOf(red, green, blue).map { (it * 255).toInt() }

    private fun Color.distanceTo(other: Color) = channels().zip(other.channels()).maxOf { (a, b) -> abs(a - b) }

    private fun Color.luminanceSum() = red + green + blue

    private fun Color.hex() = channels().joinToString("", "#") { "%02X".format(it) }

    private companion object {
        const val PAGE = "page"
        val WIDTH = 120.dp
        val EDGE_HEIGHT = 100.dp
    }
}
