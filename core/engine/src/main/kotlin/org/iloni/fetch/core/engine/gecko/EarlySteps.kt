package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Holds Back and Forward while a restored page is on its way ([isAwaited]): Gecko now and then drops a step that comes
 * as it takes that page up. Each is taken once, when the page is there ([release]), or after [WAIT_MS]: a page whose
 * server does not answer is one the user must be able to leave.
 */
internal class EarlySteps(
    private val scope: CoroutineScope,
    private val isAwaited: () -> Boolean,
) {
    private val waiting = mutableListOf<() -> Unit>()
    private var limit: Job? = null

    /** Takes [step] now, or once it is safe to. */
    fun take(step: () -> Unit) {
        if (!isAwaited()) return step()
        waiting += step
        if (limit == null) {
            limit =
                scope.launch {
                    delay(WAIT_MS)
                    release()
                }
        }
    }

    fun release() {
        val steps = waiting.toList()
        drop()
        steps.forEach { it() }
    }

    /** The user has asked for something else since. */
    fun drop() {
        waiting.clear()
        limit?.cancel()
        limit = null
    }

    companion object {
        const val WAIT_MS = 1_000L
    }
}
