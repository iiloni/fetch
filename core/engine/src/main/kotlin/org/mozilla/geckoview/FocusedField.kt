package org.mozilla.geckoview

import org.mozilla.gecko.util.GeckoBundle

/**
 * Has the engine scroll the field in use into view: at the view's next size if that comes within half a second, or else
 * after that. GeckoView does so itself as a field asks for the keyboard, but gives up if the view does not change its size
 * soon enough, and has no public call for it. The public ones that lead here do so only for a field that got the focus from
 * a touch, not one that had it already. So this is in GeckoView's package, where the build fails if the way there changes.
 */
internal fun GeckoSession.scrollToFocusedField() {
    eventDispatcher.dispatch("GeckoView:ZoomToInput", GeckoBundle().apply { putBoolean("force", true) })
}
