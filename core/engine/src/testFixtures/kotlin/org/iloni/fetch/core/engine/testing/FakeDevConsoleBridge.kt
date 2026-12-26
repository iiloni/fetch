package org.iloni.fetch.core.engine.testing

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.DevConsoleBridge
import org.iloni.fetch.core.engine.DevConsoleEvent
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EvalResult
import org.iloni.fetch.core.engine.StorageArea
import org.iloni.fetch.core.engine.StorageChange
import org.iloni.fetch.core.engine.StorageOutcome
import org.iloni.fetch.core.engine.StorageRead
import org.iloni.fetch.core.engine.StoredCookie
import org.iloni.fetch.core.engine.StoredEntry
import org.iloni.fetch.core.engine.StoredItem
import org.iloni.fetch.core.engine.StoredValueRead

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

    /** What the page has stored. */
    val stored = StorageArea.entries.associateWith { mutableListOf<StoredEntry>() }

    /** The page that has it. A test that puts another in its place changes this, and tells of it. */
    var document = "document-1"

    /** Whether reading the storage gives something else than what is [stored]. */
    var storageRead: StorageRead? = null

    /** What comes of the changes, when that isn't what the browser would do. */
    var storageOutcome: StorageOutcome? = null

    /** The long values, by their item's name. */
    val storedValues = mutableMapOf<String, CapturedText>()

    /** All changes that were made or tried, in order. */
    val storageChanges = mutableListOf<StorageChange>()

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

    override suspend fun readStorage(
        session: EngineSession,
        area: StorageArea,
    ): StorageRead {
        if (attached !== session) return StorageRead.Unavailable
        return storageRead ?: StorageRead.Kept(document, HOST, stored.getValue(area).toList())
    }

    override suspend fun readStoredValue(
        session: EngineSession,
        document: String,
        area: StorageArea,
        name: String,
    ): StoredValueRead =
        when {
            attached !== session -> StoredValueRead.NoAnswer
            document != this.document -> StoredValueRead.Gone
            else -> storedValues[name]?.let(StoredValueRead::Found) ?: StoredValueRead.Deleted
        }

    override suspend fun changeStorage(
        session: EngineSession,
        document: String,
        change: StorageChange,
    ): StorageOutcome {
        if (attached !== session) return StorageOutcome.Unavailable
        if (document != this.document) return StorageOutcome.Gone
        storageChanges += change
        storageOutcome?.let { return it }
        val entries = stored.getValue(change.area)
        when (change) {
            is StorageChange.Put -> {
                val replaced = change.replaces?.let { old -> entries.indexOfFirst { it.isOneWith(old) } } ?: -1
                if (entries.withIndex().any { (index, it) -> index != replaced && it.isOneWith(change.entry) }) {
                    return StorageOutcome.Exists
                }
                if (replaced < 0) entries += change.entry else entries[replaced] = change.entry
            }

            is StorageChange.Delete -> {
                entries.removeAll { it.isOneWith(change.entry) }
            }

            is StorageChange.Clear -> {
                entries.clear()
            }
        }
        return StorageOutcome.Done
    }

    private fun StoredEntry.isOneWith(other: StoredEntry): Boolean =
        when (this) {
            is StoredItem -> {
                name == other.name
            }

            is StoredCookie -> {
                other is StoredCookie && name == other.name && domain == other.domain &&
                    isHostOnly == other.isHostOnly && path == other.path && isPartitioned == other.isPartitioned
            }
        }

    companion object {
        const val HOST = "example.com"
    }
}
