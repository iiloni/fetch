package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AdBlockerPopupsTest {
    private val isOff = MutableStateFlow<Boolean?>(false)
    private var site = "example.com"
    private var reloads = 0

    @Test
    fun theTitleSaysWhetherItIsOff() {
        assertEquals(true, isOffIn("uBlock Origin (off)"))
        assertEquals(false, isOffIn("uBlock Origin (0)"))
        assertEquals(false, isOffIn("uBlock Origin (1.2k)"))
    }

    @Test
    fun anyOtherTitleSaysNothing() {
        assertNull(isOffIn(null))
        assertNull(isOffIn("uBlock Origin"))
        assertNull(isOffIn("uBlock Origin (!)"))
        assertNull(isOffIn("uBlock Origin ()"))
    }

    @Test
    fun theFirstWordReloadsNothing() =
        runTest {
            isOff.value = true
            watch()
            assertEquals(0, reloads)
        }

    @Test
    fun eachChangeReloadsThePage() =
        runTest {
            watch()
            change(true)
            assertEquals(1, reloads)
            change(false)
            assertEquals(2, reloads)
        }

    @Test
    fun aChangeTakenBackAtOnceReloadsNothing() =
        runTest {
            watch()
            isOff.value = true
            advanceTimeBy(100)
            change(false)
            assertEquals(0, reloads)
        }

    @Test
    fun anotherSiteWithAnotherChoiceIsNoChange() =
        runTest {
            watch()
            site = "example.org"
            change(true)
            assertEquals(0, reloads)
            change(false)
            assertEquals(1, reloads)
        }

    private fun TestScope.watch() {
        backgroundScope.launch { reloadOnChange(isOff, { site }, { reloads++ }) }
        settle()
    }

    private fun TestScope.change(to: Boolean) {
        isOff.value = to
        settle()
    }

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
    }
}
