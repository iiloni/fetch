package org.iloni.fetch.core.engine.gecko

import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import org.mozilla.geckoview.GeckoSession

/**
 * What a page asks of the on-screen keyboard, passed on to [gecko], GeckoView's own way with it.
 *
 * A view that gets the focus asks for the keyboard at once if a field in its page had the focus before, as when the user
 * comes back to a tab. After [hold] that goes unheard, until the user does something to the page ([onUserInput]).
 */
internal class KeyboardRequests(
    private val gecko: GeckoSession.TextInputDelegate,
) : GeckoSession.TextInputDelegate {
    private var isHeld = false

    fun hold() {
        isHeld = true
    }

    fun onUserInput() {
        isHeld = false
    }

    override fun showSoftInput(session: GeckoSession) {
        if (!isHeld) gecko.showSoftInput(session)
    }

    // One by one: Kotlin's `by` leaves out what an interface of Java's has a default for, which is all of it.

    override fun restartInput(
        session: GeckoSession,
        reason: Int,
    ) = gecko.restartInput(session, reason)

    override fun hideSoftInput(session: GeckoSession) = gecko.hideSoftInput(session)

    override fun updateSelection(
        session: GeckoSession,
        selStart: Int,
        selEnd: Int,
        compositionStart: Int,
        compositionEnd: Int,
    ) = gecko.updateSelection(session, selStart, selEnd, compositionStart, compositionEnd)

    override fun updateExtractedText(
        session: GeckoSession,
        request: ExtractedTextRequest,
        text: ExtractedText,
    ) = gecko.updateExtractedText(session, request, text)

    override fun updateCursorAnchorInfo(
        session: GeckoSession,
        info: CursorAnchorInfo,
    ) = gecko.updateCursorAnchorInfo(session, info)
}
