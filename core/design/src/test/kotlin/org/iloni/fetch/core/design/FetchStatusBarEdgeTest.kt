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
    fun liveBlurFadesThinGlassDownFromTheStatusBar() {
        render(darkTheme = false, blurEnabled = true)
        val colors = LightFetchColors
        // A blurred flat page is the page itself, so the status bar shows the thin tint over it
        // (or, where Haze cannot blur, the equally legible fallback tint).
        val expected = listOf(colors.glassTint, colors.glassFallbackTint).map { it.compositeOver(PAGE_COLOR) }
        val statusBar = page().at(STATUS_BAR / 2)
        assertTrue("the status bar drew ${statusBar.hex()}", expected.any { it.distanceTo(statusBar) <= 6 })
        assertFadesToThePage()
    }

    @Test
    fun withoutLiveBlurTheStatusBarGetsTheCrispFallbackTint() {
        render(darkTheme = false, blurEnabled = false)
        assertColor(LightFetchColors.glassFallbackTint.compositeOver(PAGE_COLOR), page().at(STATUS_BAR / 2))
        assertFadesToThePage()
    }

    @Test
    fun reducedTransparencyMakesTheStatusBarSolid() {
        render(darkTheme = true, blurEnabled = true, reducedTransparency = true)
        assertColor(DarkFetchColors.surfaceElevated, page().at(STATUS_BAR / 2))
        assertFadesToThePage()
    }

    @Test
    fun theEdgeIsAsTallAsTheStatusBarAndItsFeather() {
        render(darkTheme = false, blurEnabled = false)
        compose.onNodeWithTag(EDGE).assertHeightIsEqualTo(EDGE_HEIGHT)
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

    /** Below the status bar the edge eases out, and the page is untouched under the feather's end. */
    private fun assertFadesToThePage() {
        val pixels = page()
        val fade = listOf(1f, 1.125f, 1.25f, 1.375f).map { pixels.at(STATUS_BAR * it) }
        fade.zipWithNext().forEach { (above, below) ->
            assertTrue(
                "the fade went from ${above.hex()} to ${below.hex()}",
                above.distanceTo(PAGE_COLOR) >= below.distanceTo(PAGE_COLOR),
            )
        }
        assertTrue(
            "the feather's end drew ${pixels.at(EDGE_HEIGHT - 1.dp).hex()}",
            pixels.at(EDGE_HEIGHT - 1.dp).distanceTo(PAGE_COLOR) <= 3,
        )
        assertColor(PAGE_COLOR, pixels.at(EDGE_HEIGHT + 4.dp))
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

        // The status bar and a feather half as tall below it.
        val EDGE_HEIGHT = STATUS_BAR * 1.5f

        // A page that every edge fill shows against, light or dark.
        val PAGE_COLOR = Color.Black
    }
}
