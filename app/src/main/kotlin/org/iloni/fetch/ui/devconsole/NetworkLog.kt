package org.iloni.fetch.ui.devconsole

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.iloni.fetch.core.engine.CapturedText
import org.iloni.fetch.core.engine.NetworkEntry
import org.iloni.fetch.core.engine.NetworkStatus
import org.iloni.fetch.core.engine.ResourceType

/** One row of the Network tab. */
@Immutable
internal sealed interface NetworkItem {
    val id: String

    /** A request as it was last told of. */
    data class Request(
        val entry: NetworkEntry,
        /** Nothing more will be told of it, though it had not ended. */
        val isLost: Boolean = false,
    ) : NetworkItem {
        override val id: String get() = entry.id
        val address: RequestAddress by lazy { requestAddress(entry.url) }
        val isPending: Boolean get() = entry.status == NetworkStatus.Pending && !isLost

        /** Whether the page did not get what it asked for. One that was called off is none: pages do that all the time. */
        val isError: Boolean
            get() =
                entry.status is NetworkStatus.Failed || entry.status == NetworkStatus.BlockedAsTracker ||
                    (entry.statusCode ?: 0) >= FIRST_ERROR
    }

    /** Another document took the page's place, at [url]. */
    data class Navigated(
        override val id: String,
        val url: String,
    ) : NetworkItem

    private companion object {
        const val FIRST_ERROR = 400
    }
}

internal enum class NetworkFilter { All, Fetch, Documents, Code, Media, Errors }

/** What is shown of an open request. */
internal enum class NetworkSection { Summary, Headers, Payload, Response }

/** What came back for a request, once it has been asked for. */
@Immutable
internal sealed interface ResponseBody {
    data class Kept(
        val body: CapturedText,
    ) : ResponseBody

    /** It had to make room for others. */
    data object Gone : ResponseBody
}

/**
 * What the Network tab shows of one page: its newest [MAX_ITEMS] requests in the order they began, in memory alone. As with
 * [ConsoleLog], they are kept as they come and shown when [publish] is called; [onChange] is told that there is something to.
 */
@Stable
internal class NetworkLog(
    private val onChange: () -> Unit,
) : ListSearch {
    var items by mutableStateOf<List<NetworkItem>>(emptyList())
        private set
    var errors by mutableIntStateOf(0)
        private set
    var filter by mutableStateOf(NetworkFilter.All)
    override var query by mutableStateOf("")
    override var isSearching by mutableStateOf(false)
        private set
    val place = ListPlace()

    /** The request whose details are open. It stays while they are, even once the list has let go of it. */
    var opened by mutableStateOf<NetworkItem.Request?>(null)
        private set
    var section by mutableStateOf(NetworkSection.Summary)

    /** Of the [opened] request; null until it is known. */
    var body by mutableStateOf<ResponseBody?>(null)
        private set

    /** Whether JSON is laid out to be read, rather than as it was sent. */
    var isFormatted by mutableStateOf(true)

    private val kept = LinkedHashMap<String, NetworkItem>()

    /** Those no longer kept, of which more may be told: they must not come back as new ones. */
    private val letGo = LinkedHashSet<String>()
    private var navigations = 0

    fun requested(entries: List<NetworkEntry>) {
        // Those told of at once come in the order they last changed.
        for (entry in entries.sortedBy { it.startedAt }) {
            if (entry.id !in letGo) kept[entry.id] = NetworkItem.Request(entry)
        }
        trim()
        onChange()
    }

    /**
     * Another document took the page's place, at [url], by the request [documentId] if by any. What it had asked for by then
     * is its own; the rest goes, unless it [isPreserved].
     */
    fun navigated(
        url: String,
        documentId: String?,
        isPreserved: Boolean,
    ) {
        val (own, before) = kept.values.partition(belongingTo(documentId))
        kept.clear()
        if (isPreserved) {
            before.associateByTo(kept) { it.id }
            val note = NetworkItem.Navigated("navigated-${++navigations}", visibleText(url))
            kept[note.id] = note
        } else {
            before.forEach(::letGo)
            place.follows = true
        }
        own.associateByTo(kept) { it.id }
        trim()
        onChange()
    }

    private fun belongingTo(documentId: String?): (NetworkItem) -> Boolean {
        val document = (kept[documentId] as? NetworkItem.Request)?.entry ?: return { false }
        val hops = mutableSetOf(document.id)
        var url = document.url
        for (item in kept.values.reversed()) {
            val entry = (item as? NetworkItem.Request)?.entry ?: continue
            if (entry.type == ResourceType.Document && (entry.status as? NetworkStatus.Redirected)?.url == url) {
                hops += entry.id
                url = entry.url
            }
        }
        // It can ask for more as soon as it begins to arrive, which is before it is told of.
        val arrived = document.waitedMs?.let { document.startedAt + it }
        return { item ->
            val entry = (item as? NetworkItem.Request)?.entry
            val isSince = arrived != null && entry != null && entry.startedAt >= arrived
            // A ping is the last page's goodbye.
            item.id in hops || (isSince && entry.type != ResourceType.Ping)
        }
    }

    /** Nothing more is told of what is under way. */
    fun loseTrack() {
        kept.replaceAll { _, item ->
            if (item is NetworkItem.Request && item.isPending) item.copy(isLost = true) else item
        }
        onChange()
    }

    /** What is shown with this [filter] and [query]. */
    fun shown(): List<NetworkItem> {
        val query = query.trim()
        if (filter == NetworkFilter.All && query.isEmpty()) return items
        return items.filter { item ->
            when (item) {
                is NetworkItem.Navigated -> query.isEmpty()
                is NetworkItem.Request -> filter.takes(item) && item.entry.url.contains(query, ignoreCase = true)
            }
        }
    }

    fun open(request: NetworkItem.Request) {
        opened = request
        section = NetworkSection.Summary
        body = null
    }

    fun closeOpened() {
        opened = null
        body = null
    }

    /** What came back for the request with this [id] is [text], or not there any more. */
    fun answered(
        id: String,
        text: CapturedText?,
    ) {
        if (opened?.id == id) body = text?.let(ResponseBody::Kept) ?: ResponseBody.Gone
    }

    override fun startSearch() {
        isSearching = true
    }

    override fun endSearch() {
        isSearching = false
        query = ""
    }

    /** Empties the list, and closes what is open of it. */
    fun clear() {
        kept.values.forEach(::letGo)
        kept.clear()
        closeOpened()
        place.follows = true
        onChange()
    }

    /** Shows what has come. */
    fun publish() {
        items = kept.values.toList()
        errors = items.count { it is NetworkItem.Request && it.isError }
        opened?.let { opened = kept[it.id] as? NetworkItem.Request ?: it }
    }

    private fun trim() {
        while (kept.size > MAX_ITEMS) {
            val oldest = kept.values.first()
            kept -= oldest.id
            letGo(oldest)
        }
    }

    private fun letGo(item: NetworkItem) {
        if (item !is NetworkItem.Request) return
        letGo += item.id
        if (letGo.size > MAX_LET_GO) letGo -= letGo.first()
    }

    companion object {
        const val MAX_ITEMS = 300
        const val MAX_LET_GO = 1_000
    }
}

private fun NetworkFilter.takes(request: NetworkItem.Request): Boolean =
    when (this) {
        NetworkFilter.All -> {
            true
        }

        NetworkFilter.Errors -> {
            request.isError
        }

        else -> {
            this ==
                when (request.entry.type) {
                    ResourceType.Fetch, ResourceType.WebSocket, ResourceType.Ping -> NetworkFilter.Fetch
                    ResourceType.Document, ResourceType.Frame -> NetworkFilter.Documents
                    ResourceType.Script, ResourceType.Stylesheet -> NetworkFilter.Code
                    ResourceType.Image, ResourceType.Media, ResourceType.Font -> NetworkFilter.Media
                    ResourceType.Other -> null
                }
        }
    }
