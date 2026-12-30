package org.iloni.fetch.ui.bar

import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToTopOfferTest {
    private val offer = ToTopOffer()

    /** Scrolls frame by frame [from] one place [to] another. */
    private fun scroll(
        from: Int,
        to: Int,
        step: Int = 8,
    ) {
        val way = if (to > from) (from + step)..to step step else (from - step) downTo to step step
        for (y in way) offer.scrolledTo(y, SCREEN)
    }

    private fun goDownAndBackUp() {
        scroll(0, 4_000)
        scroll(4_000, 3_800)
    }

    @Test
    fun itIsOfferedOnceTheUserScrollsBackUp() {
        scroll(0, 4_000)
        assertFalse("not on the way down", offer.isOffered)
        scroll(4_000, 3_920)
        assertFalse("nor for a little correction", offer.isOffered)
        scroll(3_920, 3_880)
        assertTrue(offer.isOffered)
    }

    @Test
    fun aLittleWayDownThePageItIsNot() {
        scroll(0, 1_600)
        scroll(1_600, 1_200)
        assertFalse(offer.isOffered)
    }

    @Test
    fun itStaysUpThePageUntilTheTopIsNear() {
        goDownAndBackUp()
        scroll(3_800, 1_000)
        assertTrue(offer.isOffered)
        scroll(1_000, 800)
        assertFalse(offer.isOffered)
    }

    @Test
    fun scrollingOnDownEndsItButNotATremble() {
        goDownAndBackUp()
        scroll(3_800, 3_816)
        scroll(3_816, 3_808)
        scroll(3_808, 3_824)
        assertTrue("a finger that trembles", offer.isOffered)
        scroll(3_824, 3_840)
        assertFalse(offer.isOffered)
    }

    @Test
    fun restingEndsItUntilTheNextWayUp() {
        goDownAndBackUp()
        offer.rested()
        assertFalse(offer.isOffered)
        assertFalse(offer.isTimed)
        scroll(3_800, 3_760)
        assertFalse(offer.isOffered)
        scroll(3_760, 3_680)
        assertTrue(offer.isOffered)
    }

    @Test
    fun usedItStaysAwayAllTheWayUp() {
        goDownAndBackUp()
        offer.used()
        assertFalse(offer.isOffered)
        scroll(3_800, 2_000)
        assertFalse(offer.isOffered)
        assertTrue("it still has to hear of the rest", offer.isTimed)
    }

    @Test
    fun stoppedOnItsWayUpItIsOfferedAgain() {
        goDownAndBackUp()
        offer.used()
        scroll(3_800, 3_000)
        offer.rested()
        scroll(3_000, 2_800)
        assertTrue(offer.isOffered)
    }

    @Test
    fun aJumpIsNoScrolling() {
        scroll(0, 9_000)
        offer.scrolledTo(5_000, SCREEN)
        assertFalse(offer.isOffered)
        goDownAndBackUp()
        offer.reset(5_000)
        assertFalse("nor is another page", offer.isOffered)
    }

    @Test
    fun aScrollWritesStateOnlyAsItComesAndGoes() {
        var writes = 0
        Snapshot.observe(writeObserver = { writes++ }) {
            scroll(0, 6_000)
            assertEquals(0, writes)
            scroll(6_000, 3_000)
            assertEquals(1, writes)
        }
    }

    private companion object {
        const val SCREEN = 900
    }
}
