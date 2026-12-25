package org.iloni.fetch.core.data.settings

import org.iloni.fetch.core.data.settings.BarAction.Back
import org.iloni.fetch.core.data.settings.BarAction.Forward
import org.iloni.fetch.core.data.settings.BarAction.Menu
import org.iloni.fetch.core.data.settings.BarAction.Reload
import org.iloni.fetch.core.data.settings.BarAction.Share
import org.iloni.fetch.core.data.settings.BarAction.Tabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarButtonsTest {
    private val bar = BarButtons(before = listOf(Back, Forward), after = listOf(Reload))

    @Test
    fun theAddressTakesAPlaceOfItsOwn() {
        assertEquals(listOf(0, 1, 3, -1), listOf(Back, Forward, Reload, Share).map(bar::placeOf))
        for (action in bar.all) assertEquals(bar, bar.with(action, bar.placeOf(action)))
    }

    @Test
    fun anActionIsPutWhereItIsAskedFor() {
        assertEquals(BarButtons(listOf(Share, Back, Forward), listOf(Reload)), bar.with(Share, 0))
        assertEquals(BarButtons(listOf(Back, Forward, Share), listOf(Reload)), bar.with(Share, 2))
        assertEquals(BarButtons(listOf(Back, Forward), listOf(Share, Reload)), bar.with(Share, 3))
        assertEquals(BarButtons(listOf(Back, Forward), listOf(Reload, Share)), bar.with(Share, 99))
    }

    @Test
    fun oneOnTheBarMovesAcrossTheAddress() {
        val after = bar.with(Forward, bar.placeOf(Forward) + 1)
        assertEquals(BarButtons(listOf(Back), listOf(Forward, Reload)), after)
        assertEquals(bar, after.with(Forward, after.placeOf(Forward) - 1))
    }

    @Test
    fun whatIsStoredComesBack() {
        val menuAlone = BarButtons(before = listOf(Menu))
        for (buttons in listOf(bar.with(Menu, 0), menuAlone, BarButtons(after = BarAction.entries))) {
            for (form in BarForm.entries - BarForm.PhoneCard) {
                assertEquals(buttons, BarButtons.decode(buttons.encode(), form))
            }
        }
        for (buttons in listOf(card, card.without(Forward), BarForm.PhoneCard.defaultButtons)) {
            assertEquals(buttons, BarButtons.decode(buttons.encode(), BarForm.PhoneCard))
        }
    }

    // With a row under the address

    private val card = BarButtons(before = listOf(Back), after = listOf(Reload), below = listOf(Forward, Tabs, Menu))

    @Test
    fun theTurnToTheLowerRowTakesAPlaceToo() {
        assertEquals(listOf(0, 2, 4, 5, 6, -1), listOf(Back, Reload, Forward, Tabs, Menu, Share).map(card::placeOf))
        for (action in card.all) assertEquals(card, card.with(action, card.placeOf(action)))
        assertEquals(listOf(Reload, Share), card.with(Share, 3).after)
        assertEquals(listOf(Share, Forward, Tabs, Menu), card.with(Share, 4).below)
        assertEquals(listOf(Forward, Tabs, Menu, Share), card.with(Share, card.lastPlace).below)
        assertEquals(card.with(Share, card.lastPlace), card.with(Share, 99))
        // One step from the end of the address's row to the start of the other, and back.
        val lower = card.with(Reload, card.placeOf(Reload) + 1)
        assertEquals(BarButtons(listOf(Back), emptyList(), listOf(Reload, Forward, Tabs, Menu)), lower)
        assertEquals(card, lower.with(Reload, lower.placeOf(Reload) - 1))
    }

    @Test
    fun oneAddedGoesToTheLowerRowUnlessAskedFor() {
        assertEquals(listOf(Forward, Share, Tabs, Menu), card.adding(Share).below)
        assertEquals(listOf(Reload, Share), card.addingBeside(Share).after)
        // Before the controls that end that row, but for the menu, which is the very last.
        val ended = BarButtons(after = listOf(Reload, Tabs), below = listOf(Forward))
        assertEquals(listOf(Reload, Share, Tabs), ended.addingBeside(Share).after)
        assertEquals(listOf(Reload, Tabs, Menu), ended.addingBeside(Menu).after)
    }

    @Test
    fun eachRowKeepsItsControlsWhereItIsNarrow() {
        assertEquals(card, card.fitting(2, lower = 3))
        assertEquals(BarButtons(listOf(Back), emptyList(), listOf(Tabs, Menu)), card.fitting(1, lower = 2))
        assertEquals(BarButtons(emptyList(), emptyList(), listOf(Tabs, Menu)), card.fitting(0, lower = 0))
        assertEquals(BarButtons(listOf(Back), listOf(Reload, Forward, Tabs, Menu)), card.inOneRow())
    }

    @Test
    fun theLowerRowIsNeverEmptyAsItIsRead() {
        fun read(stored: String) = BarButtons.decode(stored, BarForm.PhoneCard)
        assertEquals(BarButtons(after = listOf(Reload), below = listOf(Menu)), read("address,reload,menu"))
        assertEquals(BarButtons(after = listOf(Reload), below = listOf(Menu)), read("address,reload,menu,row,hologram"))
        assertEquals(BarButtons(below = listOf(Share, Tabs, Menu)), read("address,row,share,share"))
        assertEquals(BarButtons(below = listOf(Tabs, Menu)), read(""))
        assertTrue(card.canLeaveRow(Menu))
        assertFalse(BarButtons(below = listOf(Menu)).canLeaveRow(Menu))
        // A form of one row takes no notice of another.
        assertEquals(BarButtons(after = listOf(Share, Menu)), BarButtons.decode("address,share,row,menu", BarForm.Pill))
    }

    @Test
    fun oneStoredWithoutTheMenuGetsItsFormsControls() {
        assertEquals(bar.copy(after = listOf(Reload, Tabs, Menu)), BarButtons.decode(bar.encode(), BarForm.Pill))
        assertEquals(bar.copy(after = listOf(Reload, Menu)), BarButtons.decode(bar.encode(), BarForm.OneRow))
        assertEquals(BarForm.Pill.defaultButtons, BarButtons.decode("", BarForm.Pill))
        // Taken off by the user, the tab count stays off.
        assertFalse(Tabs in BarButtons.decode("back,address,menu", BarForm.Pill))
    }

    @Test
    fun aNarrowBarKeepsItsControlsWhereverTheyAre() {
        val buttons = BarButtons(before = listOf(Menu, Back, Forward), after = listOf(Reload, Tabs))
        assertEquals(buttons, buttons.fitting(5))
        assertEquals(BarButtons(listOf(Menu, Back), listOf(Tabs)), buttons.fitting(3))
        assertEquals(BarButtons(listOf(Menu), listOf(Tabs)), buttons.fitting(0))
    }

    @Test
    fun oneAddedGoesBeforeTheControlsThatEndTheBar() {
        val pill = BarForm.Pill.defaultButtons
        assertEquals(listOf(Share, Tabs, Menu), pill.adding(Share).after)
        assertEquals(
            listOf(Share, Tabs, Menu),
            pill
                .without(Tabs)
                .adding(Share)
                .adding(Tabs)
                .after,
        )
        val moved = BarButtons(before = listOf(Menu), after = listOf(Tabs, Reload))
        assertEquals(BarButtons(listOf(Menu), listOf(Tabs, Reload, Share)), moved.adding(Share))
    }

    @Test
    fun theDefaultsFitTheirBarsAndIdsAreUnique() {
        for (form in BarForm.entries) {
            assertTrue(form.defaultButtons.besideAddress <= form.capacity)
            assertEquals(form.lowerCapacity > 0, form.defaultButtons.below != null)
            assertTrue(
                form.defaultButtons.below
                    .orEmpty()
                    .size <= form.lowerCapacity,
            )
            assertTrue(Menu in form.defaultButtons)
        }
        assertEquals(
            BarAction.entries.size,
            BarAction.entries
                .map { it.id }
                .toSet()
                .size,
        )
    }
}
