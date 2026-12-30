package org.iloni.fetch.core.engine

/**
 * Where a page will be, in pixels: [width] by [height], with the chrome over up to [toolbar] of its foot
 * ([EngineSession.setDynamicToolbarMaxHeight]).
 */
data class PagePlace(
    val width: Int,
    val height: Int,
    val toolbar: Int,
)
