package org.iloni.fetch.ui.devconsole

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.iloni.fetch.core.engine.StorageArea
import org.iloni.fetch.core.engine.StorageOutcome
import org.iloni.fetch.core.engine.StorageRead
import org.iloni.fetch.core.engine.StoredEntry
import org.iloni.fetch.core.engine.StoredItem

/**
 * What the Storage tab shows of one page: one [area] of it as it was when it was last [read], in memory alone. The page
 * says nothing when it changes something, so it is read anew whenever that may be: as the tab is opened, when the page
 * has loaded, after each change made here, and when the user asks ([refresh]).
 */
@Stable
internal class StorageState : ListSearch {
    var area by mutableStateOf(StorageArea.Cookies)
        private set

    /** Null until it is known. */
    var read by mutableStateOf<StorageRead?>(null)
        private set
    override var query by mutableStateOf("")
    override var isSearching by mutableStateOf(false)
        private set
    var list by mutableStateOf(LazyListState())
        private set

    /** What is being looked at, changed or added, in the list's place. */
    var editor by mutableStateOf<StorageEditor?>(null)
        private set

    /** What the user is asked about: to delete all of this. */
    var clearing by mutableStateOf<StorageRead.Kept?>(null)
        private set

    /** Why not all of it was deleted. */
    var clearProblem by mutableStateOf<StorageProblem?>(null)
        private set

    /** Goes up as something else is to be read: what was read for a turn before has no place in this one. */
    var turn by mutableIntStateOf(0)
        private set
    var refreshes by mutableIntStateOf(0)
        private set

    val kept: StorageRead.Kept? get() = read as? StorageRead.Kept

    fun select(area: StorageArea) {
        if (this.area == area) return
        this.area = area
        startAnew()
    }

    /** Reads it once more. What went wrong before is no news then. */
    fun refresh() {
        clearProblem = null
        refreshes++
    }

    /** [read] was asked for in this [turn]. */
    fun took(
        read: StorageRead,
        turn: Int,
    ) {
        if (turn == this.turn) this.read = read
    }

    /** Another document took the page's place. What the user is typing stays to be copied, but can no longer be saved. */
    fun navigated() {
        startAnew()
        editor?.pageHasGone()
    }

    /** Whether some of what is there could not be searched: it is not in the list, or not all of its value is. */
    val isPartlySearched: Boolean
        get() = kept?.let { it.omitted > 0 || it.entries.any { entry -> entry is StoredItem && entry.isCut } } == true

    /** What is shown with this [query]. */
    fun shown(): List<StoredEntry> {
        val entries = kept?.entries.orEmpty()
        val query = query.trim()
        if (query.isEmpty()) return entries
        return entries.filter {
            it.name.contains(query, ignoreCase = true) ||
                it.value.contains(query, ignoreCase = true)
        }
    }

    fun open(entry: StoredEntry) {
        kept?.let { editor = StorageEditor(area, it.document, it.host, entry) }
    }

    fun add() {
        kept?.let { editor = StorageEditor(area, it.document, it.host, original = null) }
    }

    fun closeEditor() {
        editor = null
    }

    fun askToClear() {
        clearing = kept
        clearProblem = null
    }

    fun endClearing() {
        clearing = null
    }

    /** What came of a change made in [editor], or of deleting everything when there is none. */
    fun changed(
        editor: StorageEditor?,
        outcome: StorageOutcome,
    ) {
        val problem = outcome.problem
        when {
            editor == null -> clearProblem = problem
            problem != null -> editor.failed(problem)
            this.editor === editor -> this.editor = null
        }
    }

    override fun startSearch() {
        isSearching = true
    }

    override fun endSearch() {
        isSearching = false
        query = ""
    }

    /** Nothing of the page stays. */
    fun wipe() {
        startAnew()
        editor = null
    }

    fun forget() {
        wipe()
        endSearch()
        area = StorageArea.Cookies
    }

    private fun startAnew() {
        turn++
        read = null
        clearing = null
        clearProblem = null
        list = LazyListState()
    }
}

/** Why something was not saved or deleted, or cannot be. */
internal enum class StorageProblem {
    NoName,
    BadName,
    BadValue,
    BadDomain,
    BadPath,
    NeedsSecure,
    TooLong,
    Exists,
    Refused,
    Full,
    Gone,

    /** The page has deleted it since it was listed. */
    Deleted,
    Unavailable,
    TooBusy,
    Unknown,
}

private val StorageOutcome.problem: StorageProblem?
    get() =
        when (this) {
            StorageOutcome.Done -> null
            StorageOutcome.Exists -> StorageProblem.Exists
            StorageOutcome.Refused -> StorageProblem.Refused
            StorageOutcome.Full -> StorageProblem.Full
            StorageOutcome.Gone -> StorageProblem.Gone
            StorageOutcome.Unavailable -> StorageProblem.Unavailable
            StorageOutcome.TooBusy -> StorageProblem.TooBusy
            StorageOutcome.Unknown -> StorageProblem.Unknown
        }

/** What of an entry has its value here: a long one is read as it is opened. */
internal enum class StoredValue {
    Loading,
    Whole,

    /** There is more than is ever read, so saving it would cut the page's own short. */
    Cut,

    /** Only what the list had of it is here, as the page did not give the rest. */
    Unread,
}

/** How long a cookie is kept. */
internal sealed interface CookieExpiry {
    data object Session : CookieExpiry

    data class At(
        val time: Long,
    ) : CookieExpiry

    /** From when it is saved. */
    data class In(
        val days: Int,
    ) : CookieExpiry

    fun time(now: Long): Long? =
        when (this) {
            Session -> null
            is At -> time
            is In -> now + days * DAY_MS
        }

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}
