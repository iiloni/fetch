package org.iloni.fetch.core.design

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** Rendered through the hardware pipeline, as on a device: see `FetchGlassMorphTest`. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FetchPopoverTest {
    @get:Rule
    val compose = createComposeRule()

    private var open by mutableStateOf(false)
    private var back by mutableFloatStateOf(0f)
    private lateinit var popover: FetchPopover
    private lateinit var host: View

    @Before
    fun renderInHardware() {
        System.setProperty(RENDER_MODE, "hardware")
    }

    @After
    fun restoreRenderMode() {
        System.clearProperty(RENDER_MODE)
    }

    private fun show(
        startsOpen: Boolean = false,
        reducedMotion: Boolean = false,
        origin: TransformOrigin = TransformOrigin(1f, 1f),
    ) {
        open = startsOpen
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FetchTheme(darkTheme = false, reducedMotion = reducedMotion) {
                host = LocalView.current
                popover = rememberFetchPopover(open, back = { back })
                Box(Modifier.size(PAGE).background(Color.White).testTag(PAGE_TAG)) {
                    if (popover.isPresent) {
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .fetchPopover(popover) { origin }
                                .size(SURFACE)
                                .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.sheet)
                                .testTag(SURFACE_TAG),
                        )
                    }
                }
            }
        }
        frame()
    }

    /** Draws one frame, then lets what it posted run, which with the clock stopped nothing else does. */
    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun turn(to: Boolean) {
        compose.runOnIdle { open = to }
        compose.waitForIdle()
        frame()
    }

    /** What the popover does on each frame until it is at rest. */
    private fun frames(): List<Look> =
        buildList {
            repeat(FRAMES) {
                add(Look(popover.scale, popover.drop, popover.alpha, popover.isPresent))
                frame()
            }
        }

    private data class Look(
        val scale: Float,
        val drop: Float,
        val alpha: Float,
        val present: Boolean,
    )

    @Test
    fun itSpringsInWithALightBounce() {
        show()
        assertFalse(popover.isPresent)
        turn(to = true)
        val looks = frames()

        assertEquals(FetchMotion.MENU_SCALE, looks.first().scale, 0.01f)
        assertEquals(0f, looks.first().alpha, 0.01f)
        val peak = looks.maxOf { it.scale }
        assertTrue("bounces, lightly: $peak", peak > 1.002f && peak < 1.02f)
        assertTrue("there within a fifth of a second", looks[12].scale > 0.99f && looks[12].alpha > 0.95f)
        assertEquals(Look(1f, 0f, 1f, true), looks.last())
    }

    @Test
    fun itLeavesQuicklyWithoutABounceAndIsGone() {
        show()
        turn(to = true)
        frames()
        turn(to = false)
        assertFalse("dismissed at once", popover.isOpen)
        assertTrue("still on its way out", popover.isPresent)
        val looks = frames()

        looks.zipWithNext { a, b -> assertTrue("never turns back", b.scale <= a.scale && b.alpha <= a.alpha) }
        assertTrue("gone within a third of a second", !looks[20].present)
        compose.onNodeWithTag(SURFACE_TAG).assertDoesNotExist()
    }

    @Test
    fun itTurnsBackFromWhereItIs() {
        show()
        turn(to = true)
        frames()
        turn(to = false)
        repeat(3) { frame() }
        val leaving = popover.alpha
        assertTrue(leaving in 0.05f..0.95f)

        turn(to = true)
        assertEquals("no jump", leaving, popover.alpha, 0.3f)
        assertEquals(Look(1f, 0f, 1f, true), frames().last())
    }

    @Test
    fun withReducedMotionItOnlyFades() {
        show(reducedMotion = true)
        turn(to = true)
        val opening = frames()
        turn(to = false)
        val closing = frames()

        assertTrue((opening + closing).all { it.scale == 1f && it.drop == 0f })
        assertTrue("fades in", opening.any { it.alpha in 0.1f..0.9f })
        assertTrue("fades out", closing.any { it.present && it.alpha in 0.1f..0.9f })
        assertFalse(popover.isPresent)
    }

    @Test
    fun aBackGestureTakesItTowardItsAnchorAndItLeavesFromThere() {
        show(startsOpen = true)
        val gesture =
            listOf(0f, 0.3f, 0.6f, 1f).map {
                back = it
                frame()
                Look(popover.scale, popover.drop, popover.alpha, popover.isPresent)
            }
        gesture.zipWithNext { a, b -> assertTrue(b.scale < a.scale && b.drop > a.drop) }
        assertEquals("where it came from", FetchMotion.MENU_SCALE, gesture.last().scale, 0.001f)
        assertTrue("the page never shows through it", gesture.all { it.alpha == 1f })

        turn(to = false)
        val looks = gesture.takeLast(1) + frames()
        looks.zipWithNext { a, b -> assertTrue("never turns back", b.scale <= a.scale && b.alpha <= a.alpha) }
        assertFalse(popover.isPresent)
    }

    @Test
    fun withReducedMotionABackGestureOnlyFadesIt() {
        show(startsOpen = true, reducedMotion = true)
        back = 0.8f
        frame()
        assertEquals(1f, popover.scale, 0f)
        assertEquals(0f, popover.drop, 0f)
        assertTrue(popover.alpha in 0.5f..0.95f)
    }

    @Test
    fun oneRestoredOpenIsSimplyThere() {
        show(startsOpen = true)
        assertTrue(frames().all { it == Look(1f, 0f, 1f, true) })
    }

    @Test
    fun itGrowsOutOfItsOriginAndKeepsItsPlaceAtRest() {
        show(origin = TransformOrigin(0.8f, 1f))
        turn(to = true)
        frame()
        val growing = surface()
        frames()
        val rest = surface()

        val inset = with(compose.density) { ((PAGE - SURFACE) / 2).toPx() }
        assertEquals(inset, rest.left, 1f)
        assertEquals(inset, rest.top, 1f)
        assertTrue(growing.width < rest.width)
        assertEquals(rest.left + rest.width * 0.8f, growing.left + growing.width * 0.8f, 0.5f)
        assertTrue("rises from below", growing.bottom > rest.bottom)
    }

    @Test
    fun itsShadowIsNeverCutOffWhileItFades() {
        show()
        turn(to = true)
        compose.runOnUiThread { host.invalidate() }
        var faded = 0
        repeat(FRAMES) {
            val alpha = popover.alpha
            val pixels = capture()
            if (alpha in 0.4f..0.95f) {
                faded++
                // Under the surface, whatever its scale and drop, where only the shadow reaches.
                val below = pixels.shadeBelow()
                assertTrue("no shadow at alpha $alpha: $below", below > MIN_SHADE)
            }
            frame()
        }
        assertTrue("saw it fading", faded > 0)
        assertTrue("the shadow shows at rest", capture().shadeBelow() > MIN_SHADE)
    }

    private fun surface(): Rect = compose.onNodeWithTag(SURFACE_TAG).fetchSemanticsNode().boundsInRoot

    private fun capture(): PixelMap =
        compose
            .onNodeWithTag(PAGE_TAG)
            .captureToImage()
            .toPixelMap()

    /** How much darker than the white page it is just under the surface. */
    private fun PixelMap.shadeBelow(): Float =
        with(compose.density) {
            val y = ((PAGE + SURFACE) / 2 + 12.dp).toPx().toInt()
            1f - this@shadeBelow[(PAGE / 2).toPx().toInt(), y].green
        }

    private companion object {
        const val RENDER_MODE = "robolectric.pixelCopyRenderMode"
        const val PAGE_TAG = "page"
        const val SURFACE_TAG = "surface"
        const val FRAMES = 60
        const val MIN_SHADE = 0.01f
        val PAGE = 300.dp
        val SURFACE = 140.dp
    }
}
