package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.iloni.fetch.core.engine.EngineFindState
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.SessionFinder

/** One answer from the page's finder, without GeckoView's types. */
internal data class FindResult(
    val found: Boolean,
    val current: Int,
    val total: Int,
)

/**
 * Find in page over an asynchronous finder, as a state the bar can show. Each request gets a
 * number, and only the latest one's answer is kept: typing quickly, or closing the bar while a
 * search is still out, never lets an older answer overwrite a newer state.
 *
 * [search] looks for a query (or, with null, the previous query again) and reports once;
 * [clearPage] removes the highlights. Main thread only, like the session.
 */
internal class PageFinder(
    private val search: (query: String?, backwards: Boolean, onResult: (FindResult?) -> Unit) -> Unit,
    private val clearPage: () -> Unit,
) {
    private val mutableState = MutableStateFlow(EngineFindState())
    val state: StateFlow<EngineFindState> = mutableState.asStateFlow()

    private var latestRequest = 0

    fun find(query: String) {
        if (query.isEmpty()) {
            clear()
            return
        }
        // The previous counts stay, marked as searching, until this query's answer comes.
        mutableState.update { it.copy(query = query, isActive = true, isSearching = true) }
        send(query, backwards = false)
    }

    fun next() = step(backwards = false)

    fun previous() = step(backwards = true)

    fun clear() {
        latestRequest++
        val wasActive = mutableState.value.isActive
        mutableState.value = EngineFindState()
        if (wasActive) clearPage()
    }

    private fun step(backwards: Boolean) {
        val current = mutableState.value
        if (!current.isActive || !current.hasMatches) return
        send(query = null, backwards = backwards)
    }

    private fun send(
        query: String?,
        backwards: Boolean,
    ) {
        val request = ++latestRequest
        search(query, backwards) { result ->
            if (request != latestRequest) return@search
            mutableState.update { state ->
                if (result == null || !result.found) {
                    state.copy(currentMatch = 0, totalMatches = 0, isSearching = false)
                } else {
                    val total = result.total.coerceAtLeast(0)
                    state.copy(
                        currentMatch = result.current.coerceIn(0, total),
                        totalMatches = total,
                        isSearching = false,
                    )
                }
            }
        }
    }

    companion object {
        /** Every match highlighted, and a link outline when the selected match is a link. */
        private const val DISPLAY_FLAGS =
            GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL or GeckoSession.FINDER_DISPLAY_DRAW_LINK_OUTLINE

        fun of(finder: SessionFinder): PageFinder {
            finder.displayFlags = DISPLAY_FLAGS
            return PageFinder(
                search = { query, backwards, onResult ->
                    val flags = if (backwards) GeckoSession.FINDER_FIND_BACKWARDS else 0
                    finder.find(query, flags).accept(
                        { result ->
                            onResult(result?.let { FindResult(it.found, it.current, it.total) })
                        },
                        // A page that went away mid-search has nothing to show.
                        { onResult(null) },
                    )
                },
                clearPage = finder::clear,
            )
        }
    }
}
