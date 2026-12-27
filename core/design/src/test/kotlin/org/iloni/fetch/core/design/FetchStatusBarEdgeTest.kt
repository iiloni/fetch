package org.iloni.fetch.core.design

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import org.iloni.fetch.core.design.FetchStatusBarEdgeDefaults.Feather
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The status bar over a page continues the page's top edge, blurred to color alone,
 * frame by frame, and feathers out over the top of the page.
 *
 * The page has flat colors at its top left and right, and text-like stripes between them.
 * Rendered through Android's hardware pipeline, which applies the blur's `RenderEffect` and keeps
 * recordings between frames as a device does (see `FetchGlassMorphTest`).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FetchStatusBarEdgeTest {
    @get:Rule
    val compose = createComposeRule()

    private var visible by mutableStateOf(true)
    private var left by mutableStateOf(LEFT)
    private var pageColor by mutableStateOf<Color?>(null)
    private var backgroundColor by mutableStateOf<Color?>(null)
    private var covered by mutableFloatStateOf(1f)
    private var feather by mutableFloatStateOf(1f)
    private var pageClicks = 0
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
    fun theStatusBarContinuesThePagesTopEdgeInItsOwnColors() {
        // The dark theme's: a tint of it would show over the page.
        render(darkTheme = true, blurEnabled = true)
        val pixels = screen()
        for (y in listOf(1.dp, STATUS_BAR / 2, STATUS_BAR - 1.dp, STATUS_BAR + Feather / 2)) {
            assertColor(LEFT, pixels.at(LEFT_X, y))
            assertColor(RIGHT, pixels.at(RIGHT_X, y))
        }
    }

    @Test
    fun textAlongThePagesTopEdgeBlursAwayRatherThanStreaking() {
        render(darkTheme = true, blurEnabled = true)
        val pixels = screen()
        for (y in listOf(STATUS_BAR / 2, STATUS_BAR - 1.dp)) {
            val row = (STRIPES_FROM.value.toInt() + 8..STRIPES_TO.value.toInt() - 8).map { x -> pixels.at(x.dp, y) }
            val spread = row.maxOf { it.luminance255() } - row.minOf { it.luminance255() }
            assertTrue(
                "the stripes show through the status bar ${STATUS_BAR - y} above the page: $spread",
                spread <= MAX_SPREAD,
            )
        }
    }

    @Test
    fun thePagesBackgroundVeilsWhateverStandsAtItsTop() {
        backgroundColor = HEADER
        render(darkTheme = true, blurEnabled = true)
        val pixels = screen()
        val veil = HEADER.copy(alpha = FetchStatusBarEdgeDefaults.VEIL)
        for (y in listOf(1.dp, STATUS_BAR / 2, STATUS_BAR - 1.dp)) {
            assertColor(veil.compositeOver(LEFT), pixels.at(LEFT_X, y))
            assertColor(veil.compositeOver(RIGHT), pixels.at(RIGHT_X, y))
        }
        assertColor(LEFT, pixels.at(LEFT_X, STATUS_BAR + Feather + 1.dp))

        // A page whose background is not known has none.
        compose.runOnIdle { backgroundColor = null }
        compose.waitForIdle()
        assertColor(LEFT, screen().at(LEFT_X, STATUS_BAR / 2))
    }

    @Test
    fun theStatusBarFollowsThePageFrameByFrame() {
        render(darkTheme = false, blurEnabled = true)
        assertColor(LEFT, screen().at(LEFT_X, STATUS_BAR / 2))

        compose.mainClock.autoAdvance = false
        compose.runOnIdle { left = RIGHT }
        compose.mainClock.advanceTimeByFrame()
        assertColor(RIGHT, screen().at(LEFT_X, STATUS_BAR / 2))
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun withoutALiveBlurTheStatusBarIsTheColorAtThePagesTopFeatheredOut() {
        backgroundColor = HEADER
        render(darkTheme = true, blurEnabled = false)
        compose.onNodeWithTag(EDGE).assertHeightIsEqualTo(STATUS_BAR + Feather)
        val pixels = screen()
        val flat = HEADER.copy(alpha = DarkFetchColors.glassFallbackTint.alpha)
        for (x in listOf(LEFT_X, MIDDLE_X, RIGHT_X)) {
            assertColor(flat.compositeOver(BEHIND), pixels.at(x, STATUS_BAR / 2))
        }
        val under = flat.compositeOver(LEFT)
        val feather =
            listOf(1.dp, Feather / 4, Feather / 2, Feather * 3 / 4, Feather - 1.dp).map {
                pixels.at(LEFT_X, STATUS_BAR + it)
            }
        assertTrue(
            "the feather starts as the status bar: ${feather.first().hex()}",
            feather.first().distanceTo(under) <= 12,
        )
        assertTrue(
            "the feather fades from the status bar to the page: ${feather.joinToString { it.hex() }}",
            feather.zipWithNext().all { (above, below) -> below.distanceTo(LEFT) <= above.distanceTo(LEFT) },
        )
        val middle = feather[2]
        assertTrue(
            "half way it is neither: ${middle.hex()}",
            middle.distanceTo(under) > 3 && middle.distanceTo(LEFT) > 3,
        )
        assertColor(LEFT, pixels.at(LEFT_X, STATUS_BAR + Feather + 1.dp))
    }

    /** Something in front of the status bar may bring an edge of its own, down to where this one is. */
    @Test
    fun theFeatherCanDrawBackToTheStatusBarWhichStaysFilled() {
        backgroundColor = HEADER
        render(darkTheme = true, blurEnabled = true)
        val status = screen().at(LEFT_X, STATUS_BAR - 1.dp)
        compose.runOnIdle { feather = 0.5f }
        compose.waitForIdle()
        assertTrue(screen().at(LEFT_X, STATUS_BAR + 1.dp).distanceTo(LEFT) > 12)
        assertColor(LEFT, screen().at(LEFT_X, STATUS_BAR + Feather / 2 + 1.dp))
        compose.runOnIdle { feather = 0f }
        compose.waitForIdle()
        assertColor(LEFT, screen().at(LEFT_X, STATUS_BAR + 1.dp))
        assertColor(status, screen().at(LEFT_X, STATUS_BAR - 1.dp))
    }

    @Test
    fun withoutALiveBlurOrAKnownColorTheStatusBarIsTheThemesFlatGlass() {
        render(darkTheme = false, blurEnabled = false)
        val glass = LightFetchColors.glassFallbackTint.compositeOver(BEHIND)
        for (x in listOf(LEFT_X, MIDDLE_X, RIGHT_X)) assertColor(glass, screen().at(x, STATUS_BAR / 2))
    }

    @Test
    fun withReducedTransparencyTheStatusBarIsSolidWithACrispEdge() {
        render(darkTheme = true, blurEnabled = true, reducedTransparency = true)
        compose.onNodeWithTag(EDGE).assertHeightIsEqualTo(STATUS_BAR)
        val pixels = screen()
        for (x in listOf(LEFT_X, MIDDLE_X, RIGHT_X)) {
            assertColor(DarkFetchColors.surfaceElevated, pixels.at(x, 1.dp))
            assertColor(DarkFetchColors.surfaceElevated, pixels.at(x, STATUS_BAR - 1.dp))
        }
        assertColor(LEFT, pixels.at(LEFT_X, STATUS_BAR + 1.dp))

        compose.runOnIdle { backgroundColor = HEADER }
        compose.waitForIdle()
        assertColor(HEADER, screen().at(MIDDLE_X, STATUS_BAR / 2))
    }

    @Test
    fun nothingDrawsWithoutAStatusBar() {
        render(darkTheme = false, blurEnabled = true, statusBar = 0.dp)
        compose.onNodeWithTag(EDGE).assertHeightIsEqualTo(0.dp)
        assertColor(LEFT, screen().at(LEFT_X, 1.dp))
    }

    @Test
    fun aHiddenEdgeFadesAwayAndLeavesThePageAlone() {
        render(darkTheme = false, blurEnabled = true)
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
        compose.onNodeWithTag(EDGE).assertDoesNotExist()
        assertColor(BEHIND, screen().at(LEFT_X, STATUS_BAR / 2))
        assertColor(LEFT, screen().at(LEFT_X, STATUS_BAR + 1.dp))

        compose.runOnIdle { visible = true }
        compose.waitForIdle()
        assertColor(LEFT, screen().at(LEFT_X, STATUS_BAR / 2))
    }

    @Test
    fun touchesPassThroughToThePage() {
        render(darkTheme = false, blurEnabled = true)
        compose.onNodeWithTag(EDGE).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        // Under the feather, the page's top is the page's to tap.
        compose.onNodeWithTag(SCREEN).performTouchInput { click(Offset(centerX, (STATUS_BAR + Feather / 2).toPx())) }
        compose.runOnIdle { assertEquals(1, pageClicks) }
    }

    // At the very top of the page

    @Test
    fun atTheVeryTopThePagesColorFillsTheStatusBarFlat() {
        pageColor = HEADER
        covered = 0f
        render(darkTheme = false, blurEnabled = true)
        val pixels = screen()
        for (x in listOf(LEFT_X, MIDDLE_X, RIGHT_X)) {
            assertColor(HEADER, pixels.at(x, 1.dp))
            assertColor(HEADER, pixels.at(x, STATUS_BAR - 1.dp))
        }
        // No glass, so no feather: the page's top is untouched.
        assertColor(LEFT, pixels.at(LEFT_X, STATUS_BAR + 1.dp))
        assertColor(RIGHT, pixels.at(RIGHT_X, STATUS_BAR + 1.dp))
    }

    @Test
    fun asThePageScrollsUnderTheStatusBarTheGlassFollowsIt() {
        pageColor = HEADER
        covered = 0f
        render(darkTheme = false, blurEnabled = true)
        val glass = LEFT

        compose.mainClock.autoAdvance = false
        compose.runOnIdle { covered = 0.5f }
        compose.mainClock.advanceTimeByFrame()
        val halfway = screen().at(LEFT_X, STATUS_BAR / 2)
        assertTrue("half covered: ${halfway.hex()}", halfway.distanceTo(HEADER) > 12 && halfway.distanceTo(glass) > 12)

        compose.runOnIdle { covered = 1f }
        compose.mainClock.advanceTimeByFrame()
        assertColor(glass, screen().at(LEFT_X, STATUS_BAR / 2))

        compose.runOnIdle { covered = 0f }
        compose.mainClock.advanceTimeByFrame()
        assertColor(HEADER, screen().at(LEFT_X, STATUS_BAR / 2))
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun untilThePagesColorIsKnownTheTopIsGlass() {
        covered = 0f
        render(darkTheme = false, blurEnabled = true)
        assertColor(LEFT, screen().at(LEFT_X, STATUS_BAR / 2))
    }

    @Test
    fun aColorThatBecomesKnownFadesIn() {
        covered = 0f
        render(darkTheme = false, blurEnabled = true)
        val glass = LEFT
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { pageColor = HEADER }
        // Robolectric only moves animations along between pictures, so take one every frame.
        val fade =
            List(FADE_FRAMES) {
                compose.mainClock.advanceTimeByFrame()
                screen().at(LEFT_X, STATUS_BAR / 2)
            }
        assertTrue(
            "the status bar went ${fade.joinToString { it.hex() }}",
            fade.any { it.distanceTo(HEADER) > 3 && it.distanceTo(glass) > 3 },
        )
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertColor(HEADER, screen().at(LEFT_X, STATUS_BAR / 2))
    }

    @Test
    fun aNewPageWhoseColorIsNotKnownYetFadesBackToGlass() {
        pageColor = HEADER
        covered = 0f
        render(darkTheme = false, blurEnabled = true)
        val glass = LEFT
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { pageColor = null }
        val fade =
            List(FADE_FRAMES) {
                compose.mainClock.advanceTimeByFrame()
                screen().at(LEFT_X, STATUS_BAR / 2)
            }
        assertTrue(
            "the status bar went ${fade.joinToString { it.hex() }}",
            fade.any { it.distanceTo(HEADER) > 3 && it.distanceTo(glass) > 3 },
        )
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertColor(glass, screen().at(LEFT_X, STATUS_BAR / 2))
    }

    @Test
    fun withReducedTransparencyThePagesColorStillFillsTheTop() {
        pageColor = HEADER
        covered = 0f
        render(darkTheme = true, blurEnabled = true, reducedTransparency = true)
        assertColor(HEADER, screen().at(LEFT_X, STATUS_BAR / 2))

        compose.runOnIdle { covered = 1f }
        compose.waitForIdle()
        assertColor(DarkFetchColors.surfaceElevated, screen().at(LEFT_X, STATUS_BAR / 2))
    }

    // Plumbing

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
                    val edge = rememberFetchPageEdge()
                    Box(Modifier.size(SCREEN_WIDTH, SCREEN_HEIGHT).background(BEHIND).testTag(SCREEN)) {
                        FetchTopSafeArea(
                            enabled = true,
                            modifier = Modifier.matchParentSize(),
                            edge = edge,
                            insets = WindowInsets(top = statusBar),
                        ) {
                            Page()
                        }
                        FetchStatusBarEdge(
                            visible = visible,
                            modifier = Modifier.align(Alignment.TopCenter).testTag(EDGE),
                            page = edge,
                            pageColor = pageColor,
                            backgroundColor = backgroundColor,
                            covered = { covered },
                            feather = { feather },
                            insets = WindowInsets(top = statusBar),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** Flat [left] and [RIGHT] along the top, text-like stripes between them, and a body below. */
    @Composable
    private fun Page() {
        Box(
            Modifier
                .fillMaxSize()
                .clickable { pageClicks++ }
                .drawBehind {
                    drawRect(BODY)
                    val band = TOP_BAND.toPx()
                    drawRect(left, size = Size(STRIPES_FROM.toPx(), band))
                    drawRect(
                        RIGHT,
                        topLeft = Offset(STRIPES_TO.toPx(), 0f),
                        size = Size(size.width - STRIPES_TO.toPx(), band),
                    )
                    val stripe = STRIPE.toPx()
                    var x = STRIPES_FROM.toPx()
                    var light = true
                    while (x < STRIPES_TO.toPx()) {
                        drawRect(if (light) Color.White else Color.Black, Offset(x, 0f), Size(stripe, band))
                        x += stripe
                        light = !light
                    }
                },
        )
    }

    private fun screen(): PixelMap {
        // After a class's first test, Robolectric can leave the host view's own recording empty,
        // and the picture shows only the window, until the view is invalidated.
        compose.runOnUiThread { host.invalidate() }
        return compose
            .onNodeWithTag(SCREEN)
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
        assertTrue("expected ${expected.hex()}, drew ${actual.hex()}", expected.distanceTo(actual) <= 4)
    }

    private fun Color.channels() = listOf(red, green, blue).map { (it * 255).toInt() }

    private fun Color.luminance255() = channels().sum() / 3

    private fun Color.distanceTo(other: Color) = channels().zip(other.channels()).maxOf { (a, b) -> abs(a - b) }

    private fun Color.hex() = channels().joinToString("", "#") { "%02X".format(it) }

    private companion object {
        const val RENDER_MODE = "robolectric.pixelCopyRenderMode"
        const val SCREEN = "screen"
        const val EDGE = "edge"
        val SCREEN_WIDTH = 240.dp
        val SCREEN_HEIGHT = 160.dp
        val STATUS_BAR = 24.dp

        // The page's top band, deep enough that the blur over the status bar sees only it.
        val TOP_BAND = 64.dp
        val STRIPES_FROM = 80.dp
        val STRIPES_TO = 160.dp
        val STRIPE = 2.dp
        val LEFT_X = 16.dp
        val MIDDLE_X = 120.dp
        val RIGHT_X = 224.dp

        val LEFT = Color(0xFFD03030)
        val RIGHT = Color(0xFF2050C0)
        val BODY = Color(0xFF20A040)

        // Behind the page, where the status bar is.
        val BEHIND = Color.Black

        // The page's own background along its top, unlike anything else here.
        val HEADER = Color(0xFF1F6FB2)
        const val FADE_FRAMES = 20

        /** Of the 255 between the black and white stripes: a shade no one can make out as a stripe. */
        const val MAX_SPREAD = 16
    }
}
