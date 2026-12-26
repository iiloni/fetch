package org.iloni.fetch.ui.window

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a floating window and its controls go, on the screens Fetch runs on. */
class FloatingWindowPlanTest {
    private fun plan(
        width: Int,
        height: Int,
        top: Int = 24,
        bottom: Int = 24,
        sides: Int = 0,
        density: Float = 2f,
    ): FloatingWindowPlan {
        val clear =
            Rect(sides * density, top * density, (width - sides) * density, (height - bottom) * density)
        val plan = Density(density).floatingWindowPlan(DpSize(width.dp, height.dp), clear)
        val all = listOf(plan.window, plan.controls)
        assertTrue("$plan", all.all { it.left >= clear.left && it.right <= clear.right })
        assertTrue("$plan", all.all { it.top >= clear.top && it.bottom <= clear.bottom })
        assertFalse("$plan", plan.window.overlaps(plan.controls))
        // In dp from here on.
        return FloatingWindowPlan(plan.window.div(density), plan.controls.div(density), plan.controlsBeside)
    }

    private fun Rect.div(by: Float) = Rect(left / by, top / by, right / by, bottom / by)

    @Test
    fun aPhoneGivesThePageNearlyAllItsRoomWithTheControlsUnderIt() {
        val plan = plan(411, 914)
        assertFalse(plan.controlsBeside)
        assertEquals(387f, plan.window.width, 1f)
        assertTrue("$plan", plan.window.height > 914 * 0.8f)
        assertTrue("room to tap outside, above it", plan.window.top - 24 >= 16f)
        assertEquals("a touch target high", 48f, plan.controls.height, 0.5f)
        assertEquals(plan.window.width, plan.controls.width, 1f)
        assertTrue("under it", plan.controls.top > plan.window.bottom)
    }

    @Test
    fun aSmallPhoneStillHasRoomForEveryControl() {
        // Close, split and open as a tab, with the site between them.
        assertTrue(plan(320, 568).controls.width >= 48 * 3 + 100)
    }

    @Test
    fun aPhoneOnItsSideHasTheControlsBesideThePage() {
        val plan = plan(914, 411, sides = 40)
        assertTrue(plan.controlsBeside)
        assertTrue("$plan", plan.window.height > 330f)
        assertTrue("$plan", plan.controls.left > plan.window.right)
        assertTrue("three controls side by side", plan.controls.width >= 48 * 3)
        assertEquals("no taller than its two rows, to be tapped past", 48f * 2 + 8, plan.controls.height, 0.5f)
        assertEquals("near a thumb", plan.window.bottom, plan.controls.bottom, 0.5f)
    }

    @Test
    fun aSecondRowOfButtonsBesideItHasRoom() {
        val clear = Rect(0f, 24f, 914f, 411f)
        val plan = Density(1f).floatingWindowPlan(DpSize(914.dp, 411.dp), clear, buttonRows = 2)
        assertTrue(plan.controlsBeside)
        assertEquals(48f * 3 + 8 * 2, plan.controls.height, 0.5f)
        assertEquals(plan.window.bottom, plan.controls.bottom, 0.5f)
    }

    @Test
    fun anUnfoldedScreenShowsWhatIsUnderIt() {
        for ((width, height) in listOf(840 to 900, 900 to 840, 1280 to 800)) {
            val plan = plan(width, height)
            assertFalse(plan.controlsBeside)
            assertTrue("$plan", plan.window.width <= 720f)
            assertTrue("$plan", plan.window.left >= 48f)
            assertEquals("in the middle", width / 2f, plan.window.center.x, 1f)
            assertEquals(width / 2f, plan.controls.center.x, 1f)
            assertTrue("within reach of one another", plan.controls.width <= 480f)
        }
    }

    @Test
    fun theKeyboardTakesHeightButMovesNothingToTheSide() {
        val open = plan(411, 914)
        val typing = plan(411, 914, bottom = 340)
        assertFalse(typing.controlsBeside)
        assertEquals(open.window.width, typing.window.width, 0f)
        assertEquals(open.window.top, typing.window.top, 0f)
        assertTrue(typing.window.height > 400f)
        // A phone on its side has hardly any height left over the keyboard, but never less than none.
        val clear = Rect(0f, 24f, 800f, 30f)
        assertTrue(Density(1f).floatingWindowPlan(DpSize(800.dp, 360.dp), clear).window.height > 0f)
    }
}
