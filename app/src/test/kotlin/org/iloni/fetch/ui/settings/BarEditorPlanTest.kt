package org.iloni.fetch.ui.settings

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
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
            hasField = false,
            fieldGap = null,
            lowerInset = 4f,
            addressMin = 112f,
            between = 80f,
            trayCellMin = 84f,
            trayCellHeight = 90f,
        )
    private val ending = listOf(BarAction.Tabs, BarAction.Menu)
    private val bar =
        BarButtons(before = listOf(BarAction.Back), after = listOf(BarAction.Share, BarAction.Reload) + ending)

    private fun drop(
        action: BarAction,
        at: Offset,
        buttons: BarButtons = bar,
        capacity: BarCapacity = BarCapacity(7),
        lifted: BarButtons = buttons,
    ) = dropAt(action, at, buttons, lifted, capacity, sizes, reach = 24f, reluctance = 12f)

    @Test
    fun onOneRowTheAddressTakesWhatIsLeft() {
        val plan = barEditorPlan(bar, sizes)
        assertEquals(56f, plan.barHeight, 0f)
        assertEquals(Offset(28f, 28f), plan.onBar[BarAction.Back])
        assertEquals(52f, plan.address.left, 0f)
        // Four after it, up to the inset at the end.
        assertEquals(380f - 4f - 48f * 4, plan.address.right, 0f)
        assertEquals(Offset(380f - 4f - 24f, 28f), plan.onBar[BarAction.Menu])
        assertTrue(plan.onBar.getValue(BarAction.Share).x < plan.onBar.getValue(BarAction.Reload).x)
    }

    @Test
    fun aCardMovesOnlyTheTray() {
        val plan = barEditorPlan(bar, sizes)
        val withCard = barEditorPlan(bar, sizes, card = 72f)
        assertEquals(plan.onBar, withCard.onBar)
        assertEquals(plan.address, withCard.address)
        assertEquals(plan.inTray.mapValues { it.value + Offset(0f, 72f) }, withCard.inTray)
        assertEquals(plan.height + 72f, withCard.height, 0f)
    }

    @Test
    fun aBarTooFullForOneRowGoesOnInTheNext() {
        val many = BarButtons(before = BarAction.entries.take(4), after = BarAction.entries.drop(4).take(7))
        val plan = barEditorPlan(many, sizes)
        assertEquals(8f + 2 * 48f, plan.barHeight, 0f)
        assertEquals(11, plan.onBar.size)
        assertTrue(plan.address.width >= 112f)
        assertTrue(plan.onBar.values.all { it.x in 28f..352f })
        assertEquals(
            "no two in one place",
            11,
            plan.onBar.values
                .toSet()
                .size,
        )
    }

    @Test
    fun theTrayHasEveryOtherActionInTheCatalogsOrder() {
        val plan = barEditorPlan(bar, sizes)
        assertEquals(BarAction.entries.filter { it !in bar }, plan.inTray.keys.toList())
        assertEquals(95f, plan.trayCellWidth, 0f)
        assertEquals(Offset(47.5f, 56f + 80f + 24f), plan.inTray.values.first())
        // Four abreast, the last row as full as it comes.
        val rows = (plan.inTray.size + 3) / 4
        assertEquals(56f + 80f + rows * 90f, plan.height, 0f)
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
        val two = bar.without(BarAction.Reload)
        assertEquals(two.with(BarAction.History, 3), drop(BarAction.History, Offset(270f, 30f), two).buttons)
    }

    @Test
    fun aBarWithOnlyItsControlsTakesOneOnEitherSideOfTheAddress() {
        val none = BarButtons(after = ending)
        assertEquals(listOf(BarAction.Share), drop(BarAction.Share, Offset(40f, 28f), none).buttons.before)
        assertEquals(listOf(BarAction.Share) + ending, drop(BarAction.Share, Offset(250f, 28f), none).buttons.after)
    }

    @Test
    fun itStaysWhereItIsUntilAnotherPlaceIsClearlyNearer() {
        val share = barEditorPlan(bar, sizes).onBar.getValue(BarAction.Share)
        assertEquals(bar, drop(BarAction.Share, share + Offset(26f, 0f)).buttons)
        assertEquals(
            listOf(BarAction.Reload, BarAction.Share) + ending,
            drop(BarAction.Share, share + Offset(40f, 0f)).buttons.after,
        )
    }

    @Test
    fun belowTheBarItIsOffIt() {
        assertEquals(BarDrop.Placed(bar.without(BarAction.Share)), drop(BarAction.Share, Offset(200f, 100f)))
        assertEquals(BarDrop.Placed(bar), drop(BarAction.History, Offset(200f, 100f)))
    }

    @Test
    fun theTabCountLeavesTheBarButTheMenuStaysWhereItWasLast() {
        val below = Offset(200f, 100f)
        assertEquals(BarDrop.Placed(bar.without(BarAction.Tabs)), drop(BarAction.Tabs, below))
        assertEquals(BarDrop.Stays(bar, isLastOfItsRow = false), drop(BarAction.Menu, below))
        assertEquals(BarDrop.Placed(bar.with(BarAction.Menu, 0)), drop(BarAction.Menu, Offset(10f, 30f)))
    }

    @Test
    fun aFullBarRefusesAnotherButLetsItsOwnMove() {
        assertEquals(BarDrop.Full(bar), drop(BarAction.History, Offset(10f, 30f), capacity = BarCapacity(5)))
        assertFalse(drop(BarAction.Reload, Offset(10f, 30f), capacity = BarCapacity(5)) is BarDrop.Full)
    }

    // With a row under the address

    private val card =
        BarButtons(after = listOf(BarAction.Reload), below = listOf(BarAction.Back, BarAction.Share) + ending)
    private val room = BarCapacity(beside = 2, below = 5)

    @Test
    fun theLowerRowIsSpreadUnderTheAddress() {
        val plan = barEditorPlan(card, sizes)
        assertEquals(108f, plan.barHeight, 0f)
        assertEquals(28f, plan.address.center.y, 0f)
        val lower = card.below.orEmpty().map { plan.onBar.getValue(it) }
        assertEquals(listOf(50.5f, 143.5f, 236.5f, 329.5f), lower.map { it.x })
        assertTrue(lower.all { it.y == 80f })
        val crowded = card.copy(below = BarAction.entries.filter { it != BarAction.Reload }.take(9))
        assertEquals(156f, barEditorPlan(crowded, sizes).barHeight, 0f)
    }

    @Test
    fun allOfTheAddresssRowIsOneFieldSetOffFromTheCardsEdge() {
        val plan = barEditorPlan(card, sizes.copy(inset = 8f, hasField = true))
        // As tall as the bar itself.
        assertEquals(112f, plan.barHeight, 0f)
        assertEquals(Rect(8f, 8f, 372f, 56f), plan.field)
        assertEquals(60f, plan.lowerTop)
        for (center in listOf(plan.address.center, plan.onBar.getValue(BarAction.Reload))) {
            assertTrue(plan.field!!.contains(center))
        }
        assertNull(barEditorPlan(bar, sizes).field)
    }

    @Test
    fun anUnfoldedCardsFieldHasTheAddressAlone() {
        // Its tabs are not there to arrange.
        val sizes = sizes.copy(inset = 8f, hasField = true, fieldGap = 4f)
        val plan = barEditorPlan(bar, sizes)
        assertEquals(64f, plan.barHeight, 0f)
        // One button before it and four after, each side with its gap.
        assertEquals(Rect(8f + 48f + 4f, 8f, 372f - 48f * 4 - 4f, 56f), plan.field)
        assertEquals(plan.address, plan.field)
        assertTrue(bar.all.none { plan.field!!.contains(plan.onBar.getValue(it)) })
        // With none before it, it reaches that end.
        assertEquals(8f, barEditorPlan(bar.copy(before = emptyList()), sizes).field?.left)
        assertEquals(372f, barEditorPlan(BarButtons(before = bar.before), sizes).field?.right)
    }

    @Test
    fun aButtonLandsInTheRowItIsHeldOver() {
        assertEquals(
            listOf(BarAction.History, BarAction.Reload),
            drop(BarAction.History, Offset(260f, 28f), card, room).buttons.after,
        )
        assertEquals(
            listOf(BarAction.History) + card.below.orEmpty(),
            drop(BarAction.History, Offset(20f, 80f), card, room).buttons.below,
        )
        val moved = drop(BarAction.Share, Offset(20f, 28f), card, room).buttons
        assertEquals(BarButtons(listOf(BarAction.Share), card.after, listOf(BarAction.Back) + ending), moved)
        assertEquals(
            BarDrop.Placed(card.without(BarAction.Share)),
            drop(BarAction.Share, Offset(200f, 150f), card, room),
        )
    }

    @Test
    fun aRowWithFewButtonsTakesOneAtItsVeryEdge() {
        // Far from where it will be, and nearer to the address's row.
        val few = BarButtons(after = listOf(BarAction.Reload), below = listOf(BarAction.Menu))
        assertEquals(
            listOf(BarAction.Reload, BarAction.Menu),
            drop(BarAction.Reload, Offset(10f, 60f), few, room).buttons.below,
        )
        assertEquals(
            listOf(BarAction.Share, BarAction.Menu),
            drop(BarAction.Share, Offset(10f, 60f), few, room).buttons.below,
        )
        assertEquals(listOf(BarAction.Share), drop(BarAction.Share, Offset(10f, 50f), few, room).buttons.before)
    }

    @Test
    fun aFullRowRefusesWhatTheOtherStillTakes() {
        val full = room.copy(beside = 1)
        assertEquals(BarDrop.Full(card), drop(BarAction.History, Offset(20f, 28f), card, full))
        assertTrue(BarAction.History in drop(BarAction.History, Offset(20f, 80f), card, full).buttons)
        // Its own still change places in it.
        assertEquals(listOf(BarAction.Reload), drop(BarAction.Reload, Offset(20f, 28f), card, full).buttons.before)
        assertNull(card.moved(BarAction.Back, -1, full))
        assertEquals(listOf(BarAction.Reload, BarAction.Back), card.moved(BarAction.Back, -1, room)?.after)
        assertNull(card.moved(BarAction.Menu, 1, room))
    }

    @Test
    fun aButtonHeldOverAFullRowGoesBackToTheOneItCameFrom() {
        val full = BarCapacity(beside = 1, below = 4)
        assertEquals(BarDrop.Full(card), drop(BarAction.Reload, Offset(20f, 80f), card, full))
        assertEquals(BarDrop.Full(card), drop(BarAction.Menu, Offset(20f, 28f), card, full))
        // Off the bar on its way there.
        val without = card.without(BarAction.Share)
        assertEquals(BarDrop.Full(card), drop(BarAction.Share, Offset(20f, 28f), without, full, lifted = card))
    }

    @Test
    fun theLastButtonOfTheLowerRowStaysThere() {
        val last = BarButtons(after = listOf(BarAction.Menu), below = listOf(BarAction.Share))
        assertEquals(BarDrop.Stays(last, isLastOfItsRow = true), drop(BarAction.Share, Offset(200f, 150f), last, room))
        assertEquals(BarDrop.Stays(last, isLastOfItsRow = true), drop(BarAction.Share, Offset(20f, 28f), last, room))
        // The menu could go to the other row, but for that; off the bar it never goes.
        val menu = BarButtons(after = listOf(BarAction.Share), below = listOf(BarAction.Menu))
        assertEquals(BarDrop.Stays(menu, isLastOfItsRow = true), drop(BarAction.Menu, Offset(20f, 28f), menu, room))
        assertEquals(BarDrop.Stays(menu, isLastOfItsRow = false), drop(BarAction.Menu, Offset(200f, 150f), menu, room))
        assertEquals(BarDrop.Placed(last), drop(BarAction.Share, Offset(20f, 80f), last, room))
        assertNull(last.moved(BarAction.Share, -1, room))
    }

    @Test
    fun oneStepAtATimeAButtonCrossesTheAddress() {
        val crossed = bar.moved(BarAction.Share, -1)
        assertEquals(BarButtons(listOf(BarAction.Back, BarAction.Share), listOf(BarAction.Reload) + ending), crossed)
        assertEquals(bar, crossed?.moved(BarAction.Share, 1))
        assertNull(bar.moved(BarAction.Back, -1))
        assertNull(bar.moved(BarAction.Menu, 1))
        assertNull(bar.moved(BarAction.History, 1))
    }
}
