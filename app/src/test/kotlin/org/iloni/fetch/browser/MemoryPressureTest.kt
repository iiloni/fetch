package org.iloni.fetch.browser

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@Suppress("DEPRECATION")
class MemoryPressureTest {
    @Test
    fun leavingTheScreenAsksForLessThanBeingShortOfMemory() {
        assertEquals(MemoryPressure.Hidden, MemoryPressure.of(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        for (level in listOf(
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
            // Lower numbers than UI_HIDDEN, but the device is short while Fetch is in use.
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
        )) {
            assertEquals("level $level", MemoryPressure.Low, MemoryPressure.of(level))
        }
        assertNull(MemoryPressure.of(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
    }
}
