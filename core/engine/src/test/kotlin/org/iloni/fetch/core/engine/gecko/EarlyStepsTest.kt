package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Back and Forward asked for before a restored page is there. */
@OptIn(ExperimentalCoroutinesApi::class)
class EarlyStepsTest {
    private val taken = mutableListOf<String>()
    private var isAwaited = true

    private fun test(block: TestScope.(EarlySteps) -> Unit) =
        runTest { block(EarlySteps(backgroundScope) { isAwaited }) }

    private fun TestScope.passes(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun withThePageThereAStepIsTakenAtOnce() =
        test {
            isAwaited = false
            it.take { taken += "back" }
            assertEquals(listOf("back"), taken)
        }

    @Test
    fun anEarlyStepWaitsForThePageAndIsTakenOnce() =
        test {
            it.take { taken += "back" }
            assertEquals(emptyList<String>(), taken)

            isAwaited = false
            it.release()
            it.release()
            passes(EarlySteps.WAIT_MS * 2)
            assertEquals(listOf("back"), taken)
        }

    @Test
    fun severalAreTakenInTheirOrder() =
        test {
            it.take { taken += "back" }
            it.take { taken += "forward" }
            it.release()
            assertEquals(listOf("back", "forward"), taken)
        }

    @Test
    fun aPageThatDoesNotComeHoldsItOnlyForAWhile() =
        test {
            it.take { taken += "back" }
            passes(EarlySteps.WAIT_MS - 1)
            assertEquals(emptyList<String>(), taken)
            passes(1)
            assertEquals(listOf("back"), taken)

            it.take { taken += "again" }
            passes(EarlySteps.WAIT_MS)
            assertEquals(listOf("back", "again"), taken)
        }

    @Test
    fun whatTheUserAsksForInsteadDropsIt() =
        test {
            it.take { taken += "back" }
            it.drop()
            it.release()
            passes(EarlySteps.WAIT_MS * 2)
            assertEquals(emptyList<String>(), taken)
        }
}
