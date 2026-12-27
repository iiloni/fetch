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

    /** Gecko reports no address for it, so the blank document's would be the last word on Back (FET-196). */
    @Test
    fun aRestoredNewTabPageKeepsTheHistoryItWasSavedWith() {
        gate.expect(BLANK, isRestored = true)

        assertFalse("nothing to wait for", gate.awaitsRestored)
        assertTrue(gate.admitsStart(BLANK))
        assertTrue(gate.admitsLocation(BLANK))
        assertFalse("the blank document has no history", gate.admitsHistory)
        assertTrue(gate.admitsStop())
        assertTrue(gate.admitsStart(BLANK))
        assertTrue(gate.admitsStop())
        assertFalse(gate.admitsHistory)

        assertTrue(gate.admitsLocation(PAGE))
        assertTrue("another page tells of its own", gate.admitsHistory)
    }

    @Test
    fun aRestoredPageIsAwaitedUntilItHasItsAddress() {
        gate.expect(PAGE, isRestored = true)
        assertFalse(gate.admitsLocation(BLANK))
        assertFalse(gate.admitsStop())
        gate.admitsStart(PAGE)
        assertTrue(gate.awaitsRestored)

        assertTrue(gate.admitsLocation(PAGE))
        assertFalse(gate.awaitsRestored)
        assertTrue(gate.admitsHistory)
    }

    @Test
    fun aRestoredPageThatDoesNotComeIsNotAwaited() {
        gate.expect(PAGE, isRestored = true)
        gate.admitsStart(PAGE)

        assertTrue(gate.admitsStop())
        assertFalse(gate.awaitsRestored)
        assertTrue(gate.admitsHistory)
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
