package org.iloni.fetch.core.design

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FetchTopSafeAreaTest {
    @get:Rule
    val compose = createComposeRule()

    private var enabled by mutableStateOf(true)
    private lateinit var host: View

    @Test
    fun thePageStartsBelowTheStatusBar() {
        render()
        compose.onNodeWithTag(CONTENT).assertTopPositionInRootIsEqualTo(STATUS_BAR)
        val pixels = page()
        assertColor(LEFT_EDGE, pixels.at(LEFT, STATUS_BAR + 1.dp))
        assertColor(RIGHT_EDGE, pixels.at(RIGHT, STATUS_BAR + 1.dp))
        assertColor(BODY, pixels.at(LEFT, STATUS_BAR + 12.dp))
    }

    @Test
    fun nothingOfThePageIsDrawnUnderTheStatusBar() {
        render()
        val pixels = page()
        for (y in listOf(1.dp, STATUS_BAR / 2, STATUS_BAR - 1.dp)) {
            assertColor(BEHIND, pixels.at(LEFT, y))
            assertColor(BEHIND, pixels.at(RIGHT, y))
        }
    }

    @Test
    fun fullscreenGivesThePageTheWholeArea() {
        render()
        compose.runOnIdle { enabled = false }
        compose.onNodeWithTag(CONTENT).assertTopPositionInRootIsEqualTo(0.dp)
        val pixels = page()
        assertColor(LEFT_EDGE, pixels.at(LEFT, 1.dp))
        assertColor(BODY, pixels.at(LEFT, STATUS_BAR / 2))

        compose.runOnIdle { enabled = true }
        compose.onNodeWithTag(CONTENT).assertTopPositionInRootIsEqualTo(STATUS_BAR)
    }

    @Test
    fun withoutAStatusBarThePageTakesTheWholeArea() {
        render(statusBar = 0.dp)
        compose.onNodeWithTag(CONTENT).assertTopPositionInRootIsEqualTo(0.dp)
        assertColor(LEFT_EDGE, page().at(LEFT, 1.dp))
    }

    @Test
    fun aSideNavigationBarOrCutoutKeepsThePageClearInLandscape() {
        render(sides = WindowInsets(left = CUTOUT, right = SIDE_BAR))
        compose
            .onNodeWithTag(CONTENT)
            .assertTopPositionInRootIsEqualTo(STATUS_BAR)
            .assertLeftPositionInRootIsEqualTo(CUTOUT)
            .assertWidthIsEqualTo(PAGE_WIDTH - CUTOUT - SIDE_BAR)
        val pixels = page()
        assertColor(BEHIND, pixels.at(CUTOUT / 2, STATUS_BAR + 12.dp))
        assertColor(BEHIND, pixels.at(PAGE_WIDTH - SIDE_BAR / 2, STATUS_BAR + 12.dp))
        assertColor(BODY, pixels.at(CUTOUT + 2.dp, STATUS_BAR + 12.dp))

        compose.runOnIdle { enabled = false }
        compose
            .onNodeWithTag(CONTENT)
            .assertLeftPositionInRootIsEqualTo(0.dp)
            .assertWidthIsEqualTo(PAGE_WIDTH)
    }

    private fun render(
        statusBar: Dp = STATUS_BAR,
        sides: WindowInsets = WindowInsets(0.dp),
    ) {
        compose.setContent {
            FetchTheme(darkTheme = false, reducedMotion = false) {
                host = LocalView.current
                Box(Modifier.size(PAGE_WIDTH, PAGE_HEIGHT).background(BEHIND).testTag(PAGE)) {
                    FetchTopSafeArea(
                        enabled = enabled,
                        modifier = Modifier.fillMaxSize(),
                        insets = WindowInsets(top = statusBar),
                        sides = sides,
                    ) {
                        Page()
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** A page whose top edge is two colors side by side over a third color for its body. */
    @Composable
    private fun Page() {
        Column(Modifier.fillMaxSize().testTag(CONTENT)) {
            Row(Modifier.fillMaxWidth().height(EDGE_ROW)) {
                Box(Modifier.weight(1f).fillMaxSize().background(LEFT_EDGE))
                Box(Modifier.weight(1f).fillMaxSize().background(RIGHT_EDGE))
            }
            Box(Modifier.fillMaxSize().background(BODY))
        }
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

    private fun Color.hex() = channels().joinToString("", "#") { "%02X".format(it) }

    private companion object {
        const val PAGE = "page"
        const val CONTENT = "content"
        val PAGE_WIDTH = 240.dp
        val PAGE_HEIGHT = 160.dp
        val STATUS_BAR = 24.dp
        val CUTOUT = 32.dp
        val SIDE_BAR = 48.dp

        // The page's top edge, which must start right below the status bar.
        val EDGE_ROW = 2.dp
        val LEFT = PAGE_WIDTH / 4
        val RIGHT = PAGE_WIDTH * 3 / 4

        // Test colors only: distinct from each other and from what is behind the page.
        val BEHIND = Color.White
        val LEFT_EDGE = Color.Red
        val RIGHT_EDGE = Color.Blue
        val BODY = Color.Green
    }
}
