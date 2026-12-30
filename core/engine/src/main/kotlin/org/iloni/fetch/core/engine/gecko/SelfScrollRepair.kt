package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Puts a page right that has scrolled itself to its foot (FET-218).
 *
 * With the bar in view, the page and Gecko's compositor differ on where its foot is, by as much as the bar takes. The page goes
 * to its own, the compositor stops short of that, and nothing brings them together: the top of what is in sight stays blank, and
 * what is fixed to the page is that much too low. Any scroll asked for by the app does bring them together, also one by nothing
 * ([realign]). It takes two: the page goes where the compositor is with the first, and is drawn there with the second.
 *
 * The engine doesn't say that this happened, so any page that has moved without the user's hand is realigned once it rests, or
 * once it is back if it went out of sight before that.
 */
internal class SelfScrollRepair(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val realign: () -> Unit,
) {
    private var lastY = 0
    private var isTouched = false
    private var userMovedAt: Long? = null
    private var repair: Job? = null

    /** Whether the page has moved by itself and is still to be realigned. */
    private var isDue = false

    /** The app has sent the page to its top, and it is still on its way. */
    private var isGoingToTop = false

    /**
     * The app sends the page to its top, where there is nothing to put right. Realigned on its way, whose reports can be far apart
     * on a slow device, it would stop there.
     */
    fun onSentToTop() {
        stop()
        isGoingToTop = lastY != 0
    }

    /** A finger went [down] on the page, or left it. */
    fun onTouch(down: Boolean) {
        isTouched = down
        if (down) stop()
    }

    /** The user is scrolling the page, or their fling still is. */
    fun onUserMoved() {
        userMovedAt = now()
        stop()
    }

    /** Another page is there, or on its way. */
    fun onNewPage() {
        lastY = 0
        userMovedAt = null
        stop()
    }

    /** The page says that it is at [scrollY], whoever moved it. */
    fun onMoved(scrollY: Int) {
        // Also said of a page that is there already, and that is all that comes of realigning it.
        if (scrollY == lastY) return
        lastY = scrollY
        if (isGoingToTop) {
            isGoingToTop = scrollY != 0
            return
        }
        val byUser = userMovedAt?.let { now() - it < USER_MS } == true
        if (isTouched || byUser) return
        isDue = true
        start()
    }

    /** The page has a view to be drawn in again. */
    fun onShown() {
        if (isDue) start()
    }

    /** The page has no view any more, and is not drawn until it has. */
    fun onHidden() {
        repair?.cancel()
    }

    private fun start() {
        repair?.cancel()
        repair =
            scope.launch {
                delay(REST_MS)
                realign()
                delay(DRAW_MS)
                realign()
                isDue = false
            }
    }

    private fun stop() {
        repair?.cancel()
        isGoingToTop = false
        isDue = false
    }

    private companion object {
        /** How long after the last frame the user moved the page still reports what they did. */
        const val USER_MS = 300L

        /** Longer than a few frames, for a page that scrolls itself smoothly. */
        const val REST_MS = 150L

        /** For the page to have heard of the first and gone there. */
        const val DRAW_MS = 200L
    }
}
