package org.iloni.fetch.core.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Something a page waits on until the user answers: a prompt or a permission. It is answered
 * exactly once. The first answer wins and later ones do nothing, so a dialog, a closing tab
 * and the engine withdrawing the request can race without answering the page twice or never.
 *
 * Every subclass can be [dismissed][dismiss], which answers it the way closing the dialog
 * would (Cancel, Deny).
 *
 * Methods must be called on the main thread.
 */
abstract class EngineRequest internal constructor(
    private val onDismiss: () -> Unit,
) {
    var isComplete: Boolean = false
        private set

    /** Set by the queue holding the request, to drop it once it is answered. */
    internal var onComplete: (() -> Unit)? = null

    /** Answers as closing the dialog would. */
    fun dismiss() = complete(onDismiss)

    /** Runs [answer] if nothing has answered yet. */
    protected fun complete(answer: () -> Unit) {
        if (isComplete) return
        isComplete = true
        try {
            answer()
        } finally {
            onComplete?.invoke()
            onComplete = null
        }
    }

    /**
     * Ends the request without answering: a newer version of the same question replaced it
     * ([EngineRequestQueue.replace]) and will answer for both.
     */
    internal fun retire() {
        isComplete = true
        onComplete = null
    }
}

/**
 * A session's unanswered requests, oldest first. The UI shows [current] and answers it; the
 * next one follows. [dismissAll] answers everything left, for a page whose process died, and
 * [close] does too and keeps answering, for a session that is closing, so the engine is never
 * left waiting on a dialog nobody will see.
 */
class EngineRequestQueue<T : EngineRequest> {
    private val pending = ArrayDeque<T>()
    private val mutableCurrent = MutableStateFlow<T?>(null)
    private var closed = false

    /** The oldest unanswered request, or null. */
    val current: StateFlow<T?> = mutableCurrent.asStateFlow()

    val size: Int get() = pending.size

    /**
     * Queues [request]; it leaves the queue once answered. An answered request is ignored,
     * and a closed queue dismisses it at once.
     */
    fun add(request: T) {
        if (request.isComplete) return
        if (closed) {
            request.dismiss()
            return
        }
        request.onComplete = { remove(request) }
        pending.addLast(request)
        publish()
    }

    /**
     * Puts [replacement] where [old] was, without answering [old]: the engine updated the
     * question (a `<select>` whose options changed). Queued at the end if [old] already left.
     */
    fun replace(
        old: T,
        replacement: T,
    ) {
        val index = pending.indexOf(old)
        if (index < 0) {
            add(replacement)
            return
        }
        old.retire()
        if (replacement.isComplete) {
            pending.removeAt(index)
        } else {
            replacement.onComplete = { remove(replacement) }
            pending[index] = replacement
        }
        publish()
    }

    /**
     * Dismisses every pending request, oldest first, including any a dismissal leads the
     * engine to ask while this runs.
     */
    fun dismissAll() {
        while (pending.isNotEmpty()) {
            val first = pending.first()
            first.dismiss()
            // Already answered requests leave on their own; this only guards against a stuck one.
            if (pending.firstOrNull() === first) pending.removeFirst()
        }
        publish()
    }

    /** Dismisses everything now and every request added from now on. */
    fun close() {
        closed = true
        dismissAll()
    }

    private fun remove(request: T) {
        pending.remove(request)
        publish()
    }

    private fun publish() {
        mutableCurrent.value = pending.firstOrNull()
    }
}
