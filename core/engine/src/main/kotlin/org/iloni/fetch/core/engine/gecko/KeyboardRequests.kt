package org.iloni.fetch.core.engine.gecko

import org.mozilla.geckoview.GeckoSession

/**
 * What a page asks of the on-screen keyboard, passed on to [gecko], GeckoView's own way with it.
 *
 * A view that gets the focus asks for the keyboard at once if a field in its page had the focus before, as when the user
 * comes back to a tab. After [hold] that goes unheard, until the user does something to the page ([onUserInput]).
 */
internal class KeyboardRequests(
    private val gecko: GeckoSession.TextInputDelegate,
) : GeckoSession.TextInputDelegate by gecko {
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
}
