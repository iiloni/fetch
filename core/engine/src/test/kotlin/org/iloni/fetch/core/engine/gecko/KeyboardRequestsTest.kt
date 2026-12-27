package org.iloni.fetch.core.engine.gecko

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession
import org.robolectric.RobolectricTestRunner

/** Which of a page's requests for the keyboard are heard. */
@RunWith(RobolectricTestRunner::class)
class KeyboardRequestsTest {
    private val heard = mutableListOf<String>()
    private val session = GeckoSession()
    private val requests =
        KeyboardRequests(
            object : GeckoSession.TextInputDelegate {
                override fun restartInput(
                    session: GeckoSession,
                    reason: Int,
                ) {
                    heard += "restart $reason"
                }

                override fun showSoftInput(session: GeckoSession) {
                    heard += "show"
                }

                override fun hideSoftInput(session: GeckoSession) {
                    heard += "hide"
                }
            },
        )

    @Test
    fun aPageGivenTheFocusBringsUpNoKeyboardUntilTheUserDoesSomethingToIt() {
        requests.showSoftInput(session)
        requests.hold()
        requests.showSoftInput(session)
        assertEquals(listOf("show"), heard)
        requests.onUserInput()
        requests.showSoftInput(session)
        assertEquals(listOf("show", "show"), heard)
    }

    @Test
    fun everythingElseIsHeardMeanwhile() {
        requests.hold()
        requests.restartInput(session, GeckoSession.TextInputDelegate.RESTART_REASON_FOCUS)
        requests.hideSoftInput(session)
        assertEquals(listOf("restart ${GeckoSession.TextInputDelegate.RESTART_REASON_FOCUS}", "hide"), heard)
    }
}
