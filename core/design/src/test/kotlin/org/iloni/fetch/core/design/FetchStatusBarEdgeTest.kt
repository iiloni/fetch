package org.iloni.fetch.core.design

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.chrisbanes.haze.rememberHazeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FetchStatusBarEdgeTest {
    @get:Rule
    val compose = createComposeRule()

    private var visible by mutableStateOf(true)
    private var pageClicks = 0
    private lateinit var host: View

    @Test
    fun liveBlurFrostsTheStatusBarAndFadesIntoThePage() {
        render(darkTheme = false, blurEnabled = true)
        val colors = LightFetchColors
        // A blurred flat page is the page itself, so the status bar shows the thin tint over it
        // (or, where Haze cannot blur, the equally legible fallback tint).
        val expected = listOf(colors.glassTint, colors.glassFallbackTint).map { it.compositeOver(PAGE_COLOR) }
        val pixels = page()
        for (y in listOf(1.dp, STATUS_BAR / 4, STATUS_BAR / 2 - 1.dp)) {
            val frost = pixels.at(y)
            assertTrue("the status bar drew ${frost.hex()} at $y", expected.any { it.distanceTo(frost) <= 6 })
        }
        // The lower half eases out, so the frost meets the page's top edge without a seam.
        val fade = listOf(0.5f, 0.625f, 0.75f, 0.875f).map { pixels.at(STATUS_BAR * it) }
        fade.zipWithNext().forEach { (above, below) ->
            assertTrue(
                "the fade went from ${above.hex()} to ${below.hex()}",
                above.distanceTo(PAGE_COLOR) >= below.distanceTo(PAGE_COLOR),
            )
        }
        val bottom = pixels.at(STATUS_BAR - 1.dp)
        assertTrue("the status bar's bottom drew ${bottom.hex()}", bottom.distanceTo(PAGE_COLOR) <= 3)
        assertColor(PAGE_COLOR, pixels.at(STATUS_BAR + 1.dp))
    }

    @Test
    fun withoutLiveBlurTheStatusBarIsFlatFallbackGlass() {
        render(darkTheme = false, blurEnabled = false)
        assertFlat(LightFetchColors.glassFallbackTint.compositeOver(PAGE_COLOR))
    }

    @Test
    fun reducedTransparencyMakesTheStatusBarSolid() {
        render(darkTheme = true, blurEnabled = true, reducedTransparency = true)
        assertFlat(DarkFetchColors.surfaceElevated)
    }

    @Test
    fun theEdgeCoversTheStatusBarAndNotThePage() {
        render(darkTheme = false, blurEnabled = false)
        compose.onNodeWithTag(EDGE).assertHeightIsEqualTo(STATUS_BAR)
    }

    @Test
    fun nothingDrawsWithoutAStatusBar() {
        render(darkTheme = false, blurEnabled = false, statusBar = 0.dp)
        compose.onNodeWithTag(EDGE).assertHeightIsEqualTo(0.dp)
        assertColor(PAGE_COLOR, page().at(1.dp))
    }

    @Test
    fun aHiddenEdgeFadesAwayAndLeavesThePageAlone() {
        render(darkTheme = false, blurEnabled = false)
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
        compose.onNodeWithTag(EDGE).assertDoesNotExist()
        assertColor(PAGE_COLOR, page().at(STATUS_BAR / 2))

        compose.runOnIdle { visible = true }
        compose.waitForIdle()
        assertColor(LightFetchColors.glassFallbackTint.compositeOver(PAGE_COLOR), page().at(STATUS_BAR / 2))
    }

    @Test
    fun touchesPassThroughToThePage() {
        render(darkTheme = false, blurEnabled = true)
        compose.onNodeWithTag(EDGE).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        compose.onNodeWithTag(PAGE).performTouchInput { click(Offset(centerX, (STATUS_BAR / 2).toPx())) }
        compose.runOnIdle { assertEquals(1, pageClicks) }
    }

    /** The whole status bar is [fill], and the page below it is untouched. */
    private fun assertFlat(fill: Color) {
        val pixels = page()
        assertColor(fill, pixels.at(1.dp))
        assertColor(fill, pixels.at(STATUS_BAR - 1.dp))
        assertColor(PAGE_COLOR, pixels.at(STATUS_BAR + 1.dp))
    }

    private fun render(
        darkTheme: Boolean,
        blurEnabled: Boolean,
        reducedTransparency: Boolean = false,
        statusBar: Dp = STATUS_BAR,
    ) {
        compose.setContent {
            FetchTheme(darkTheme = darkTheme, reducedMotion = false, reducedTransparency = reducedTransparency) {
                host = LocalView.current
                CompositionLocalProvider(
                    LocalFetchGlassState provides rememberHazeState(),
                    LocalFetchGlassBlurEnabled provides blurEnabled,
                ) {
                    Box(Modifier.size(PAGE_WIDTH, PAGE_HEIGHT).testTag(PAGE)) {
                        Box(
                            Modifier
                                .matchParentSize()
                                .fetchGlassSource(FetchTheme.glass)
                                .background(PAGE_COLOR)
                                .clickable { pageClicks++ },
                        )
                        FetchStatusBarEdge(
                            visible = visible,
                            modifier = Modifier.align(Alignment.TopCenter).testTag(EDGE),
                            insets = WindowInsets(top = statusBar),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun page(): PixelMap {
        // After a class's first test, Robolectric can leave the host view's own recording empty,
        // and the picture shows only the window, until the view is invalidated (as in
        // `FetchGlassMorphTest`).
        compose.runOnUiThread { host.invalidate() }
        return compose
            .onNodeWithTag(PAGE)
            .captureToImage()
            .toPixelMap()
    }

    private fun PixelMap.at(y: Dp): Color =
        with(compose.density) {
            this@at[(PAGE_WIDTH / 2).toPx().toInt(), y.toPx().toInt()]
        }

    private fun assertColor(
        expected: Color,
        actual: Color,
    ) {
        assertTrue("expected ${expected.hex()}, drew ${actual.hex()}", expected.distanceTo(actual) <= 3)
    }

    private fun Color.channels() = listOf(red, green, blue).map { (it * 255).toInt() }

    private fun Color.distanceTo(other: Color) = channels().zip(other.channels()).maxOf { (a, b) -> abs(a - b) }

    private fun Color.hex() = channels().joinToString("", "#") { "%02X".format(it) }

    private companion object {
        const val PAGE = "page"
        const val EDGE = "edge"
        val PAGE_WIDTH = 240.dp
        val PAGE_HEIGHT = 160.dp
        val STATUS_BAR = 24.dp

        // A page that every edge fill shows against, light or dark.
        val PAGE_COLOR = Color.Black
    }
}
