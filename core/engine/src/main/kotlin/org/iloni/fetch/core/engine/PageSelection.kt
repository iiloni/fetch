package org.iloni.fetch.core.engine

/** Text the user selected in a page, outside any field they could type into. */
data class PageSelection(
    val text: String,
    /** Whether the page has more to select ([EngineSession.selectAll]). */
    val canSelectAll: Boolean = true,
)
