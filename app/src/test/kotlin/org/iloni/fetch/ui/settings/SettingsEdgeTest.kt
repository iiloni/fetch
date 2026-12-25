package org.iloni.fetch.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.design.BlackFetchColors
import org.iloni.fetch.core.design.DarkFetchColors
import org.iloni.fetch.core.design.FetchColors
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LightFetchColors
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.tier.LayoutTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The feathered glass at the top and bottom of a wide Settings, which runs across the column of
 * pages and the open page alike. Drawn without a live blur, so its colors are exact.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w900dp-h480dp")
class SettingsEdgeTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var backs = 0

    @Test
    fun bothEdgesSpanTheWholeScreenOnceThePageScrolls() {
        show()
        val atTop = screen()
        assertAcross(LightFetchColors.background, atTop, atTop.top())
        assertAcross(LightFetchColors.edge(), atTop, atTop.bottom())

        scroll()
        val scrolled = screen()
        assertAcross(LightFetchColors.edge(), scrolled, scrolled.top())
        assertAcross(LightFetchColors.edge(), scrolled, scrolled.bottom())
    }

    @Test
    fun theyDoInDark() {
        show(DarkFetchColors)
        assertBothEdges(DarkFetchColors)
    }

    @Test
    fun theyDoInPureBlack() {
        show(BlackFetchColors)
        assertBothEdges(BlackFetchColors)
    }

    @Test
    fun theyDoFromRightToLeft() {
        show(direction = LayoutDirection.Rtl)
        assertBothEdges(LightFetchColors)
    }

    @Test
    fun theBackPillStaysAboveTheGlassAndTakesTaps() {
        show()
        val before = compose.onNodeWithTag(SETTINGS_BACK_TAG).captureToImage().toPixelMap()
        scroll()
        val after = compose.onNodeWithTag(SETTINGS_BACK_TAG).captureToImage().toPixelMap()
        // The arrow and the name are as dark as they were, not veiled by the edge.
        assertEquals(before.darkest(), after.darkest(), 0.02f)

        compose.onNodeWithTag(SETTINGS_BACK_TAG).performClick()
        compose.runOnIdle { assertEquals(1, backs) }
    }

    @Test
    fun aBackGestureDrawsThePageTowardItsOwnMiddleNotTheScreens() {
        var progress by mutableFloatStateOf(0f)
        show(pageBack = { progress })
        val before = compose.onNodeWithTag(SETTINGS_LIST_TAG).fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { progress = 1f }
        val after = compose.onNodeWithTag(SETTINGS_LIST_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("$after is no narrower than $before", after.width < before.width)
        assertEquals(before.center.x, after.center.x, 1f)
    }

    private fun show(
        colors: FetchColors = LightFetchColors,
        direction: LayoutDirection = LayoutDirection.Ltr,
        pageBack: () -> Float = { 0f },
    ) {
        compose.setContent {
            FetchTheme(
                darkTheme = colors != LightFetchColors,
                pureBlack = colors == BlackFetchColors,
                reducedMotion = false,
                reducedTransparency = false,
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    SettingsScreen(
                        page = SettingsPage.Sites,
                        onPageChange = {},
                        settings = BrowserSettings(preferLiveBlur = false),
                        adBlocker = AdBlockerStatus.NotInstalled,
                        about = AboutInfo("0.1.0", 1, ReleaseChannel.Dev, EngineInfo("GeckoView", "146.0")),
                        actions =
                            SettingsActions(
                                {},
                                {},
                                {},
                                {},
                                {},
                                { _, _ -> },
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                                {},
                            ),
                        onBack = { backs++ },
                        tier = LayoutTier.Expanded,
                        pageBack = pageBack,
                        // Longer than the screen, however tall that is.
                        sitesContent = { Spacer(Modifier.height(2_000.dp)) },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    /** Partway, so there is more of the page both above and below. */
    private fun scroll() {
        compose.onNodeWithTag(SETTINGS_LIST_TAG).performTouchInput {
            swipe(center, center.copy(y = center.y - 100.dp.toPx()), durationMillis = 1_000)
        }
        compose.waitForIdle()
    }

    private fun assertBothEdges(colors: FetchColors) {
        scroll()
        val pixels = screen()
        assertAcross(colors.edge(), pixels, pixels.top())
        assertAcross(colors.edge(), pixels, pixels.bottom())
    }

    /** [expected] at both sides of the screen and on both sides of where the column ends. */
    private fun assertAcross(
        expected: Color,
        pixels: PixelMap,
        y: Int,
    ) {
        val fromStart = listOf(MARGIN, COLUMN - MARGIN, COLUMN + MARGIN)
        for (x in fromStart + fromStart.map { WIDTH - it }) {
            val drawn = pixels[x.px(), y]
            assertTrue("at $x, $y: expected $expected, drew $drawn", expected.distanceTo(drawn) <= TOLERANCE)
        }
    }

    private fun screen(): PixelMap = compose.onNodeWithTag(SETTINGS_TAG).captureToImage().toPixelMap()

    private fun PixelMap.top() = MARGIN.px()

    private fun PixelMap.bottom() = height - 1 - MARGIN.px()

    private fun Dp.px(): Int = with(compose.density) { roundToPx() }

    private fun FetchColors.edge() = glassFallbackTint.compositeOver(background)

    private fun PixelMap.darkest(): Float =
        (0 until width).minOf { x -> (0 until height).minOf { y -> this[x, y].run { red + green + blue } } }

    private fun Color.distanceTo(other: Color) =
        maxOf(abs(red - other.red), abs(green - other.green), abs(blue - other.blue))

    private companion object {
        val WIDTH = 900.dp
        val COLUMN = 280.dp
        val MARGIN = 2.dp
        const val TOLERANCE = 0.02f
    }
}
