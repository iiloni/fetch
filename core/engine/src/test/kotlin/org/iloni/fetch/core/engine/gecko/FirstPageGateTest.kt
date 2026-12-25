package org.iloni.fetch.core.engine.gecko

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The blank document a session opens with never passes for the page it was asked for. */
class FirstPageGateTest {
    private val gate = FirstPageGate()

    @Test
    fun aSessionAskedForNothingReportsEverything() {
        assertTrue(gate.admitsStart(BLANK))
        assertTrue(gate.admitsLocation(BLANK))
        assertTrue(gate.admitsStop())
        assertTrue(gate.admitsDocument)
        assertTrue(gate.admitsHistory)
    }

    @Test
    fun theBlankDocumentBeforeARestoredPageIsNotReported() {
        gate.expect(PAGE)

        assertFalse(gate.admitsStart(BLANK))
        assertFalse(gate.admitsLocation(BLANK))
        assertFalse(gate.admitsLocation(""))
        assertFalse("its progress and title", gate.admitsDocument)
        assertFalse("its empty history", gate.admitsHistory)
        assertFalse(gate.admitsStop())
    }

    @Test
    fun thePageItselfIsReportedAndItsHistoryWithItsAddress() {
        gate.expect(PAGE)

        assertTrue(gate.admitsStart(PAGE))
        assertTrue(gate.admitsDocument)
        assertFalse("Gecko still answers for the blank document", gate.admitsHistory)
        assertFalse(gate.admitsLocation(BLANK))
        assertTrue(gate.admitsLocation(PAGE))
        assertTrue(gate.admitsHistory)
        assertTrue(gate.admitsStop())
    }

    @Test
    fun aRedirectedPageIsStillThePage() {
        gate.expect(PAGE)
        assertTrue(gate.admitsStart(PAGE))
        assertTrue(gate.admitsLocation("https://elsewhere.example/"))
        assertTrue(gate.admitsLocation(BLANK))
    }

    @Test
    fun aPageThatStopsWithoutAnAddressIsNoLongerWaitedFor() {
        gate.expect(PAGE)
        gate.admitsStart(PAGE)

        assertTrue(gate.admitsStop())
        assertTrue(gate.admitsLocation(BLANK))
        assertTrue(gate.admitsHistory)
    }

    @Test
    fun aBlankPageIsNotWaitedFor() {
        gate.expect(BLANK)
        assertTrue(gate.admitsLocation(BLANK))
        gate.expect("")
        assertTrue(gate.admitsLocation(BLANK))
    }

    private companion object {
        const val BLANK = "about:blank"
        const val PAGE = "https://example.com/"
    }

    @Test
    fun aPageWhoseLoadHasStartedReportsItsEnd() {
        val gate = FirstPageGate()
        gate.expect("https://example.com/", hasStarted = true)
        assertTrue(gate.admitsDocument)
        assertTrue(gate.admitsStop())
    }
}
