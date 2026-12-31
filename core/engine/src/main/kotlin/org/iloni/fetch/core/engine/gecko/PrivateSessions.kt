package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.WeakHashMap

/**
 * Keeps Gecko's private browsing from ending between two private sessions. Gecko ends it with the last private
 * page it has, and drops its cookies and the responses still arriving, downloads among them (FET-243). A new
 * session only has a page some 300 ms after it was opened, so one that closes meanwhile waits for it.
 *
 * Nothing waits while another private session has its page, nor when none is on its way: private browsing
 * is to end then, and at once. For the main thread.
 */
internal class PrivateSessions(
    private val scope: CoroutineScope,
    private val limitMs: Long = LIMIT_MS,
) {
    private val opening = weakSet()
    private val started = weakSet()
    private val waiting = mutableListOf<Waiting>()

    /** [session] was opened, or is about to be. Gecko has no page of it before [onStarted]. */
    fun onOpening(session: Any) {
        started -= session
        opening += session
    }

    /** Gecko has a page of [session], which holds private browsing from here on. More than one sign of it may come. */
    fun onStarted(session: Any) {
        if (!opening.remove(session)) return
        started += session
        endWaiting()
    }

    /** Nothing says any more that [session] is on its way. */
    fun onFailed(session: Any) {
        if (opening.remove(session) && opening.isEmpty()) endWaiting()
    }

    /**
     * Closes [session] with [end]: at once or, if it [mayWait] and has to, once the next one has its page. What is left
     * of its own is to [retire] until then.
     */
    fun close(
        session: Any,
        mayWait: Boolean,
        retire: () -> Unit,
        end: () -> Unit,
    ) {
        opening -= session
        started -= session
        if (mayWait && started.isEmpty() && opening.isNotEmpty()) {
            retire()
            waiting += Waiting(end)
            return
        }
        end()
        if (opening.isEmpty()) endWaiting()
    }

    private fun endWaiting() = waiting.toList().forEach(Waiting::end)

    /** A closed session, which [close] really closes. */
    private inner class Waiting(
        private val close: () -> Unit,
    ) {
        private val limit =
            scope.launch {
                delay(limitMs)
                end()
            }

        fun end() {
            if (!waiting.remove(this)) return
            limit.cancel()
            close()
        }
    }

    private companion object {
        /** A page that was closed must not live on because another never came up. */
        const val LIMIT_MS = 5_000L

        fun weakSet(): MutableSet<Any> = Collections.newSetFromMap(WeakHashMap())
    }
}
