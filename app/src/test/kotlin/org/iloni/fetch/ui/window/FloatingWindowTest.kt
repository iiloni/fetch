package org.iloni.fetch.ui.window

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.iloni.fetch.core.design.FetchMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** A floating window's way in, under a finger and out, frame by frame. */
@RunWith(AndroidJUnit4::class)
class FloatingWindowTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var window: FloatingWindow
    private lateinit var scope: CoroutineScope
    private var back by mutableFloatStateOf(0f)
    private var isOpen by mutableStateOf(true)

    private fun show(
        origin: Rect? = LINK,
        reducedMotion: Boolean = false,
        startsOpen: Boolean = false,
    ) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            scope = rememberCoroutineScope()
            window =
                remember {
                    FloatingWindow(scope, { back }, startsOpen).also {
                        it.rest = REST
                        it.origin = origin
                        it.motion = FetchMotion(reducedMotion)
                    }
                }
            LaunchedEffect(isOpen) { if (isOpen) window.open() }
        }
    }

    private fun frames(count: Int = MANY): List<FloatingPose> =
        List(count) {
            compose.mainClock.advanceTimeByFrame()
            window.pose
        }

    /** Runs [block] and follows what it does to the window. */
    private fun during(block: suspend () -> Unit): List<FloatingPose> {
        val before = window.pose
        compose.runOnUiThread { scope.launch { block() } }
        return listOf(before) + frames()
    }

    private fun assertSmooth(poses: List<FloatingPose>) {
        val whole = poses.maxOf { it.bounds.width } - poses.minOf { it.bounds.width }
        poses.zipWithNext { a, b ->
            assertTrue("${a.bounds} then ${b.bounds}", abs(a.bounds.width - b.bounds.width) <= whole * 0.2f + 1f)
        }
    }

    @Test
    fun itGrowsOutOfTheLinkAndRests() {
        show()
        assertEquals(LINK, window.pose.bounds)
        assertEquals(0f, window.pose.alpha)
        assertEquals("nothing is dimmed yet", 0f, window.pose.presence)
        val poses = frames()
        assertSmooth(poses)
        assertTrue("solid while still small", poses.first { it.alpha == 1f }.bounds.width < REST.width / 2)
        assertEquals(REST, poses.last().bounds)
        assertEquals(1f, poses.last().presence)
        assertEquals(1f, poses.last().controlsAlpha)
        assertTrue(window.isAtRest)
    }

    @Test
    fun oneThatWasThereBeforeIsSimplyThere() {
        show(startsOpen = true)
        assertEquals(REST, window.pose.bounds)
        assertTrue(window.isAtRest)
    }

    @Test
    fun itLeavesForItsLinkFromWhereverAFingerHasIt() {
        show(startsOpen = true)
        window.grab(REST.bottomCenter)
        window.dragTo(Offset(200f, -300f))
        val held = window.pose
        assertTrue("a little smaller", held.bounds.width < REST.width)
        assertTrue("the page under it comes back", held.presence < 1f)
        assertEquals(DragAway.UpOrDown, window.release(Offset.Zero, DENSITY))
        assertEquals("it does not jump as it is let go", held, window.pose)

        val poses = during { window.leave() }
        assertEquals(held, poses.first())
        assertSmooth(poses)
        poses.zipWithNext { a, b -> assertTrue(b.bounds.width <= a.bounds.width + 1f && b.alpha <= a.alpha) }
        assertEquals(0f, poses.last().alpha)
        assertTrue("near its link by the time it fades", poses.first { it.alpha < 1f }.bounds.width < REST.width * 0.6f)
    }

    @Test
    fun aShortDragOrAFlickBackSpringsIntoPlace() {
        show(startsOpen = true)
        window.grab(REST.bottomCenter)
        window.dragTo(Offset(0f, 40f))
        assertNull(window.release(Offset.Zero, DENSITY))
        assertSmooth(frames())
        assertEquals(REST, window.pose.bounds)

        window.grab(REST.bottomCenter)
        window.dragTo(Offset(0f, 400f))
        assertNull("thrown back where it came from", window.release(Offset(0f, -5_000f), DENSITY))
        frames()
        assertEquals(REST, window.pose.bounds)
        assertTrue(window.isAtRest)
    }

    @Test
    fun caughtOnItsWayBackItGoesOnFromWhereItIs() {
        show(startsOpen = true)
        window.grab(REST.bottomCenter)
        window.dragTo(Offset(0f, 120f))
        assertNull(window.release(Offset.Zero, DENSITY))
        frames(3)
        val caught = window.pose.bounds
        assertTrue("$caught", caught.top > REST.top + 10f)
        window.grab(REST.bottomCenter)
        window.dragTo(Offset.Zero)
        assertEquals(caught, window.pose.bounds)
        window.dragTo(Offset(0f, 20f))
        assertTrue(window.pose.bounds.top > caught.top)
        assertNull(window.release(Offset.Zero, DENSITY))
        frames()
        assertEquals(REST, window.pose.bounds)
    }

    @Test
    fun aFlickOfAShortDragIsEnough() {
        show(startsOpen = true)
        window.grab(REST.bottomCenter)
        window.dragTo(Offset(0f, 40f))
        assertEquals(DragAway.UpOrDown, window.release(Offset(0f, 5_000f), DENSITY))
    }

    @Test
    fun whichWayItWentDecides() {
        show(startsOpen = true)
        val ways =
            listOf(
                Offset(0f, -300f) to DragAway.UpOrDown,
                Offset(0f, 300f) to DragAway.UpOrDown,
                Offset(-300f, 40f) to DragAway.Sideways,
                Offset(300f, -200f) to DragAway.Sideways,
                Offset(300f, 290f) to DragAway.UpOrDown,
            )
        for ((by, way) in ways) {
            window.grab(REST.bottomCenter)
            window.dragTo(by)
            assertEquals("$by", way, window.aim(DENSITY))
            assertEquals("$by", way, window.release(Offset.Zero, DENSITY))
            window.springBack()
            frames()
        }
        window.grab(REST.bottomCenter)
        window.dragTo(Offset(20f, 20f))
        assertNull(window.aim(DENSITY))
        assertEquals("a flick goes its own way", DragAway.Sideways, window.release(Offset(5_000f, 900f), DENSITY))
    }

    @Test
    fun itLeavesIntoSomethingThatStaysAndTheTwoTradePlaces() {
        show(startsOpen = true)
        window.grab(REST.bottomCenter)
        window.dragTo(Offset(0f, 300f))
        window.release(Offset(0f, 2_000f), DENSITY)
        val held = window.pose
        assertEquals(0f, window.handedOver)
        var pill = PILL
        compose.runOnUiThread { scope.launch { window.leave(into = { pill }) } }
        assertEquals(held, window.pose)
        val seen = List(MANY) { frames(1).single() to window.handedOver }
        assertSmooth(seen.map { it.first })
        seen.zipWithNext { (_, a), (_, b) -> assertTrue(b >= a) }
        assertTrue("one of them is always there", seen.all { (pose, share) -> maxOf(pose.alpha, share) > 0.6f })
        assertTrue(
            seen
                .first { it.second > 0f }
                .first.bounds.width < REST.width * 0.7f,
        )
        assertEquals(1f, seen.last().second)
        assertEquals(0f, seen.last().first.alpha)
        assertEquals(PILL, window.pose.bounds)
        pill = PILL.translate(0f, 40f)
        assertEquals("it goes where that goes", pill, window.pose.bounds)
    }

    @Test
    fun calledBackOnItsWayOutItOpensFromWhereItIs() {
        show(startsOpen = true)
        val leaving = scope.launch { window.leave(into = { PILL }) }
        frames(8)
        val caught = window.pose
        val share = window.handedOver
        assertTrue("$caught", caught.bounds.width < REST.width * 0.9f)
        leaving.cancel()
        compose.runOnUiThread { scope.launch { window.open() } }
        val poses = listOf(caught) + frames()
        assertSmooth(poses)
        assertTrue(share <= 1f && window.handedOver == 0f)
        assertEquals(REST, poses.last().bounds)
        assertEquals(1f, poses.last().alpha)
        assertTrue(window.isAtRest)
    }

    @Test
    fun withReducedMotionTheTwoOnlyFade() {
        show(reducedMotion = true, startsOpen = true)
        compose.runOnUiThread { scope.launch { window.leave(into = { PILL }) } }
        val seen = List(MANY) { frames(1).single() to window.handedOver }
        assertTrue(seen.all { it.first.bounds == REST })
        assertEquals(0f to 1f, seen.last().let { it.first.alpha to it.second })
    }

    @Test
    fun aTapThatNeverMovedItIsNoFlick() {
        show(startsOpen = true)
        window.grab(REST.bottomCenter)
        assertNull(window.release(Offset(0f, 5_000f), DENSITY))
    }

    @Test
    fun aBackGestureLeansItTowardItsLink() {
        show(startsOpen = true)
        back = 0.5f
        val half = window.pose.bounds
        back = 1f
        val whole = window.pose.bounds
        assertTrue(half.width < REST.width && whole.width < half.width)
        val away = (LINK.center - REST.center).getDistance()
        assertTrue((LINK.center - whole.center).getDistance() < away)
        assertEquals("still a page to look at", REST.width, whole.width, REST.width * 0.2f)
    }

    @Test
    fun itFillsThePagesPlaceSolidAndThenLetsItThrough() {
        show(startsOpen = true)
        val poses =
            during {
                window.fill(PAGE)
                window.finishFilling()
            }
        assertSmooth(poses)
        poses.zipWithNext { a, b -> assertTrue(b.bounds.width >= a.bounds.width) }
        assertTrue(poses.all { it.alpha == 1f })
        assertEquals(PAGE, poses.last().bounds)
        assertEquals(0f, poses.last().presence)
        assertEquals(1f, window.fillFraction)
        assertEquals(0f, during { window.fadeOut() }.last().alpha)
    }

    @Test
    fun filledInPlaceItStaysWhereItIs() {
        show(startsOpen = true)
        window.fill(null)
        val poses = during { window.finishFilling() }
        assertTrue(poses.all { it.bounds == REST })
        assertEquals("its corners stay round", 0f, window.fillFraction)
    }

    @Test
    fun withoutALinkToGoToItOnlyComesALittleCloser() {
        show(origin = null)
        val coming = frames()
        assertTrue(coming.all { it.bounds.width >= REST.width * 0.9f })
        assertEquals(REST, coming.last().bounds)
        val leaving = during { window.leave() }
        assertTrue(leaving.all { it.bounds.width >= REST.width * 0.9f })
        assertEquals(0f, leaving.last().alpha)
    }

    @Test
    fun withReducedMotionItOnlyFades() {
        show(reducedMotion = true)
        val coming = frames()
        assertTrue(coming.all { it.bounds == REST })
        assertTrue(coming.any { it.alpha > 0f && it.alpha < 1f })
        back = 1f
        assertEquals(REST, window.pose.bounds)
        assertTrue(window.pose.alpha < 1f)
        val leaving = during { window.leave() }
        assertTrue(leaving.all { it.bounds == REST })
        assertEquals(0f, leaving.last().alpha)
    }

    private companion object {
        val REST = Rect(24f, 80f, 1_056f, 2_080f)
        val LINK = Rect(100f, 1_500f, 420f, 1_550f)
        val PILL = Rect(520f, 2_150f, 1_038f, 2_275f)
        val PAGE = Rect(0f, 60f, 1_080f, 2_400f)
        val DENSITY = Density(2.6f)
        const val MANY = 90
    }
}
