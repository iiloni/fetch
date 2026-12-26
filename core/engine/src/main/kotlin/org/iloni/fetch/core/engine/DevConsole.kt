package org.iloni.fetch.core.engine

import kotlinx.coroutines.flow.Flow

/**
 * What a page logs, asks the network for and stores, for the dev console (docs/code/devconsole.md). One session
 * is looked at at a time, and only while its [attach] is collected: before, after and with the console turned
 * off, no page runs or carries anything of it.
 *
 * Everything here but the shapes is the page's word, or its servers': text to show, never to run, open or
 * trust. It can hold sign-in headers, cookies and what the user typed, so it is kept in memory alone, never
 * logged or stored, and gone with the attachment. That goes for private sessions as for regular ones.
 *
 * Main thread only.
 */
interface DevConsoleBridge {
    /**
     * Whether the console can be used at all. Turning it off ends the attachment and removes all of it from
     * the engine. Remembered until the engine starts; never starts it.
     */
    fun setEnabled(enabled: Boolean)

    /**
     * Looks at [session] for as long as the flow is collected. What came before is not told: reload the page
     * for all of it ([EngineSession.reload]). Attaching to a session takes over from the one before.
     *
     * Ends by itself when the console is off, when another session is attached, or when the engine does not
     * let it start. A collector that cannot keep up loses the oldest events, so keep what is shown bounded
     * and collect without waiting.
     */
    fun attach(session: EngineSession): Flow<DevConsoleEvent>

    /**
     * Runs [code], which must be what the user typed and nothing else, in the page [session] shows, as the page's own
     * scripts run. An expression may `await`. Needs an attachment to [session].
     */
    suspend fun evaluate(
        session: EngineSession,
        code: String,
    ): EvalResult

    /**
     * What came back for the request with this [id][NetworkEntry.id], while its [NetworkEntry.hasResponseBody] and the
     * attachment last. Null when there is none, or none any more: the oldest go once they come to 4 MB.
     */
    suspend fun readResponseBody(requestId: String): CapturedText?

    /** What the page [session] shows has in [area] right now. Needs an attachment to [session], as do the two below. */
    suspend fun readStorage(
        session: EngineSession,
        area: StorageArea,
    ): StorageRead

    /** The value of the item called [name] in the [area] of the page [document], up to 64 KB. Null when either is gone. */
    suspend fun readStoredValue(
        session: EngineSession,
        document: String,
        area: StorageArea,
        name: String,
    ): CapturedText?

    /**
     * Makes a [change] the user asked for, in the very page they were looking at: [document] is the one from
     * [StorageRead.Kept]. If another has taken its place, nothing is changed.
     */
    suspend fun changeStorage(
        session: EngineSession,
        document: String,
        change: StorageChange,
    ): StorageOutcome
}

sealed interface DevConsoleEvent {
    /** Whatever the page does from here on is told. Comes again when that had been [Interrupted]. */
    data object Attached : DevConsoleEvent

    /**
     * The page's process or the console's own has ended, and with it every request under way. It attaches
     * again by itself.
     */
    data object Interrupted : DevConsoleEvent

    /**
     * Another document took the page's place, or came back from the history: [url] is its address. Its own
     * request came before this, as [documentRequestId], and so may what it logged first have come after it. None
     * when it was not asked for, as when going back. Not told for a move within the document.
     */
    data class Navigated(
        val url: String,
        val documentRequestId: String?,
    ) : DevConsoleEvent

    /** What was logged, the oldest first, and how many more were [dropped] as they came too fast. */
    data class Logged(
        val entries: List<ConsoleEntry>,
        val dropped: Int = 0,
    ) : DevConsoleEvent

    /**
     * Requests that began or changed, each as it is now: replace the one with the same [NetworkEntry.id]. With more than
     * 300 under way the oldest are not followed to their end, so keep no more than the newest 300.
     */
    data class Requested(
        val entries: List<NetworkEntry>,
    ) : DevConsoleEvent
}

enum class ConsoleLevel { Debug, Log, Info, Warning, Error }

data class ConsoleEntry(
    val level: ConsoleLevel,
    /** Milliseconds since the epoch. */
    val time: Long,
    /** What was logged, one after the other; errors nobody caught and blocked content come as text and error. */
    val values: List<ConsoleValue>,
    val action: ConsoleAction = ConsoleAction.Message,
    /** The line it came from, as `https://example.com/app.js:12:5`, when the engine knows. */
    val source: String? = null,
    /** The origin of the frame it came from; null for the page itself. */
    val frame: String? = null,
)

enum class ConsoleAction {
    Message,

    /** Those that follow belong under this one, until [GroupEnd]. */
    Group,
    GroupEnd,

    /** The page asked for an empty console. */
    Clear,
}

/**
 * A value as it was when it was logged. [text] is all of a plain one, and sums up one that has [properties]. Depth, number and length are
 * limited, so what is here can be less than there was: [omitted] counts the properties left out.
 */
data class ConsoleValue(
    val kind: Kind,
    val text: String,
    val properties: List<Property> = emptyList(),
    val omitted: Int = 0,
) {
    enum class Kind {
        Undefined,
        Null,
        Boolean,
        Number,
        String,
        Symbol,
        Function,
        Object,
        Array,

        /** With its stack, when it has one. */
        Error,

        /** Part of the document, as `div#main.wide`. */
        Node,

        /** A property that would run the page's code to be read, so it was not. */
        Getter,

        /** An object that contains itself. */
        Circular,
    }

    data class Property(
        val name: String,
        val value: ConsoleValue,
    )
}

/** One request, or one address of it when it was redirected. */
data class NetworkEntry(
    val id: String,
    val url: String,
    val method: String,
    val type: ResourceType,
    /** When it began, in milliseconds since the epoch. */
    val startedAt: Long,
    val status: NetworkStatus = NetworkStatus.Pending,
    /** The HTTP status, as soon as there is one. */
    val statusCode: Int? = null,
    /** As the server sent it, such as `HTTP/2 200 OK`. */
    val statusLine: String? = null,
    /** Whether it comes from a frame in the page. */
    val isFromFrame: Boolean = false,
    val isFromCache: Boolean = false,
    /** The response's type, without its parameters. */
    val mimeType: String? = null,
    val requestHeaders: List<HttpHeader> = emptyList(),
    val responseHeaders: List<HttpHeader> = emptyList(),
    /** What was sent, up to 16 KB; a form as `name=value&name=value`. */
    val payload: CapturedText? = null,
    /** Bytes sent and received once it is over, as far as the engine or the server says; often null. */
    val requestSize: Long? = null,
    val responseSize: Long? = null,
    /** Milliseconds from asking to the first of the answer. */
    val waitedMs: Long? = null,
    val durationMs: Long? = null,
    /** Whether [DevConsoleBridge.readResponseBody] has something for it. */
    val hasResponseBody: Boolean = false,
)

sealed interface NetworkStatus {
    data object Pending : NetworkStatus

    /** It was answered, whatever the answer's status. */
    data object Done : NetworkStatus

    /** Another entry goes on at [url]. */
    data class Redirected(
        val url: String,
    ) : NetworkStatus

    /** Tracking Protection stopped it. */
    data object BlockedAsTracker : NetworkStatus

    /** The page gave up on it, or the ad blocker stopped it: the engine tells the two apart for nobody. */
    data object Cancelled : NetworkStatus

    /** The engine's name for what went wrong, such as `NS_ERROR_CONNECTION_REFUSED`. */
    data class Failed(
        val error: String,
    ) : NetworkStatus
}

enum class ResourceType { Document, Frame, Script, Stylesheet, Fetch, Image, Media, Font, WebSocket, Ping, Other }

data class HttpHeader(
    val name: String,
    val value: String,
)

/** Text that may have been [cut short][isCut]. */
data class CapturedText(
    val text: String,
    val isCut: Boolean = false,
)

sealed interface EvalResult {
    data class Value(
        val value: ConsoleValue,
    ) : EvalResult

    /** The code threw, or is no JavaScript. */
    data class Thrown(
        val error: ConsoleValue,
    ) : EvalResult

    /** It is still running: the page may be busy, or waits for something. */
    data object TimedOut : EvalResult

    /** There is no web page to run it in, or none that is attached. */
    data object Unavailable : EvalResult
}
