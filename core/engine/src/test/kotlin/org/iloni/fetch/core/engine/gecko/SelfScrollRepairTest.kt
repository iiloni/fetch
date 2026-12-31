package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SelfScrollRepairTest {
    private var realigned = 0

    private fun TestScope.repair() = SelfScrollRepair(backgroundScope, { currentTime }) { realigned++ }

    @Test
    fun aPageThatScrolledItselfIsRealignedTwiceOnceItRests() =
        runTest {
            val repair = repair()
            repair.onMoved(1_538)
            advanceTimeBy(50)
            repair.onMoved(1_373)
            advanceTimeBy(50)
            assertEquals("it may still be moving", 0, realigned)
            advanceTimeBy(1_000)
            assertEquals(2, realigned)
        }

    @Test
    fun whatIsSaidAgainOfAPageThatIsThereIsNoMove() =
        runTest {
            val repair = repair()
            repair.onMoved(1_373)
            advanceTimeBy(1_000)
            repair.onMoved(1_373)
            advanceTimeBy(1_000)
            assertEquals(2, realigned)
        }

    @Test
    fun aPageTheUserScrollsIsLeftAlone() =
        runTest {
            val repair = repair()
            repair.onTouch(down = true)
            repair.onMoved(100)
            repair.onUserMoved()
            repair.onTouch(down = false)
            repair.onMoved(140)
            advanceTimeBy(1_000)
            assertEquals(0, realigned)

            repair.onMoved(900)
            advanceTimeBy(1_000)
            assertEquals("it went on by itself, long after", 2, realigned)
        }

    /** As in FET-244: Home, pressed as the page moves for Page Down, would have ended where the page was. */
    @Test
    fun aPageThatAKeyScrollsIsLeftAloneThoughTheCompositorSaysSoLate() =
        runTest {
            val repair = repair()
            repair.onScrollInput()
            advanceTimeBy(260)
            repair.onMoved(4)
            repair.onScrollInput()
            advanceTimeBy(500)
            repair.onUserMoved()
            advanceTimeBy(2_000)
            assertEquals(0, realigned)
        }

    @Test
    fun aKeyPutsOffWhatIsDue() =
        runTest {
            val repair = repair()
            repair.onMoved(1_373)
            advanceTimeBy(100)
            repair.onScrollInput()
            advanceTimeBy(900)
            assertEquals("the key may be moving it", 0, realigned)
            advanceTimeBy(1_000)
            assertEquals("it was not", 2, realigned)
        }

    /** To a link in it, say. Realigned on its way, it would stop there. */
    @Test
    fun aPageThatScrollsSmoothlyMayBeSilentOnItsWay() =
        runTest {
            val repair = repair()
            for (y in listOf(3, 360, 4_521, 11_900, 12_016)) {
                repair.onMoved(y)
                advanceTimeBy(450)
            }
            assertEquals(0, realigned)
            advanceTimeBy(1_000)
            assertEquals("it is realigned once it is there", 2, realigned)

            repair.onMoved(20_165)
            advanceTimeBy(50)
            repair.onMoved(20_000)
            advanceTimeBy(400)
            assertEquals("a jump after that is put right as soon as ever", 4, realigned)
        }

    @Test
    fun aPageSentToItsTopIsLeftAloneUntilItIsThere() =
        runTest {
            val repair = repair()
            repair.onMoved(9_000)
            repair.onSentToTop()
            for (y in listOf(6_000, 2_000, 0)) {
                repair.onMoved(y)
                advanceTimeBy(1_000)
            }
            assertEquals(0, realigned)
            repair.onMoved(900)
            advanceTimeBy(1_000)
            assertEquals("from there on it is as any other", 2, realigned)
        }

    @Test
    fun aFingerStopsAPageOnItsWayToItsTop() =
        runTest {
            val repair = repair()
            repair.onMoved(9_000)
            repair.onSentToTop()
            repair.onMoved(6_000)
            repair.onTouch(down = true)
            repair.onTouch(down = false)
            repair.onMoved(7_000)
            advanceTimeBy(1_000)
            assertEquals(2, realigned)
        }

    @Test
    fun aFingerOrAnotherPageEndsIt() =
        runTest {
            val repair = repair()
            repair.onMoved(900)
            repair.onTouch(down = true)
            advanceTimeBy(1_000)
            repair.onTouch(down = false)
            repair.onMoved(1_000)
            repair.onNewPage()
            advanceTimeBy(1_000)
            assertEquals(0, realigned)
        }

    @Test
    fun aPageCoveredBeforeThatIsRealignedOnceItIsBack() =
        runTest {
            val repair = repair()
            repair.onMoved(1_373)
            advanceTimeBy(100)
            repair.onHidden()
            advanceTimeBy(1_000)
            assertEquals("nothing draws it", 0, realigned)
            repair.onShown()
            advanceTimeBy(1_000)
            assertEquals(2, realigned)

            repair.onHidden()
            repair.onShown()
            advanceTimeBy(1_000)
            assertEquals("it has not moved since", 2, realigned)
        }
}
