package org.iloni.fetch.core.engine.gecko

import android.annotation.SuppressLint
import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import org.iloni.fetch.core.engine.RenderBackend
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController
import kotlin.math.abs

/**
 * The [GeckoView] Fetch shows pages in. On top of GeckoView it switches the render backend
 * at runtime and reports pull-to-refresh: a downward drag that starts while the page cannot
 * scroll up. The engine itself decides that, per gesture, so pages that handle touch
 * themselves (maps, carousels) or scroll inside a frame never refresh by accident.
 *
 * Login forms reach the user's password manager (Bitwarden, Google) through Android
 * Autofill: GeckoView reports the page's fields as a virtual structure with the site's
 * domain and forwards focus, edits and submits to `AutofillManager`. The view is marked
 * important for autofill so services that skip unimportant views still see the page.
 */
@SuppressLint("ViewConstructor")
internal class FetchGeckoView(
    context: Context,
) : GeckoView(context) {
    interface PullListener {
        /** The finger is [distancePx] below where the pull started. */
        fun onPull(distancePx: Float)

        /** The pull ended: [released] when the finger lifted, false when it was cancelled. */
        fun onPullEnd(released: Boolean)
    }

    var pullListener: PullListener? = null

    /** The user touched, wheeled over or typed into the page: it may scroll by their hand now. */
    var onUserInput: (() -> Unit)? = null

    private val tracker = PullGestureTracker(ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    private var backend: RenderBackend? = null

    init {
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_YES
        // GeckoView's default, stated so a future change cannot silently drop autofill.
        autofillEnabled = true
    }

    fun useBackend(backend: RenderBackend) {
        if (this.backend == backend) return
        this.backend = backend
        setViewBackend(backend.toGecko())
    }

    @SuppressLint("ClickableViewAccessibility") // GeckoView provides the page's accessibility.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onUserInput?.invoke()
                val gesture = tracker.down(event.x, event.y)
                // The engine answers asynchronously, usually before the drag passes the slop.
                onTouchEventForDetailResult(event).accept { detail ->
                    if (detail != null) {
                        tracker.allow(
                            gesture,
                            canPullToRefresh(
                                detail.handledResult(),
                                detail.scrollableDirections(),
                                detail.overscrollDirections(),
                            ),
                        )
                    }
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                tracker.move(event.x, event.y)?.let { pullListener?.onPull(it) }
            }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                if (tracker.cancel()) pullListener?.onPullEnd(released = false)
            }

            MotionEvent.ACTION_UP -> {
                if (tracker.up()) pullListener?.onPullEnd(released = true)
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) onUserInput?.invoke()
        return super.onGenericMotionEvent(event)
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean {
        onUserInput?.invoke()
        return super.onKeyDown(keyCode, event)
    }
}

internal fun RenderBackend.toGecko(): Int =
    when (this) {
        RenderBackend.TextureView -> GeckoView.BACKEND_TEXTURE_VIEW
        RenderBackend.SurfaceView -> GeckoView.BACKEND_SURFACE_VIEW
    }

/**
 * Whether a touch can pull the page down: the browser (not the page's script) handles it,
 * the page cannot scroll further up, and its `overscroll-behavior` allows vertical overscroll.
 */
internal fun canPullToRefresh(
    handledResult: Int,
    scrollableDirections: Int,
    overscrollDirections: Int,
): Boolean {
    val handledByBrowser =
        handledResult == PanZoomController.INPUT_RESULT_HANDLED ||
            handledResult == PanZoomController.INPUT_RESULT_UNHANDLED
    val canScrollUp = scrollableDirections and PanZoomController.SCROLLABLE_FLAG_TOP != 0
    val canOverscrollVertically = overscrollDirections and PanZoomController.OVERSCROLL_FLAG_VERTICAL != 0
    return handledByBrowser && !canScrollUp && canOverscrollVertically
}

/**
 * Follows one touch gesture and turns it into a pull once the engine allowed it and the
 * finger moved down past the touch slop, more down than sideways. Pure, so tested without a view.
 */
internal class PullGestureTracker(
    private val touchSlop: Float,
) {
    private var gesture = 0
    private var allowed = false
    private var pulling = false
    private var startX = 0f
    private var startY = 0f

    /** Starts a gesture; returns its id for [allow]. */
    fun down(
        x: Float,
        y: Float,
    ): Int {
        gesture++
        allowed = false
        pulling = false
        startX = x
        startY = y
        return gesture
    }

    /** The engine's answer for [gesture]; answers for an earlier gesture are ignored. */
    fun allow(
        gesture: Int,
        allowed: Boolean,
    ) {
        if (gesture == this.gesture) this.allowed = allowed
    }

    /** The pull distance after a move, or null when this gesture is not a pull. */
    fun move(
        x: Float,
        y: Float,
    ): Float? {
        if (!allowed) return null
        val dy = y - startY
        if (!pulling) {
            if (dy <= touchSlop || dy <= abs(x - startX)) return null
            pulling = true
        }
        return (dy - touchSlop).coerceAtLeast(0f)
    }

    /** Ends the gesture; true if it was a pull. */
    fun up(): Boolean = end()

    /** Cancels the gesture (a second finger, or the system took it); true if it was a pull. */
    fun cancel(): Boolean = end()

    private fun end(): Boolean {
        val wasPulling = pulling
        allowed = false
        pulling = false
        return wasPulling
    }
}
