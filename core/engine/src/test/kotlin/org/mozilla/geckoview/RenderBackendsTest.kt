package org.mozilla.geckoview

import org.iloni.fetch.core.engine.EngineSettings
import org.iloni.fetch.core.engine.gecko.GeckoBrowserEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RenderBackendsTest {
    @Test
    fun theEngineStartsWithARenderBackendForEveryPage() {
        val settings = GeckoBrowserEngine.runtimeSettings(EngineSettings())

        assertEquals(0, settings.prefsMap[RENDER_BACKEND_THREADS])
    }
}
