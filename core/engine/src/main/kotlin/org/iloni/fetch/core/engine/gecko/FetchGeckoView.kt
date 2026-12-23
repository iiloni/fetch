package org.iloni.fetch.core.engine.gecko

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.PointF
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.TextureView
import android.view.ViewConfiguration
import androidx.annotation.OptIn
import org.iloni.fetch.core.engine.RenderBackend
import org.mozilla.geckoview.BasicSelectionActionDelegate
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoSession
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

    /** Android's floating toolbar for selected text, for the session to show in this view. */
    val selectionToolbar: GeckoSession.SelectionActionDelegate? =
        context.activity()?.let(
            ::BasicSelectionActionDelegate,
        )

    /** Whether the page itself is scrolled to its very top. */
    var isPageAtTop: () -> Boolean = { false }

    /** The user touched, wheeled over or typed into the page: it may scroll by their hand now. */
    var onUserInput: (() -> Unit)? = null

    /** A finger went down on the page (true), or the last one left it. */
    var onTouch: ((down: Boolean) -> Unit)? = null

    /** A new frame of the page is on screen, while the view [reportsFrames]. */
    var onFrame: (() -> Unit)? = null

    /**
     * The surface has lost the page, as the window went out of sight or the engine needed a new
     * one, while the view [reportsFrames]. [onFrame] tells of the first frame in it after that.
     */
    var onSurfaceLost: (() -> Unit)? = null

    /** Where the page was last touched or clicked, in the window's pixels. */
    var lastTouch: PointF? = null
        private set

    /** Whether the backend in use tells when its frames reach the screen: a `TextureView` does. */
    val reportsFrames: Boolean get() = texture != null

    private val tracker = PullGestureTracker(ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    private var backend: RenderBackend? = null

    /** What GeckoView draws into with the `TextureView` backend. */
    private var texture: TextureView? = null
    private var textureSurface: TextureSurface? = null

    init {
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_YES
        // GeckoView's default, stated so a future change cannot silently drop autofill.
        autofillEnabled = true
    }

    /** Renders through [backend]. True if that gave the view a new surface, which starts empty. */
    fun useBackend(backend: RenderBackend): Boolean {
        if (this.backend == backend) return false
        this.backend = backend
        setViewBackend(backend.toGecko())
        texture = (0 until childCount).firstNotNullOfOrNull { getChildAt(it) as? TextureView }
        textureSurface = texture?.let(::followSurface)
        return true
    }

    /**
     * What is on screen, read back small, in the time of a few rows. A `SurfaceView` cannot be
     * read at once, so its frames are taken to hold the page.
     */
    fun surfaceContent(): SurfaceContent {
        val texture = texture ?: return SurfaceContent.Page
        if (!texture.isAvailable) return SurfaceContent.Empty
        val frame = texture.getBitmap(SAMPLE_PX, SAMPLE_PX) ?: return SurfaceContent.Empty
        val pixels = IntArray(SAMPLE_PX * SAMPLE_PX)
        frame.getPixels(pixels, 0, SAMPLE_PX, 0, 0, SAMPLE_PX, SAMPLE_PX)
        frame.recycle()
        return surfaceContentOf(pixels)
    }

    /** Listens in on [texture] ahead of GeckoView (see [TextureSurface]). */
    private fun followSurface(texture: TextureView): TextureSurface? {
        val gecko = texture.surfaceTextureListener ?: return null
        return TextureSurface(
            gecko,
            onFrame = { onFrame?.invoke() },
            onLost = { onSurfaceLost?.invoke() },
        ).also { texture.surfaceTextureListener = it }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // Null while the constructor of a superclass runs.
        val surface = textureSurface ?: return
        if (visibility == VISIBLE) surface.onShown() else keepingActive(surface::onHidden)
    }

    /**
     * Runs [block], which takes the surface from the engine, without GeckoView telling the page
     * that it is hidden: pages pause their media then, which is to play on behind other apps.
     */
    @OptIn(markerClass = [ExperimentalGeckoViewApi::class])
    private fun keepingActive(block: () -> Unit) {
        val page = session?.sessionPictureInPicture
        page?.setKeepActive(true)
        block()
        page?.setKeepActive(false)
    }

    /** GeckoView leaves a session without a surface as it is, but this one was kept active. */
    override fun releaseSession(): GeckoSession? {
        val keptActive = textureSurface?.isWithheld == true
        return super.releaseSession()?.also { if (keptActive) it.setActive(false) }
    }

    /** GeckoView's own way, hiding its view for a moment, gets a `TextureView` no new surface. */
    override fun requestNewSurface() {
        val surface = textureSurface ?: return super.requestNewSurface()
        // Later, as GeckoView does: the engine asks in the middle of taking up the last one.
        post { keepingActive(surface::renew) }
    }

    @SuppressLint("ClickableViewAccessibility") // GeckoView provides the page's accessibility.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onUserInput?.invoke()
                onTouch?.invoke(true)
                rememberTouch(event)
                // On the screen, not in the view: what the pull moves may be the view itself.
                val gesture = tracker.down(event.rawX, event.rawY)
                val atTop = isPageAtTop()
                // The engine answers asynchronously, usually before the drag passes the slop. On a
                // busy page it takes longer, and the finger may be resting by then.
                onTouchEventForDetailResult(event).accept { detail ->
                    if (detail != null) {
                        val allowed =
                            canPullToRefresh(
                                detail.handledResult(),
                                detail.scrollableDirections(),
                                detail.overscrollDirections(),
                                atTop,
                            )
                        tracker.allow(gesture, allowed)?.let { pullListener?.onPull(it) }
                    }
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                tracker.move(event.rawX, event.rawY)?.let { pullListener?.onPull(it) }
            }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                if (tracker.cancel()) pullListener?.onPullEnd(released = false)
            }

            MotionEvent.ACTION_UP -> {
                if (tracker.up()) pullListener?.onPullEnd(released = true)
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            onTouch?.invoke(false)
        }
        return super.onTouchEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) onUserInput?.invoke()
        // A mouse's right button.
        if (event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS) rememberTouch(event)
        return super.onGenericMotionEvent(event)
    }

    private fun rememberTouch(event: MotionEvent) {
        val at = IntArray(2)
        getLocationInWindow(at)
        lastTouch = PointF(at[0] + event.x, at[1] + event.y)
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean {
        onUserInput?.invoke()
        return super.onKeyDown(keyCode, event)
    }
}

private tailrec fun Context.activity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.activity()
        else -> null
    }

/** Fine enough to catch a line of text or a header on a large screen. */
private const val SAMPLE_PX = 64

internal fun RenderBackend.toGecko(): Int =
    when (this) {
        RenderBackend.TextureView -> GeckoView.BACKEND_TEXTURE_VIEW
        RenderBackend.SurfaceView -> GeckoView.BACKEND_SURFACE_VIEW
    }

/**
 * Whether a touch can pull the page down: the browser (not the page's script) handles it,
 * the page cannot scroll further up, and its `overscroll-behavior` allows vertical overscroll.
 *
 * With a dynamic toolbar the engine also says a page can scroll up while any of the toolbar is out
 * of view, as the first drag down would bring it back. Fetch's bar does that by itself, so a page
 * [atTop] can be pulled whatever the bar shows.
 */
internal fun canPullToRefresh(
    handledResult: Int,
    scrollableDirections: Int,
    overscrollDirections: Int,
    atTop: Boolean,
): Boolean {
    val handledByBrowser =
        handledResult == PanZoomController.INPUT_RESULT_HANDLED ||
            handledResult == PanZoomController.INPUT_RESULT_UNHANDLED
    val canScrollUp = !atTop && scrollableDirections and PanZoomController.SCROLLABLE_FLAG_TOP != 0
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
    private var touching = false
    private var allowed = false
    private var pulling = false
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f

    /** Starts a gesture; returns its id for [allow]. */
    fun down(
        x: Float,
        y: Float,
    ): Int {
        gesture++
        allowed = false
        pulling = false
        touching = true
        startX = x
        startY = y
        lastX = x
        lastY = y
        return gesture
    }

    /**
     * The engine's answer for [gesture]; answers for an earlier or finished one are ignored.
     * Returns the pull distance if the finger is already pulling: at rest it sends no more moves.
     */
    fun allow(
        gesture: Int,
        allowed: Boolean,
    ): Float? {
        if (gesture != this.gesture || !touching) return null
        this.allowed = allowed
        return move(lastX, lastY)
    }

    /** The pull distance after a move, or null when this gesture is not a pull. */
    fun move(
        x: Float,
        y: Float,
    ): Float? {
        lastX = x
        lastY = y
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
        touching = false
        allowed = false
        pulling = false
        return wasPulling
    }
}
