package org.iloni.fetch.core.engine.gecko

import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession
import org.robolectric.RobolectricTestRunner
import java.lang.reflect.Proxy

/** Which of a page's requests for the keyboard are heard. */
@RunWith(RobolectricTestRunner::class)
class KeyboardRequestsTest {
    private val heard = mutableListOf<String>()
    private val session = GeckoSession()
    private val delegate = GeckoSession.TextInputDelegate::class.java
    private val requests =
        KeyboardRequests(
            Proxy.newProxyInstance(delegate.classLoader, arrayOf(delegate)) { _, method, _ ->
                heard += method.name
                null
            } as GeckoSession.TextInputDelegate,
        )

    @Test
    fun aPageGivenTheFocusBringsUpNoKeyboardUntilTheUserDoesSomethingToIt() {
        requests.showSoftInput(session)
        requests.hold()
        requests.showSoftInput(session)
        assertEquals(listOf("showSoftInput"), heard)
        requests.onUserInput()
        requests.showSoftInput(session)
        assertEquals(listOf("showSoftInput", "showSoftInput"), heard)
    }

    /** All that GeckoView's interface has, so that what a later one adds is not lost on the way. */
    @Test
    fun everythingElseIsHeardMeanwhile() {
        requests.hold()
        val others = delegate.methods.filter { it.name != "showSoftInput" }
        for (method in others) {
            val arguments =
                method.parameterTypes.map { type ->
                    when (type) {
                        GeckoSession::class.java -> session
                        ExtractedTextRequest::class.java -> ExtractedTextRequest()
                        ExtractedText::class.java -> ExtractedText()
                        CursorAnchorInfo::class.java -> CursorAnchorInfo.Builder().build()
                        else -> 0
                    }
                }
            method.invoke(requests, *arguments.toTypedArray())
        }
        assertEquals(others.map { it.name }, heard)
    }
}
