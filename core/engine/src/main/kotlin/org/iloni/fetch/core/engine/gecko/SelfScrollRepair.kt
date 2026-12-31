package org.iloni.fetch.core.engine.gecko

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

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
 *
 * Realigned while it scrolls smoothly, a page stops where it is (FET-244), and on a slow device it can be silent for longer than
 * [REST_MS] on its way. So one that seems to scroll smoothly, as to a link in it, is given longer to rest ([SMOOTH_REST_MS]). So is one
 * after a key or the wheel ([INPUT_MS]): the page can say that it has moved well before the compositor says that it was the user.
 */
internal class SelfScrollRepair(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val realign: () -> Unit,
) {
    private var lastY = 0
    private var isTouched = false
    private var userMovedAt: Long? = null
    private var inputAt: Long? = null
    private var repair: Job? = null

    /** How far the page last went by itself, since it was last at rest. */
    private var lastStep = 0

    /** It goes there step by step, and not in one jump. */
    private var isSmooth = false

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

    /** The user pressed a key that scrolls a page, or turned the wheel. If that moves this one, [onUserMoved] is yet to come. */
    fun onScrollInput() {
        inputAt = now()
        if (repair?.isActive == true) start()
    }

    /** Another page is there, or on its way. */
    fun onNewPage() {
        lastY = 0
        userMovedAt = null
        inputAt = null
        stop()
    }

    /** The page says that it is at [scrollY], whoever moved it. */
    fun onMoved(scrollY: Int) {
        // Also said of a page that is there already, and that is all that comes of realigning it.
        if (scrollY == lastY) return
        val step = scrollY - lastY
        lastY = scrollY
        if (isGoingToTop) {
            isGoingToTop = scrollY != 0
            return
        }
        val byUser = userMovedAt?.let { now() - it < USER_MS } == true
        if (isTouched || byUser) return
        // A jump past the foot is followed by one back, and not by another the same way.
        val isOneOfMany = if (lastStep == 0) abs(step) < FIRST_STEP else step.sign == lastStep.sign
        if (isOneOfMany) isSmooth = true
        lastStep = step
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
                val rest = if (isSmooth) SMOOTH_REST_MS else REST_MS
                delay(maxOf(rest, inputAt?.let { it + INPUT_MS - now() } ?: 0))
                realign()
                delay(DRAW_MS)
                realign()
                settle()
            }
    }

    private fun stop() {
        repair?.cancel()
        isGoingToTop = false
        settle()
    }

    private fun settle() {
        isDue = false
        isSmooth = false
        lastStep = 0
    }

    private companion object {
        /** How long after the last frame the user moved the page still reports what they did. */
        const val USER_MS = 300L

        /** Longer than a few frames. */
        const val REST_MS = 150L

        /** Twice as long as a page was seen to be silent in the middle of a smooth scroll, on a slow device. */
        const val SMOOTH_REST_MS = 500L

        /** A smooth scroll begins with less than this, in the page's pixels. */
        const val FIRST_STEP = 100

        /** Longer than the compositor takes to say that a key moves the page. On a slow device that was half a second. */
        const val INPUT_MS = 1_000L

        /** For the page to have heard of the first and gone there. */
        const val DRAW_MS = 200L
    }
}
