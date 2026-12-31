package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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

    /** What closes the sessions that wait. */
    private val waiting = mutableListOf<() -> Unit>()
    private var limit: Job? = null

    /** [session] was opened. Gecko has no page of it before [onStarted]. */
    fun onOpening(session: Any) {
        started -= session
        opening += session
    }

    /** Gecko has a page of [session], which holds private browsing from here on. */
    fun onStarted(session: Any) {
        if (!opening.remove(session)) return
        started += session
        endWaiting()
    }

    /** Closes [session] with [end], at once or, after [quiet], when the next one has its page. */
    fun close(
        session: Any,
        quiet: () -> Unit,
        end: () -> Unit,
    ) {
        opening -= session
        started -= session
        if (started.isNotEmpty() || opening.isEmpty()) {
            end()
            endWaiting()
            return
        }
        quiet()
        waiting += end
        if (limit == null) {
            limit =
                scope.launch {
                    delay(limitMs)
                    limit = null
                    endWaiting()
                }
        }
    }

    private fun endWaiting() {
        limit?.cancel()
        limit = null
        val ends = waiting.toList()
        waiting.clear()
        ends.forEach { it() }
    }

    private companion object {
        /** A page that was closed must not live on because another never came up. */
        const val LIMIT_MS = 10_000L

        fun weakSet(): MutableSet<Any> = Collections.newSetFromMap(WeakHashMap())
    }
}
