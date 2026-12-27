package org.iloni.fetch.ui.devconsole

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.core.engine.DevConsoleBridge
import org.iloni.fetch.core.engine.DevConsoleEvent
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EvalResult
import org.iloni.fetch.core.engine.StorageChange
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.window.EdgeWindowState
import org.iloni.fetch.ui.window.ScreenEdge

/** What the console can show of a page, in the order it is offered. */
internal enum class DevConsoleTab(
    @param:StringRes val label: Int,
) {
    Console(R.string.devconsole_tab_console),
    Network(R.string.devconsole_tab_network),
    Storage(R.string.devconsole_tab_storage),
}

/** How the console stands with the page. */
internal enum class DevConsoleStatus {
    Connecting,
    Attached,

    /** It ended by itself, or could not start ([DevConsoleBridge.attach]). */
    Ended,
}

/**
 * The dev console: whether it is open or parked, and what it has of the page in front, which it looks at only
 * meanwhile. It goes with the active tab, and takes nothing along from one to the next.
 *
 * Each of its tabs keeps what it shows by itself, the [console], the [network] and the [storage], and [hear] hands the
 * engine's events to them. All of it is in memory alone.
 */
@Stable
internal class DevConsoleState(
    private val bridge: DevConsoleBridge,
    isOpen: Boolean = false,
    isParked: Boolean = false,
    isAcross: Boolean = false,
    tab: DevConsoleTab = DevConsoleTab.Console,
) {
    var isOpen by mutableStateOf(isOpen)
        private set
    var isParked by mutableStateOf(isParked)
        internal set

    /** Moved to the other side than the one it opens at. */
    var isAcross by mutableStateOf(isAcross)
        internal set

    /** Which of its tabs is showing. All of them go on listening. */
    var tab by mutableStateOf(tab)
    var status by mutableStateOf(DevConsoleStatus.Connecting)
        private set

    /** Goes up as the user asks to try again. */
    var attempt by mutableIntStateOf(0)
        private set

    private val changes = Channel<Unit>(Channel.CONFLATED)
    val console = ConsoleLog { changes.trySend(Unit) }
    val network = NetworkLog { changes.trySend(Unit) }
    val storage = StorageState()

    /** Keeps what is there when another page takes the place of this one, in every tab. */
    var isPreserved: Boolean by console::isPreserved

    /** Goes up as it empties to turn to another page, or to none. */
    var turns by mutableIntStateOf(0)
        private set

    /** What it looks at, another one each time it turns to a page: an answer for the last has no place in the next. */
    private var target: Target? = null

    /** Its window, and what a Back gesture does to that, or to what is in it. */
    var window by mutableStateOf<EdgeWindowState?>(null)
        internal set
    internal lateinit var windowBack: BackPreview
    internal lateinit var innerBack: BackPreview
    internal lateinit var scope: CoroutineScope

    /** Whether the focus is in its window. */
    var hasFocus by mutableStateOf(false)
        internal set

    /** Whether it is in sight. */
    val isInFront: Boolean get() = isOpen && !isParked && window?.isAside == false

    /** How far down it covers the page from the top, in pixels. */
    val coversFromTop: Float
        get() = window?.takeIf { isInFront && it.edge == ScreenEdge.Top }?.bounds?.bottom ?: 0f

    fun isInFrontAt(edge: ScreenEdge): Boolean = isInFront && window?.edge == edge

    /** What Back does for it, before the page has it: closes what is open in it, or parks it. */
    fun backStep(): BackStep? =
        when {
            !isInFront -> null
            hasInnerStep -> BackStep(innerBack, ::closeInner)
            else -> BackStep(windowBack) { window?.parkFrom(windowBack) }
        }

    /** Whether there is something to close in the [tab] that is showing, which [closeInner] does. */
    private val hasInnerStep: Boolean
        get() =
            when (tab) {
                DevConsoleTab.Console -> console.isSearching
                DevConsoleTab.Network -> network.opened != null || network.isSearching
                DevConsoleTab.Storage -> storage.editor != null || storage.isSearching
            }

    private fun closeInner() =
        when (tab) {
            DevConsoleTab.Console -> console.endSearch()
            DevConsoleTab.Network -> if (network.opened != null) network.closeOpened() else network.endSearch()
            DevConsoleTab.Storage -> if (storage.editor != null) storage.closeEditor() else storage.endSearch()
        }

    fun open() {
        isOpen = true
        isParked = false
    }

    /** What its item in the menu does. */
    fun toggle() = if (isOpen && !isParked) close() else open()

    fun park() {
        if (isOpen) isParked = true
    }

    fun close() {
        isOpen = false
        isParked = false
    }

    fun retry() {
        attempt++
    }

    /** Looks at [session] until cancelled, or until the console ends by itself. */
    suspend fun follow(session: EngineSession?) {
        val target = session?.let { found -> target?.takeIf { it.session === found } ?: Target(found) }
        if (this.target !== target || target == null) wipe()
        this.target = target
        status = DevConsoleStatus.Connecting
        if (target == null) return
        var hasAttached = false
        // The engine hears of the switch in Settings a moment after the screen does.
        for (wait in RETRY_AFTER_MS) {
            bridge.attach(target.session).collect {
                if (it == DevConsoleEvent.Attached) hasAttached = true
                hear(it)
            }
            if (hasAttached) break
            delay(wait)
        }
        network.loseTrack()
        status = DevConsoleStatus.Ended
    }

    private fun hear(event: DevConsoleEvent) {
        when (event) {
            DevConsoleEvent.Attached -> {
                status = DevConsoleStatus.Attached
            }

            DevConsoleEvent.Interrupted -> {
                status = DevConsoleStatus.Connecting
                console.note(ConsoleItem.Note.Kind.ProcessEnded)
                network.loseTrack()
                storage.navigated()
            }

            is DevConsoleEvent.Navigated -> {
                console.navigated(event.url)
                network.navigated(event.url, event.documentRequestId, isPreserved)
                storage.navigated()
            }

            is DevConsoleEvent.Logged -> {
                console.log(event.entries, event.dropped)
            }

            is DevConsoleEvent.Requested -> {
                network.requested(event.entries)
            }
        }
    }

    /** Runs [code], which the user typed, in the page. */
    fun run(code: String) {
        val target = target ?: return
        console.ran(code)
        scope.launch {
            val result = bridge.evaluate(target.session, code)
            if (this@DevConsoleState.target !== target) return@launch
            when (result) {
                is EvalResult.Value -> console.answered(result.value, isThrown = false)
                is EvalResult.Thrown -> console.answered(result.error, isThrown = true)
                EvalResult.TimedOut -> console.note(ConsoleItem.Note.Kind.StillRunning)
                EvalResult.Unavailable -> console.note(ConsoleItem.Note.Kind.CannotRun)
            }
        }
    }

    /** Has what came back for the request with this [id], which the user opened. */
    suspend fun readBody(id: String) {
        val target = target ?: return
        val body = bridge.readResponseBody(id)
        if (this.target === target) network.answered(id, body)
    }

    /** Has what the page keeps in the storage's area right now. */
    suspend fun readStorage() {
        val target = target ?: return
        val turn = storage.turn
        val read = bridge.readStorage(target.session, storage.area)
        if (this.target === target) storage.took(read, turn)
    }

    /** Has all of a value that was too long for the list. */
    suspend fun readStored(editor: StorageEditor) {
        val target = target ?: return
        val entry = editor.original ?: return
        val read = bridge.readStoredValue(target.session, editor.document, editor.area, entry.name)
        if (this.target === target) editor.took(read)
    }

    fun saveStored(editor: StorageEditor) {
        if (!editor.canSave) return
        val entry = editor.entry(System.currentTimeMillis())
        change(editor, editor.document, StorageChange.Put(editor.area, entry, editor.original))
    }

    fun deleteStored(editor: StorageEditor) {
        val entry = editor.original?.takeIf { editor.canDelete } ?: return
        change(editor, editor.document, StorageChange.Delete(editor.area, entry))
    }

    /** Deletes all of what the user was asked about. */
    fun clearStorage() {
        val asked = storage.clearing ?: return
        storage.endClearing()
        change(null, asked.document, StorageChange.Clear(storage.area))
    }

    /** The change is for the page that [document] is. Its engine makes it in no other, and what comes of it is shown for no other. */
    private fun change(
        editor: StorageEditor?,
        document: String,
        change: StorageChange,
    ) {
        val target = target ?: return
        val turn = storage.turn
        editor?.begin()
        scope.launch {
            val outcome = bridge.changeStorage(target.session, document, change)
            if (this@DevConsoleState.target !== target) return@launch
            storage.refresh()
            if (editor != null || storage.turn == turn) storage.changed(editor, outcome)
        }
    }

    /** Shows what has come, a few times a second at most. */
    suspend fun publishChanges() {
        for (change in changes) {
            console.publish()
            network.publish()
            delay(PUBLISH_EVERY_MS)
        }
    }

    /** Closed and out of sight, it keeps nothing. */
    fun forget() {
        target = null
        wipe()
        forgetTyping()
        console.filter = ConsoleFilter.All
        network.filter = NetworkFilter.All
        storage.forget()
    }

    /** Forgets what the user typed. */
    fun forgetTyping() {
        console.forgetTyping()
        network.endSearch()
        storage.endSearch()
    }

    /** At once: what was one tab's is not to be seen in another. */
    private fun wipe() {
        turns++
        console.clear()
        console.publish()
        network.clear()
        network.publish()
        storage.wipe()
    }

    private class Target(
        val session: EngineSession,
    )

    companion object {
        val RETRY_AFTER_MS = listOf(100L, 300L, 700L, 1_500L)
        const val PUBLISH_EVERY_MS = 100L

        fun saver(bridge: DevConsoleBridge) =
            listSaver<DevConsoleState, Any>(
                save = { listOf(it.isOpen, it.isParked, it.isAcross, it.tab.name) },
                restore = { (isOpen, isParked, isAcross, tab) ->
                    DevConsoleState(
                        bridge = bridge,
                        isOpen = isOpen as Boolean,
                        isParked = isParked as Boolean,
                        isAcross = isAcross as Boolean,
                        tab = DevConsoleTab.entries.firstOrNull { it.name == tab } ?: DevConsoleTab.Console,
                    )
                },
            )
    }
}

/**
 * The dev console for the page of [session], while it [isOn] in Settings (null until that is known). Nothing of it runs
 * unless it is open or parked. [isPrivate] is whether private tabs are showing: what is typed there stays there.
 */
@Composable
internal fun rememberDevConsole(
    bridge: DevConsoleBridge,
    isOn: Boolean?,
    session: EngineSession?,
    isPrivate: Boolean,
): DevConsoleState {
    val state = rememberSaveable(bridge, saver = DevConsoleState.saver(bridge)) { DevConsoleState(bridge) }
    state.scope = rememberCoroutineScope()
    state.windowBack = rememberBackPreview()
    state.innerBack = rememberBackPreview()
    val runs = isOn == true && state.isOpen
    LaunchedEffect(state, isOn) { if (isOn == false) state.close() }
    LaunchedEffect(state, isPrivate) { state.forgetTyping() }
    LaunchedEffect(state, runs, session, state.attempt) {
        if (runs) {
            state.follow(session)
        } else {
            // Not while its window is still on its way out.
            snapshotFlow { state.window?.presence?.let { it.currentState || it.targetState } == true }.first { !it }
            state.forget()
        }
    }
    LaunchedEffect(state) { state.publishChanges() }
    return state
}
