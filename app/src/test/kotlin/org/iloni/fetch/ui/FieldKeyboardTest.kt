package org.iloni.fetch.ui

import androidx.compose.ui.platform.SoftwareKeyboardController
import org.junit.Assert.assertEquals
import org.junit.Test

class FieldKeyboardTest {
    private val asked = mutableListOf<String>()
    private var isShown = false
    private var now = 10_000L

    private val keyboard =
        FieldKeyboard(
            controller =
                object : SoftwareKeyboardController {
                    override fun show() {
                        asked += "show"
                    }

                    override fun hide() {
                        asked += "hide"
                    }
                },
            isShown = { isShown },
            takeBack = { asked += "take back" },
            now = { now },
        )

    @Test
    fun openingNeverTakesARequestBack() {
        keyboard.open()
        now += LATER
        keyboard.open()
        assertEquals(listOf("show", "show"), asked)
    }

    @Test
    fun aTapWithoutAKeyboardTakesTheRequestBackAndAsksAgain() {
        keyboard.open()
        now += LATER
        keyboard.show()
        assertEquals(listOf("show", "take back", "show"), asked)
    }

    @Test
    fun aTapWithTheKeyboardUpTakesNothingBack() {
        keyboard.open()
        isShown = true
        now += LATER
        keyboard.show()
        assertEquals(listOf("show", "show"), asked)
    }

    @Test
    fun aTapWhileTheKeyboardMayBeOnItsWayLeavesItBe() {
        keyboard.open()
        now += SOON
        keyboard.show()
        assertEquals("on its way as the field opened", listOf("show", "show"), asked)

        asked.clear()
        now += LATER
        keyboard.show()
        now += SOON
        keyboard.show()
        assertEquals("on its way since the first of two taps", listOf("take back", "show", "show"), asked)
    }

    @Test
    fun tappingOnAndOnStillAsksAnew() {
        keyboard.open()
        repeat(6) {
            now += SOON
            keyboard.show()
        }
        assertEquals(1, asked.count { it == "take back" })
    }

    private companion object {
        const val SOON = 200L
        const val LATER = FieldKeyboard.ON_ITS_WAY_MS
    }
}
