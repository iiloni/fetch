package org.mozilla.geckoview

/**
 * Gives every page a render backend of its own. GeckoView 162 has all pages share two, and frees the memory of a page ten
 * seconds after it went out of sight by having its backend drop what it has drawn, for every page on it. One that is still
 * on screen and has not changed since then has no frame left: given another size, as when a split view opens, it is drawn
 * all black until it is laid out again (FET-186).
 *
 * GeckoView has no public setting for it. This is how its own ones reach the engine as it starts, the only time it reads this
 * one, so this is in GeckoView's package, where the build fails if the way there changes.
 */
internal fun GeckoRuntimeSettings.withRenderBackendPerPage(): GeckoRuntimeSettings =
    apply { Pref(RENDER_BACKEND_THREADS, 0) }

/** How many backends the pages share, or 0 for one each. */
internal const val RENDER_BACKEND_THREADS = "gfx.webrender.render-backend-thread-count"
