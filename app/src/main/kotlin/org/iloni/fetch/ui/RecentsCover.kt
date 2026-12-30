package org.iloni.fetch.ui

import android.app.ActivityManager.TaskDescription
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.annotation.ColorInt
import androidx.lifecycle.Lifecycle

/**
 * Keeps what [hide] is called for out of Fetch's card in Android's app switcher, until [show].
 *
 * The card is one of two things. Once Fetch has left the screen it is a picture, which Android is asked not to take (from
 * Android 13; before, there is only `FLAG_SECURE`, which also blocks the user's own screenshots). But opened from
 * Fetch, the switcher has Fetch's live window in the card for as long as it is there, and no way to leave that out.
 * So Fetch then draws a plain color over all it shows.
 */
class RecentsCover(
    private val activity: ComponentActivity,
) {
    @ColorInt
    private var color: Int? = null
    private val covered = mutableListOf<Pair<View, ColorDrawable>>()
    private val coverIfStillResumed =
        Runnable { if (activity.lifecycle.currentState == Lifecycle.State.RESUMED) cover() }

    val isCovering: Boolean get() = covered.isNotEmpty()

    init {
        // Out of the switcher and into split screen, where the other app may be the one on top.
        activity.addOnMultiWindowModeChangedListener { if (it.isInMultiWindowMode) uncover() }
    }

    /** The card is a plain [color] from now on. */
    fun hide(
        @ColorInt color: Int,
    ) {
        this.color = color
        tellAndroid(isPictured = false, color)
    }

    /** The card has Fetch's picture again, on [background] where there is none yet. */
    fun show(
        @ColorInt background: Int,
    ) {
        color = null
        tellAndroid(isPictured = true, background)
    }

    /**
     * The activity's `onTopResumedActivityChanged`. The switcher takes that place but leaves Fetch resumed. A share
     * sheet, a permission's dialog or the home screen pauses it a few milliseconds later, and the page is to stay in
     * sight behind the first two. The notification shade changes nothing. In split screen it says only which app was touched last.
     */
    fun onTopResumedChanged(isTop: Boolean) {
        val view = activity.window.decorView
        view.removeCallbacks(coverIfStillResumed)
        if (isTop) {
            uncover()
        } else if (color != null && !activity.isInMultiWindowMode) {
            view.postDelayed(coverIfStillResumed, PAUSE_FOLLOWS_MS)
        }
    }

    private fun cover() {
        val color = color ?: return
        uncover()
        // Dialogs and menus have windows of their own.
        for (view in WindowInspector.getGlobalWindowViews()) {
            val drawable = ColorDrawable(color).apply { setBounds(0, 0, view.width, view.height) }
            view.overlay.add(drawable)
            covered += view to drawable
        }
    }

    private fun uncover() {
        covered.forEach { (view, drawable) -> view.overlay.remove(drawable) }
        covered.clear()
    }

    private fun tellAndroid(
        isPictured: Boolean,
        @ColorInt background: Int,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        activity.setRecentsScreenshotEnabled(isPictured)
        // The card without a picture, which is also what Fetch comes back from. It is near white otherwise.
        activity.setTaskDescription(TaskDescription.Builder().setBackgroundColor(background).build())
    }

    internal companion object {
        /** Longer than Android takes to pause an activity that another one has come over. */
        const val PAUSE_FOLLOWS_MS = 50L
    }
}
