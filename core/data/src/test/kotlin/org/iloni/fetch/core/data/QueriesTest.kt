package org.iloni.fetch.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

class QueriesTest {
    @Test
    fun anEmptyQueryMatchesEverything() {
        assertEquals("%%", likePattern("  "))
    }

    @Test
    fun wildcardsAreTakenLiterally() {
        assertEquals("%100\\%\\_off\\\\%", likePattern("100%_off\\"))
    }
}
