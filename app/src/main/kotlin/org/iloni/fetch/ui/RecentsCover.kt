package org.iloni.fetch.ui

import android.app.ActivityManager.TaskDescription
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.annotation.ColorInt
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextPainter
import androidx.core.graphics.withTranslation
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.graphics.Canvas as ComposeCanvas

/**
 * Keeps what [hide] is called for out of Fetch's card in Android's app switcher, until [show].
 *
 * The card is one of two things. Once Fetch has left the screen it is a picture, which Android is asked not to take (from
 * Android 13; before, there is only `FLAG_SECURE`, which also blocks the user's own screenshots). But opened from
 * Fetch, the switcher has Fetch's live window in the card for as long as it is there, and no way to leave that out.
 * So Fetch then draws a plain color over all it shows, and says what it is.
 */
class RecentsCover(
    private val activity: ComponentActivity,
) {
    @ColorInt
    private var color: Int? = null
    private var label: TextLayoutResult? = null
    private val covered = mutableListOf<Pair<View, Drawable>>()
    private val coverIfStillResumed =
        Runnable { if (activity.lifecycle.currentState == Lifecycle.State.RESUMED) cover() }

    val isCovering: Boolean get() = covered.isNotEmpty()

    init {
        // Out of the switcher and into split screen, where the other app may be the one on top.
        activity.addOnMultiWindowModeChangedListener { if (it.isInMultiWindowMode) uncover() }
    }

    /** The card is a plain [color] from now on, with [label] in its middle where Fetch draws it: Android's own has no text. */
    fun hide(
        @ColorInt color: Int,
        label: TextLayoutResult? = null,
    ) {
        this.color = color
        this.label = label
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
            val drawable = CoverDrawable(view, color, label.takeIf { view === activity.window.decorView })
            drawable.setBounds(0, 0, view.width, view.height)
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

/** All of [view] in [color], at whatever size it has by then (a phone can be unfolded meanwhile), with [label] in the middle. */
internal class CoverDrawable(
    private val view: View,
    @ColorInt private val color: Int,
    private val label: TextLayoutResult?,
) : Drawable() {
    override fun draw(canvas: Canvas) {
        canvas.drawColor(color)
        val label = label ?: return
        canvas.withTranslation((view.width - label.size.width) / 2f, (view.height - label.size.height) / 2f) {
            TextPainter.paint(ComposeCanvas(this), label)
        }
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
