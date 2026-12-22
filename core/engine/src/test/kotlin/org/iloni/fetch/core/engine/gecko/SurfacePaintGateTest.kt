package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SurfacePaintGateTest {
    private fun TestScope.gate() = SurfacePaintGate(backgroundScope, settleMs = 500)

    private fun SurfacePaintGate.frame(
        hasPage: Boolean = true,
        flat: Boolean = false,
    ) = onChange(hasPage) { if (flat) SurfaceContent.Flat else SurfaceContent.Page }

    @Test
    fun aPagePaintedLongAgoStillWaitsForItsNewSurfacesFirstFrame() =
        runTest {
            val gate = gate()
            assertFalse(gate.painted.value)
            gate.frame()
            assertTrue(gate.painted.value)

            gate.reset()
            assertFalse("the next surface starts empty", gate.painted.value)
            gate.frame()
            assertTrue(gate.painted.value)
        }

    @Test
    fun framesBeforeThePagePaintsDoNotCount() =
        runTest {
            val gate = gate()
            gate.onChange(hasPage = false) { throw AssertionError("nothing to look for yet") }
            advanceTimeBy(1_000)
            assertFalse(gate.painted.value)
        }

    @Test
    fun aBlankFrameJustAfterThePagePaintedDoesNotCountEither() =
        runTest {
            val gate = gate()
            gate.frame(hasPage = false, flat = true)
            gate.frame(flat = true)
            gate.frame(flat = true)
            assertFalse(gate.painted.value)
            gate.frame()
            assertTrue(gate.painted.value)
        }

    @Test
    fun aPageOfOneColorCountsAfterAMoment() =
        runTest {
            val gate = gate()
            gate.frame(flat = true)
            advanceTimeBy(400)
            gate.frame(flat = true)
            assertFalse(gate.painted.value)
            advanceTimeBy(101)
            assertTrue("another flat frame starts no new wait", gate.painted.value)
        }

    @Test
    fun aNewSurfaceEndsTheLastOnesWait() =
        runTest {
            val gate = gate()
            gate.frame(flat = true)
            gate.reset()
            advanceTimeBy(1_000)
            runCurrent()
            assertFalse(gate.painted.value)
        }

    @Test
    fun onceThePageIsThereTheSurfaceIsNotReadAgain() =
        runTest {
            val gate = gate()
            gate.frame()
            gate.onChange(hasPage = true) { throw AssertionError("read again") }
            assertTrue(gate.painted.value)
        }

    @Test
    fun anEmptySurfaceIsNeverTakenForAPageHoweverLongItStays() =
        runTest {
            val gate = gate()
            gate.onChange(hasPage = true) { SurfaceContent.Empty }
            advanceTimeBy(5_000)
            assertFalse(gate.painted.value)
            gate.frame()
            assertTrue(gate.painted.value)
        }

    @Test
    fun whatASurfaceShowsIsReadFromItsPixels() {
        val black = 0xFF000000.toInt()
        assertEquals(SurfaceContent.Empty, surfaceContentOf(IntArray(4)))
        assertEquals(SurfaceContent.Empty, surfaceContentOf(IntArray(4) { black }))
        assertEquals(SurfaceContent.Flat, surfaceContentOf(IntArray(4) { -1 }))
        assertEquals(SurfaceContent.Page, surfaceContentOf(intArrayOf(-1, -1, -1, 0xFFFEFEFE.toInt())))
    }
}
