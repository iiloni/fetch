package org.iloni.fetch.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Previews put aside for later ([LinkPeeks.park]): one in regular browsing and one in private browsing, each only
 * ever [shown] in its own. Unlike an open one, a parked preview is over no tab: it stays as the user goes from
 * tab to tab. It is not saved, and a private one goes with private browsing.
 *
 * Its page stays as it is, silent and hidden as far as it can tell: the engine has its scripts stand still, as for a
 * tab in the background, until it is back. Only when memory is short does it close, to load
 * again from its state when it is brought back ([giveMemoryBack]).
 */
internal class ParkedPeeks(
    private val scope: CoroutineScope,
) {
    private val slots = mutableMapOf<Boolean, LinkPeek>()

    /** Whether the browsing mode on screen is the private one. */
    var isPrivate = false
        private set

    private val mutableShown = MutableStateFlow<LinkPeek?>(null)
    val shown: StateFlow<LinkPeek?> = mutableShown.asStateFlow()

    /** The browsing mode on screen is the private one, or not. */
    fun onModeShown(isPrivate: Boolean) {
        this.isPrivate = isPrivate
        publish()
    }

    /** Has [peek] wait in the place of the one before it, which is returned for the caller to close. */
    fun put(peek: LinkPeek): LinkPeek? {
        val before = slots.put(peek.isPrivate, peek)
        before?.settling?.cancel()
        peek.settling =
            scope.launch {
                delay(LinkPeeks.LEAVING_MS)
                // Neither end nor silence a call: the page would have no way to say so.
                peek.session.state.first { !it.isCapturing }
                peek.session.setShelved(true)
                peek.isSettled = true
            }
        publish()
        return before
    }

    /** Hands over the one [shown], as it is, to whoever brings it back or closes it. */
    fun takeShown(): LinkPeek? = take(isPrivate)

    /** The one waiting in private browsing or in regular browsing, [shown] or not. */
    fun of(isPrivate: Boolean): LinkPeek? = slots[isPrivate]

    fun take(isPrivate: Boolean): LinkPeek? {
        val taken = slots.remove(isPrivate) ?: return null
        taken.settling?.cancel()
        publish()
        return taken
    }

    /** Closes the pages of those that can wait without one, keeping their state. */
    suspend fun giveMemoryBack() {
        for (peek in slots.values.toList()) {
            peek.picture = null
            if (!maySuspend(peek)) continue
            val snapshot = peek.session.snapshot() ?: continue
            // It may have been brought back meanwhile, or have begun something.
            if (!maySuspend(peek)) continue
            peek.snapshot = snapshot
            peek.following?.cancel()
            peek.session.close()
        }
    }

    /** As for a tab in the background: nothing the user would lose is under way. */
    private fun maySuspend(peek: LinkPeek): Boolean {
        val page = peek.session.state.value
        return slots[peek.isPrivate] === peek &&
            peek.isSettled &&
            peek.snapshot == null &&
            !page.isLoading &&
            !page.media.isActive &&
            !page.isCapturing &&
            peek.session.prompt.value == null &&
            peek.session.permissionRequest.value == null
    }

    private fun publish() {
        mutableShown.value = slots[isPrivate]
    }
}
