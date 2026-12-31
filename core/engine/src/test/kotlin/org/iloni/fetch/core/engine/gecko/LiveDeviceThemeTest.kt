package org.iloni.fetch.core.engine.gecko

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveDeviceThemeTest {
    private val applied = mutableListOf<Boolean>()
    private val theme = LiveDeviceTheme()

    @Test
    fun aRuntimeGetsTheThemeFromBeforeItStartedAndEachOneAfter() {
        theme.set(true)
        theme.set(false)
        assertEquals(emptyList<Boolean>(), applied)

        theme.attach(applied::add)
        assertEquals(listOf(false), applied)

        theme.set(true)
        assertEquals(listOf(false, true), applied)
    }

    @Test
    fun aRuntimeKeepsWhatItReadUntilAThemeIsKnown() {
        theme.attach(applied::add)

        assertEquals(emptyList<Boolean>(), applied)
    }

    @Test
    fun theSameThemeIsPassedOnAgainAsAViewMayHaveToldGeckoOtherwise() {
        theme.attach(applied::add)
        theme.set(true)
        theme.set(true)

        assertEquals(listOf(true, true), applied)
    }
}
