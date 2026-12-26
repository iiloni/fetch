package org.iloni.fetch.core.engine.testing

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.DevConsoleBridge
import org.iloni.fetch.core.engine.DevConsoleEvent
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EvalResult

/** A dev console whose page the test plays: [tell] is what it does, and [answers] and [bodies] what it gives when asked. */
class FakeDevConsoleBridge : DevConsoleBridge {
    var isEnabled = false
        private set

    /** The session being looked at now. */
    var attached: EngineSession? = null
        private set

    /** Every session [attach] was collected for, in order. */
    val attachments = mutableListOf<EngineSession>()

    /** Whether attaching works at once. Without, the test says so with [DevConsoleEvent.Attached] itself. */
    var attachesAtOnce = true

    /** All code [evaluate] was given, in order. */
    val evaluated = mutableListOf<String>()

    /** What code comes to; anything else is [EvalResult.Unavailable]. */
    val answers = mutableMapOf<String, EvalResult>()

    /** Response bodies by their request's id. */
    val bodies = mutableMapOf<String, CapturedText>()

    private var events: ((DevConsoleEvent) -> Unit)? = null
    private var close: (() -> Unit)? = null

    override fun setEnabled(enabled: Boolean) {
        isEnabled = enabled
        if (!enabled) close?.invoke()
    }

    override fun attach(session: EngineSession): Flow<DevConsoleEvent> =
        callbackFlow {
            if (!isEnabled) {
                close()
                return@callbackFlow
            }
            close?.invoke()
            val mine: () -> Unit = { close() }
            close = mine
            events = { trySend(it) }
            attached = session
            attachments += session
            if (attachesAtOnce) trySend(DevConsoleEvent.Attached)
            awaitClose {
                // Another session may have taken over.
                if (close === mine) {
                    close = null
                    events = null
                    attached = null
                }
            }
        }

    /** The page of the [attached] session does this. */
    fun tell(event: DevConsoleEvent) = checkNotNull(events) { "No session is attached" }(event)

    override suspend fun evaluate(
        session: EngineSession,
        code: String,
    ): EvalResult {
        if (attached !== session) return EvalResult.Unavailable
        evaluated += code
        return answers[code] ?: EvalResult.Unavailable
    }

    override suspend fun readResponseBody(requestId: String): CapturedText? =
        if (attached ==
            null
        ) {
            null
        } else {
            bodies[requestId]
        }
}
