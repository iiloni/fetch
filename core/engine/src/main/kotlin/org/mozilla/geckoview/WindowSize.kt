package org.mozilla.geckoview

import org.mozilla.gecko.GeckoThread

/**
 * Gives the window of a session that was just opened a size of [width] by [height] pixels, in place of none, with a dynamic
 * toolbar of up to [toolbar] over its foot, for which its page leaves room. Its surface has the last word once it is there.
 *
 * GeckoView tells the engine of a size only with that surface, and from the main thread. A page that loads before that, being
 * quick or because a frame is slow, runs in a window of nothing by nothing. If it goes to its foot then, it goes past it, by
 * all that is to be in sight. When the size comes, Gecko can take it back by that much twice, and leave it a screen
 * short of its foot (FET-227). A page that has loaded also hears of any other size as a `resize` (FET-230).
 *
 * This takes the way that [GeckoSession.open] does, right behind it, and so gets there before any page: waiting for the engine
 * to start, or at once if it is up. GeckoView has no public call for it, so this is in its package. The methods go by their
 * names, which `WindowSizeTest` looks up.
 */
internal fun GeckoSession.expectSize(
    width: Int,
    height: Int,
    toolbar: Int,
) {
    // GeckoView tells the engine of its own once the session is attached, from the main thread.
    setDynamicToolbarMaxHeight(toolbar)
    val int = Int::class.javaPrimitiveType
    GeckoThread.queueNativeCallUntil(
        GeckoThread.State.PROFILE_READY,
        mCompositor,
        "onBoundsChanged",
        int,
        0,
        int,
        0,
        int,
        width,
        int,
        height,
    )
    GeckoThread.queueNativeCallUntil(
        GeckoThread.State.PROFILE_READY,
        mCompositor,
        "setDynamicToolbarMaxHeight",
        int,
        toolbar,
    )
}
