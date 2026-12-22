package org.iloni.fetch.ui.settings

import androidx.compose.ui.geometry.Offset
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the toolbar editor puts everything, and where a held button would land. */
class BarEditorPlanTest {
    private val sizes =
        BarEditorSizes(
            width = 380f,
            button = 48f,
            inset = 4f,
            addressMin = 112f,
            between = 80f,
            trayCellMin = 84f,
            trayCellHeight = 90f,
        )
    private val bar = BarButtons(before = listOf(BarAction.Back), after = listOf(BarAction.Share, BarAction.Reload))

    private fun drop(
        action: BarAction,
        at: Offset,
        buttons: BarButtons = bar,
        capacity: Int = 5,
    ) = dropAt(action, at, buttons, capacity, fixed = 2, sizes, reach = 24f, reluctance = 12f)

    @Test
    fun onOneRowTheAddressTakesWhatIsLeft() {
        val plan = barEditorPlan(bar, fixed = 2, sizes)
        assertEquals(56f, plan.barHeight, 0f)
        assertEquals(Offset(28f, 28f), plan.onBar[BarAction.Back])
        assertEquals(52f, plan.address.left, 0f)
        // Two buttons and the bar's own two after it, up to the inset at the end.
        assertEquals(380f - 4f - 48f * 4, plan.address.right, 0f)
        assertEquals(Offset(380f - 4f - 24f, 28f), plan.fixed.last())
        assertTrue(plan.onBar.getValue(BarAction.Share).x < plan.onBar.getValue(BarAction.Reload).x)
    }

    @Test
    fun aBarTooFullForOneRowGoesOnInTheNext() {
        val many = BarButtons(before = BarAction.entries.take(4), after = BarAction.entries.drop(4).take(6))
        val plan = barEditorPlan(many, fixed = 1, sizes)
        assertEquals(8f + 2 * 48f, plan.barHeight, 0f)
        assertEquals(10, plan.onBar.size)
        assertTrue(plan.address.width >= 112f)
        assertTrue((plan.onBar.values + plan.fixed).all { it.x in 28f..352f })
        assertEquals("no two in one place", 11, (plan.onBar.values + plan.fixed).toSet().size)
    }

    @Test
    fun theTrayHasEveryOtherActionInTheCatalogsOrder() {
        val plan = barEditorPlan(bar, fixed = 2, sizes)
        assertEquals(BarAction.entries.filter { it !in bar }, plan.inTray.keys.toList())
        assertEquals(95f, plan.trayCellWidth, 0f)
        assertEquals(Offset(47.5f, 56f + 80f + 24f), plan.inTray.values.first())
        assertEquals(56f + 80f + 3 * 90f, plan.height, 0f)
    }

    @Test
    fun overTheBarAButtonTakesTheNearestPlace() {
        assertEquals(
            BarDrop.Placed(bar.with(BarAction.History, 0)),
            drop(BarAction.History, Offset(10f, 30f)),
        )
        assertEquals(
            BarDrop.Placed(BarButtons(listOf(BarAction.Back, BarAction.History), bar.after)),
            drop(BarAction.History, Offset(80f, 60f)),
        )
        val two = BarButtons(listOf(BarAction.Back), listOf(BarAction.Share))
        assertEquals(two.with(BarAction.History, 3), drop(BarAction.History, Offset(270f, 30f), two).buttons)
    }

    @Test
    fun aBarWithoutButtonsTakesOneOnEitherSideOfTheAddress() {
        val none = BarButtons()
        assertEquals(listOf(BarAction.Share), drop(BarAction.Share, Offset(40f, 28f), none).buttons.before)
        assertEquals(listOf(BarAction.Share), drop(BarAction.Share, Offset(250f, 28f), none).buttons.after)
    }

    @Test
    fun itStaysWhereItIsUntilAnotherPlaceIsClearlyNearer() {
        val share = barEditorPlan(bar, 2, sizes).onBar.getValue(BarAction.Share)
        assertEquals(bar, drop(BarAction.Share, share + Offset(26f, 0f)).buttons)
        assertEquals(
            listOf(BarAction.Reload, BarAction.Share),
            drop(BarAction.Share, share + Offset(40f, 0f)).buttons.after,
        )
    }

    @Test
    fun belowTheBarItIsOffIt() {
        assertEquals(BarDrop.Placed(bar.without(BarAction.Share)), drop(BarAction.Share, Offset(200f, 100f)))
        assertEquals(BarDrop.Placed(bar), drop(BarAction.History, Offset(200f, 100f)))
    }

    @Test
    fun aFullBarRefusesAnotherButLetsItsOwnMove() {
        assertEquals(BarDrop.Full(bar), drop(BarAction.History, Offset(10f, 30f), capacity = 3))
        assertFalse(drop(BarAction.Reload, Offset(10f, 30f), capacity = 3) is BarDrop.Full)
    }

    @Test
    fun oneStepAtATimeAButtonCrossesTheAddress() {
        val crossed = bar.moved(BarAction.Share, -1)
        assertEquals(BarButtons(listOf(BarAction.Back, BarAction.Share), listOf(BarAction.Reload)), crossed)
        assertEquals(bar, crossed?.moved(BarAction.Share, 1))
        assertNull(bar.moved(BarAction.Back, -1))
        assertNull(bar.moved(BarAction.Reload, 1))
        assertNull(bar.moved(BarAction.History, 1))
    }
}
