package org.mozilla.geckoview

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WindowSizeTest {
    /** GeckoView looks its own methods up by name as the call is queued, and throws if there is none. */
    @Test
    fun `the engine can still be told of a size before it has started`() {
        GeckoSession().expectSize(1080, 2336, toolbar = 452)
    }
}
