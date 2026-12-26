package org.iloni.fetch.core.engine.gecko

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.DevConsoleBridge
import org.iloni.fetch.core.engine.DevConsoleEvent
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EvalResult
import org.iloni.fetch.core.engine.StorageArea
import org.iloni.fetch.core.engine.StorageChange
import org.iloni.fetch.core.engine.StorageOutcome
import org.iloni.fetch.core.engine.StorageRead
import org.iloni.fetch.core.engine.StoredValueRead
import org.iloni.fetch.core.engine.gecko.StorageMessages.word
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

/**
 * [DevConsoleBridge] through Fetch's built-in helper (`assets/extensions/devconsole`), as GeckoView tells an app nothing
 * of a page's console, requests or storage (ADR 0001).
 *
 * The helper is installed only while the console is on, anew each time and whenever its process has ended, so
 * none of an earlier run's listeners can be left. It opens one port to here, over which it is told to look
 * at a tab or to leave it. Which tab is a session's, the engine does not say: the helper asks to update every one, and
 * only the attached session allows it ([Extension.claim]).
 *
 * Methods run on the main thread.
 */
internal class DevConsoleHelper(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : DevConsoleBridge {
    /** The packaged extension, as far as the helper needs it. */
    interface Extension {
        /** Removes it, also one that an earlier run of the app has left installed. */
        suspend fun remove()

        /** Installs it, for [connection] to hear of its port. False when the engine would not. */
        suspend fun install(connection: Connection): Boolean

        /** Has [session] say that it is the one, when the extension asks each tab; or, with false, no longer. */
        fun claim(
            session: GeckoSession,
            isClaimed: Boolean,
        )
    }

    /** The extension's side of the port, as it comes and goes. */
    interface Connection {
        fun onConnect(send: (JSONObject) -> Unit)

        fun onMessage(message: Any)

        fun onDisconnect()
    }

    /** One collected [attach]. */
    private class Attachment(
        val id: Int,
        val session: GeckoSession,
        val tell: (DevConsoleEvent) -> Unit,
        val close: () -> Unit,
    ) {
        var isAttached = false
    }

    private var isEnabled = false

    /** Null until the engine has started. */
    private var extension: Extension? = null

    /** Null until known: Gecko keeps extensions, so one can be left by a run that ended before removing it. */
    private var isInstalled: Boolean? = null
    private val turns = Mutex()
    private var send: ((JSONObject) -> Unit)? = null
    private var current: Attachment? = null
    private var lastId = 0
    private val waiting = mutableMapOf<Int, CompletableDeferred<JSONObject?>>()

    /** The extension on its way out, until it says that no page has anything of it any more. */
    private var leaving: Leaving? = null

    private class Leaving(
        val id: Int,
        val send: (JSONObject) -> Unit,
    ) {
        val isDone = CompletableDeferred<Unit>()
    }

    /** The runtime is there: what was set before counts from now on. */
    fun start(runtime: GeckoRuntime) = start(BuiltIn(runtime.webExtensionController))

    fun start(extension: Extension) {
        this.extension = extension
        current?.let { extension.claim(it.session, true) }
        settle()
    }

    override fun setEnabled(enabled: Boolean) {
        isEnabled = enabled
        if (!enabled) current?.let(::close)
        settle()
    }

    /** Installs the extension or removes it, one after the other however quickly the setting changes. */
    private fun settle() {
        val extension = extension ?: return
        scope.launch {
            turns.withLock {
                if (isEnabled == isInstalled) return@withLock
                release()
                extension.remove()
                isInstalled = false
                if (!isEnabled) return@withLock
                isInstalled = extension.install(Port())
                if (isInstalled == false) current?.let(::close)
            }
        }
    }

    /**
     * Waits until pages have their own consoles back, which they could not have once the extension is gone. It is told
     * nothing more from here on, so whoever attaches meanwhile waits for the next one.
     */
    private suspend fun release() {
        val send = send ?: return
        this.send = null
        val leaving = Leaving(++lastId, send).also { leaving = it }
        send(detach(leaving.id))
        withTimeoutOrNull(RELEASE_MS) { leaving.isDone.await() }
        this.leaving = null
    }

    private fun detach(id: Int) = JSONObject().put("type", "detach").put("id", id)

    override fun attach(session: EngineSession): Flow<DevConsoleEvent> = attach(session.gecko)

    fun attach(session: GeckoSession): Flow<DevConsoleEvent> =
        callbackFlow {
            if (!isEnabled) {
                close()
                return@callbackFlow
            }
            val attachment = Attachment(++lastId, session, tell = { trySend(it) }, close = { close() })
            begin(attachment)
            awaitClose { end(attachment) }
        }.buffer(BUFFERED_EVENTS, BufferOverflow.DROP_OLDEST).flowOn(Dispatchers.Main.immediate)

    private fun begin(attachment: Attachment) {
        current?.let(::close)
        current = attachment
        extension?.claim(attachment.session, true)
        // One whose process ended while nothing was attached is installed only now that it is needed.
        settle()
        ask(attachment)
    }

    private fun ask(attachment: Attachment) {
        send?.invoke(JSONObject().put("type", "attach").put("id", attachment.id))
    }

    private fun end(attachment: Attachment) {
        if (current !== attachment) return
        current = null
        forgetQuestions()
        extension?.claim(attachment.session, false)
        send?.invoke(detach(attachment.id))
    }

    /** Has the flow end, which its collector did not ask for. */
    private fun close(attachment: Attachment) {
        end(attachment)
        attachment.close()
    }

    override suspend fun evaluate(
        session: EngineSession,
        code: String,
    ): EvalResult = evaluate(session.gecko, code)

    suspend fun evaluate(
        session: GeckoSession,
        code: String,
    ): EvalResult {
        if (!isAttachedTo(session)) return EvalResult.Unavailable
        val answer = question("evaluate") { put("code", code) }
        return if (answer.isFailure) EvalResult.TimedOut else DevConsoleMessages.evaluated(answer.getOrNull())
    }

    override suspend fun readResponseBody(requestId: String): CapturedText? =
        DevConsoleMessages.body(question("body") { put("request", requestId) }.getOrNull())

    private fun isAttachedTo(session: GeckoSession) = current?.takeIf { it.isAttached }?.session === session

    override suspend fun readStorage(
        session: EngineSession,
        area: StorageArea,
    ): StorageRead = readStorage(session.gecko, area)

    suspend fun readStorage(
        session: GeckoSession,
        area: StorageArea,
    ): StorageRead {
        if (!isAttachedTo(session)) return StorageRead.Unavailable
        val answer = askStorage("list", area) {}
        return if (answer.isFailure) StorageRead.TimedOut else StorageMessages.read(area, answer.getOrNull())
    }

    override suspend fun readStoredValue(
        session: EngineSession,
        document: String,
        area: StorageArea,
        name: String,
    ): StoredValueRead = readStoredValue(session.gecko, document, area, name)

    suspend fun readStoredValue(
        session: GeckoSession,
        document: String,
        area: StorageArea,
        name: String,
    ): StoredValueRead {
        if (!isAttachedTo(session)) return StoredValueRead.NoAnswer
        val answer = askStorage("value", area) { put("document", document).put("name", name) }
        // Questions still open as an attachment ends come to nothing too, with the page still there.
        if (answer.isFailure || !isAttachedTo(session)) return StoredValueRead.NoAnswer
        return StorageMessages.value(answer.getOrNull())
    }

    override suspend fun changeStorage(
        session: EngineSession,
        document: String,
        change: StorageChange,
    ): StorageOutcome = changeStorage(session.gecko, document, change)

    suspend fun changeStorage(
        session: GeckoSession,
        document: String,
        change: StorageChange,
    ): StorageOutcome {
        if (!isAttachedTo(session)) return StorageOutcome.Unavailable
        val answer =
            askStorage("change", change.area) {
                put("document", document).put("change", StorageMessages.change(change))
            }
        return StorageMessages.outcome(answer.getOrNull())
    }

    private suspend fun askStorage(
        action: String,
        area: StorageArea,
        fill: JSONObject.() -> Unit,
    ) = question("storage") { put("action", action).put("area", area.word).fill() }

    /** The extension's answer, which may be that there is none; a failure when it takes too long. */
    private suspend fun question(
        type: String,
        fill: JSONObject.() -> Unit,
    ): Result<JSONObject?> {
        val send = send ?: return Result.success(null)
        val ask = ++lastId
        val answer = CompletableDeferred<JSONObject?>()
        waiting[ask] = answer
        try {
            send(JSONObject().put("type", type).put("ask", ask).apply(fill))
            return withTimeoutOrNull(ANSWER_MS) { Result.success(answer.await()) }
                ?: Result.failure(TimedOutException())
        } finally {
            waiting -= ask
        }
    }

    private fun forgetQuestions() {
        val asked = waiting.values.toList()
        waiting.clear()
        asked.forEach { it.complete(null) }
    }

    private fun hear(message: JSONObject) {
        if (message.optString("type") == "answer") {
            waiting.remove(message.optInt("ask"))?.complete(message.optJSONObject("answer"))
            return
        }
        // What was still on its way from the session before is nobody's.
        val attachment = current?.takeIf { it.id == message.optInt("id") } ?: return
        when (message.optString("type")) {
            "attached" -> {
                attachment.isAttached = true
                attachment.tell(DevConsoleEvent.Attached)
            }

            "interrupted" -> {
                interrupt(attachment)
            }

            "navigated" -> {
                DevConsoleMessages.navigated(message)?.let(attachment.tell)
            }

            "console" -> {
                attachment.tell(DevConsoleMessages.logged(message))
            }

            "network" -> {
                attachment.tell(DevConsoleMessages.requested(message))
            }
        }
    }

    private fun interrupt(attachment: Attachment) {
        forgetQuestions()
        if (!attachment.isAttached) return
        attachment.isAttached = false
        attachment.tell(DevConsoleEvent.Interrupted)
    }

    private inner class Port : Connection {
        private var mine: ((JSONObject) -> Unit)? = null

        override fun onConnect(send: (JSONObject) -> Unit) {
            mine = send
            this@DevConsoleHelper.send = send
            current?.let(::ask)
        }

        override fun onMessage(message: Any) {
            if (mine == null || message !is JSONObject) return
            val leaving = leaving
            if (mine === leaving?.send) {
                if (message.optString("type") == "detached" &&
                    message.optInt("id") == leaving?.id
                ) {
                    leaving.isDone.complete(Unit)
                }
            } else if (mine === send) {
                hear(message)
            }
        }

        override fun onDisconnect() {
            if (mine != null && mine === leaving?.send) leaving?.isDone?.complete(Unit)
            // Also the end of one that was removed or has been replaced.
            if (mine == null || mine !== send) return
            send = null
            isInstalled = null
            forgetQuestions()
            val attachment = current ?: return
            if (attachment.isAttached) {
                interrupt(attachment)
                settle()
            } else {
                // It ended before it could begin, and would again.
                close(attachment)
            }
        }
    }

    private val EngineSession.gecko: GeckoSession get() = (this as GeckoEngineSession).session

    private class TimedOutException : Exception("The page has not answered")

    private class BuiltIn(
        private val controller: WebExtensionController,
    ) : Extension {
        private var installed: WebExtension? = null
        private val claims = mutableSetOf<GeckoSession>()

        override suspend fun remove() {
            installed = null
            try {
                val left = controller.list().await()?.firstOrNull { it.id == ID } ?: return
                controller.uninstall(left).await()
            } catch (e: Exception) {
                // Without its port it is idle, and it is looked for again.
                Log.w(LOG_TAG, "Could not remove the dev console helper", e)
            }
        }

        override suspend fun install(connection: Connection): Boolean =
            try {
                val extension = checkNotNull(controller.ensureBuiltIn(LOCATION, ID).await())
                // An extension cannot be given this one with its installation.
                controller.addOptionalPermissions(ID, arrayOf("userScripts"), emptyArray(), emptyArray()).await()
                installed = extension
                claims.forEach { listen(extension, it, true) }
                extension.setMessageDelegate(Messages(connection), NATIVE_APP)
                true
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Could not install the dev console helper", e)
                false
            }

        override fun claim(
            session: GeckoSession,
            isClaimed: Boolean,
        ) {
            if (isClaimed) claims += session else claims -= session
            installed?.let { listen(it, session, isClaimed) }
        }

        private fun listen(
            extension: WebExtension,
            session: GeckoSession,
            isClaimed: Boolean,
        ) = session.webExtensionController.setTabDelegate(extension, if (isClaimed) Claim else null)

        /** Lets the extension update the tab, which for what it asks (background.js) changes nothing. */
        private object Claim : WebExtension.SessionTabDelegate {
            override fun onUpdateTab(
                extension: WebExtension,
                session: GeckoSession,
                details: WebExtension.UpdateTabDetails,
            ): GeckoResult<AllowOrDeny> =
                if (details.url == null && details.active != true) GeckoResult.allow() else GeckoResult.deny()
        }

        private class Messages(
            private val connection: Connection,
        ) : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                // Its background page is the only one with a say here.
                if (port.sender.environmentType != WebExtension.MessageSender.ENV_TYPE_EXTENSION) {
                    port.disconnect()
                    return
                }
                port.setDelegate(
                    object : WebExtension.PortDelegate {
                        override fun onPortMessage(
                            message: Any,
                            port: WebExtension.Port,
                        ) = connection.onMessage(message)

                        override fun onDisconnect(port: WebExtension.Port) = connection.onDisconnect()
                    },
                )
                connection.onConnect(port::postMessage)
            }
        }
    }

    internal companion object {
        const val ID = "devconsole@fetch.iloni.org"
        const val LOCATION = "resource://android/assets/extensions/devconsole/"
        const val NATIVE_APP = "org.iloni.fetch.devconsole"
        const val BUFFERED_EVENTS = 256
        const val ANSWER_MS = 10_000L

        /** A little more than background.js itself waits for pages. */
        const val RELEASE_MS = 1_500L
        private const val LOG_TAG = "FetchDevConsole"
    }
}
