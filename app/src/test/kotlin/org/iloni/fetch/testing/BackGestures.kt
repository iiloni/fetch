package org.iloni.fetch.testing

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.AndroidComposeTestRule

/** Android's predictive Back gesture, sent to the activity step by step as the system sends it. */
class BackGestures(
    private val compose: AndroidComposeTestRule<*, out ComponentActivity>,
) {
    private val dispatcher get() = compose.activity.onBackPressedDispatcher
    private var edge = BackEventCompat.EDGE_LEFT

    /** Whether Fetch takes Back at all, rather than leaving it to Android. */
    val isTaken: Boolean get() = dispatcher.hasEnabledCallbacks()

    /** The finger comes in from [edge] and gets as far as [progress], in a few moves. */
    fun swipe(
        progress: Float,
        edge: Int = BackEventCompat.EDGE_LEFT,
    ) {
        this.edge = edge
        compose.runOnUiThread { dispatcher.dispatchOnBackStarted(event(0f)) }
        for (step in 1..STEPS) move(progress * step / STEPS)
    }

    fun move(progress: Float) {
        compose.runOnUiThread { dispatcher.dispatchOnBackProgressed(event(progress)) }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    /** The finger lifts, and Back goes through. Also Back from a button, without a swipe before it. */
    fun commit() = compose.runOnUiThread { dispatcher.onBackPressed() }

    /** The finger goes back to the edge, or the system takes the gesture away. */
    fun cancel() = compose.runOnUiThread { dispatcher.dispatchOnBackCancelled() }

    private fun event(progress: Float) =
        BackEventCompat(touchX = 0f, touchY = 0f, progress = progress, swipeEdge = edge)

    private companion object {
        const val STEPS = 4
    }
}
