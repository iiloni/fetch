package org.iloni.fetch.core.design

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.VectorConverter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FetchMotionTest {
    private val motion = FetchMotion()
    private val reduced = FetchMotion(reducedMotion = true)

    private fun FetchMotion.springs() =
        mapOf(
            "bar" to bar,
            "sheet" to sheet,
            "quick" to quick,
            "pane" to pane,
            "menu" to menu,
        )

    @Test
    fun expressiveSpringsOvershootAndContainedOnesDoNot() {
        assertTrue("the bar morph has a little life", motion.bar.peak() > 1.001f)
        assertTrue("menus land with a light bounce", motion.menu.peak() in 1.03f..1.1f)
        assertEquals("panes never leave their edge", 1f, motion.pane.peak(), 0.0005f)
        assertEquals("quick changes land without a bounce", 1f, motion.quick.peak(), 0.0005f)
    }

    @Test
    fun reducedMotionRemovesEveryOvershoot() {
        for ((name, spring) in reduced.springs()) {
            assertTrue("$name peaks at ${spring.peak()} with reduced motion", spring.peak() <= 1.0005f)
        }
    }

    @Test
    fun reducedMotionKeepsTheSpeed() {
        assertEquals(motion.bar.stiffness, reduced.bar.stiffness)
        assertEquals(motion.sheet.stiffness, reduced.sheet.stiffness)
        assertEquals(motion.menu.stiffness, reduced.menu.stiffness)
        assertEquals(motion.quick, reduced.quick)
        assertEquals(motion.pane, reduced.pane)
    }

    @Test
    fun specsCarryTheirSpring() {
        val specs =
            mapOf<String, Pair<FiniteAnimationSpec<Float>, FetchSpring>>(
                "bar" to (motion.bar<Float>() to motion.bar),
                "sheet" to (motion.sheet<Float>() to motion.sheet),
                "quick" to (motion.quick<Float>() to motion.quick),
                "pane" to (motion.pane<Float>() to motion.pane),
                "menu" to (motion.menu<Float>() to motion.menu),
            )
        for ((name, pair) in specs) {
            val (spec, spring) = pair
            spec as SpringSpec<Float>
            assertEquals("$name damping", spring.dampingRatio, spec.dampingRatio)
            assertEquals("$name stiffness", spring.stiffness, spec.stiffness)
        }
    }

    @Test
    fun emphasizedEaseStartsGentlyAndLandsSoftly() {
        val ease = FetchMotion.EmphasizedEasing
        assertEquals(0f, ease.transform(0f), 0.0001f)
        assertEquals(1f, ease.transform(1f), 0.0001f)
        assertTrue("gentle start", ease.transform(0.1f) < 0.3f)
        assertTrue("long soft landing", ease.transform(0.5f) > 0.85f)
        var last = 0f
        for (step in 1..100) {
            val value = ease.transform(step / 100f)
            assertTrue("never overshoots or reverses", value >= last && value <= 1.0001f)
            last = value
        }
        val spec = motion.emphasized<Float>() as TweenSpec<Float>
        assertEquals(FetchMotion.EMPHASIZED_DURATION_MILLIS, spec.durationMillis)
        assertSame(FetchMotion.EmphasizedEasing, spec.easing)
    }

    @Test
    fun zoomFollowsThroughToItsLastFrames() {
        val ease = FetchMotion.ZoomEasing
        assertEquals(0f, ease.transform(0f), 0.0001f)
        assertEquals(1f, ease.transform(1f), 0.0001f)
        assertTrue("eases out of the start", ease.transform(0.1f) < 0.05f)
        assertTrue("not front-loaded", ease.transform(0.5f) < 0.7f)
        assertTrue("still moving in its last tenth", 1f - ease.transform(0.9f) > 0.008f)
        var last = 0f
        for (step in 1..100) {
            val value = ease.transform(step / 100f)
            assertTrue("never overshoots or reverses", value >= last && value <= 1.0001f)
            last = value
        }
        val spec = motion.zoom<Float>() as TweenSpec<Float>
        assertEquals(FetchMotion.ZOOM_DURATION_MILLIS, spec.durationMillis)
        assertSame(FetchMotion.ZoomEasing, spec.easing)
        val half = motion.zoom<Float>(distance = 0.5f) as TweenSpec<Float>
        assertEquals(FetchMotion.ZOOM_DURATION_MILLIS / 2, half.durationMillis)
    }

    @Test
    fun fractionSpringsLandWithinAboutAPixelAcrossALargeScreen() {
        // The pill's bias or the nav pill's flight, carrying something across a tablet.
        val travelPx = 2_000f

        // What is left when the spring is declared finished: the last frame jumps it at once.
        fun lastFrameJumpPx(spec: FiniteAnimationSpec<Float>): Float {
            val animation = TargetBasedAnimation(spec, Float.VectorConverter, 0f, 1f)
            val atEnd = animation.getValueFromNanos(animation.durationNanos - 1)
            return abs(1f - atEnd) * travelPx
        }
        for (spring in listOf(motion.bar, motion.sheet, motion.quick, motion.pane, motion.menu)) {
            val fine = spring.spec(FetchMotion.FRACTION_THRESHOLD) as SpringSpec<Float>
            assertEquals(FetchMotion.FRACTION_THRESHOLD, fine.visibilityThreshold)
            val jump = lastFrameJumpPx(fine)
            assertTrue("$spring ends with a $jump px jump", jump < 1.5f)
        }
        assertTrue(
            "Compose's default threshold leaves a visible jump on a fraction",
            lastFrameJumpPx(motion.bar<Float>()) > 5f,
        )
        val bar = motion.bar<Float>(FetchMotion.FRACTION_THRESHOLD) as SpringSpec<Float>
        assertEquals(FetchMotion.FRACTION_THRESHOLD, bar.visibilityThreshold)
    }

    /** The furthest a 0 to 1 animation on this spring travels. */
    private fun FetchSpring.peak(): Float {
        val animation = TargetBasedAnimation(spec<Float>(), Float.VectorConverter, 0f, 1f)
        val end = animation.durationNanos
        return (0..400).maxOf { animation.getValueFromNanos(end * it / 400) }
    }
}
