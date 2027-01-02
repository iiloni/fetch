package org.iloni.fetch.core.engine.gecko

import org.iloni.fetch.core.engine.gecko.PageFootRoom.Told
import org.junit.Assert.assertEquals
import org.junit.Test

class PageFootRoomTest {
    private val room = PageFootRoom(toolbarMost = 200)

    /** As the engine has them, for a view 1000 tall: a page of `100dvh`, one that asks to be resized, and what is in sight. */
    private fun heights(): List<Int> =
        room.told().let {
            listOf(VIEW + it.keyboard - it.toolbar, VIEW - it.toolbarMost, VIEW - it.toolbar)
        }

    @Test
    fun withoutAKeyboardThereIsOnlyTheToolbar() {
        assertEquals(Told(keyboard = 0, toolbarMost = 200, toolbar = 200), room.told())
        room.toolbar = 60
        assertEquals(Told(keyboard = 0, toolbarMost = 200, toolbar = 60), room.told())
        room.isToolbarBehind = true
        assertEquals("one is on its way", Told(keyboard = 0, toolbarMost = 200, toolbar = 60), room.told())
    }

    @Test
    fun aKeyboardOverTheToolbarLeavesThePageItsHeight() {
        assertEquals(listOf(800, 800, 800), heights())
        room.isToolbarBehind = true
        room.keyboard = 350
        assertEquals("one that asks for it is resized", listOf(800, 650, 650), heights())
        room.toolbar = 60
        assertEquals("whatever the toolbar does behind it", listOf(800, 650, 650), heights())
    }

    @Test
    fun aToolbarThatWasSmallAsTheKeyboardCameCountsAsSmall() {
        room.toolbar = 60
        room.isToolbarBehind = true
        room.keyboard = 350
        assertEquals(listOf(940, 510, 650), heights())
        room.keyboard = 0
        room.isToolbarBehind = false
        assertEquals(Told(keyboard = 0, toolbarMost = 200, toolbar = 60), room.told())
    }

    @Test
    fun aToolbarOnTheKeyboardCoversThePageToo() {
        room.toolbar = 100
        room.keyboard = 300
        assertEquals(Told(keyboard = 300, toolbarMost = 500, toolbar = 400), room.told())
    }

    @Test
    fun aViewThatEndsAboveTheKeyboardHasNothingOverIt() {
        room.isToolbarBehind = true
        assertEquals("until it does", 200, room.told().toolbar)
        room.endsAboveKeyboard = true
        assertEquals(Told(keyboard = 0, toolbarMost = 200, toolbar = 0), room.told())
        room.endsAboveKeyboard = false
        assertEquals("as soon as it is as tall as before", 200, room.told().toolbar)
        room.isToolbarBehind = false
        room.endsAboveKeyboard = true
        assertEquals("with the toolbar on the keyboard", 200, room.told().toolbar)
    }

    @Test
    fun theToolbarStaysWithinTheMostItCanTake() {
        room.toolbar = 500
        assertEquals(200, room.told().toolbar)
        room.isToolbarBehind = true
        room.toolbarMost = 100
        room.keyboard = 300
        assertEquals(Told(keyboard = 200, toolbarMost = 300, toolbar = 300), room.told())
    }

    private companion object {
        const val VIEW = 1000
    }
}
