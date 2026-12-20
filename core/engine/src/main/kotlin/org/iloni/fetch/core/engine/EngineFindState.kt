package org.iloni.fetch.core.engine

/**
 * Find in page as the bar shows it (spec: The bar, Find in page). Idle until a query is
 * searched; [EngineSession.clearFind] returns it here and takes the highlights off the page.
 */
data class EngineFindState(
    /** The text searched for; empty while idle. */
    val query: String = "",
    /** The selected match, counted from 1; 0 when nothing is selected. */
    val currentMatch: Int = 0,
    val totalMatches: Int = 0,
    /** A search is in progress or showing its results, so the page may carry highlights. */
    val isActive: Boolean = false,
    /**
     * The page has not answered [query] yet: the counts are still those of the previous query,
     * kept so a counter need not flicker, but they do not describe [query].
     */
    val isSearching: Boolean = false,
) {
    val hasMatches: Boolean get() = totalMatches > 0
}
