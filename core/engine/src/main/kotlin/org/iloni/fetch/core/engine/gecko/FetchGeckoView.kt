package org.iloni.fetch.core.engine.gecko

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Matrix
import android.graphics.PointF
import android.os.SystemClock
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.TextureView
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.annotation.OptIn
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import org.iloni.fetch.core.engine.PagePull
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.core.engine.pageSideColor
import org.mozilla.geckoview.BasicSelectionActionDelegate
import org.mozilla.geckoview.ExperimentalGeckoViewApi
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController
import org.mozilla.geckoview.scrollToFocusedField
import kotlin.math.abs
import androidx.core.view.OnApplyWindowInsetsListener as KeyboardListener

/**
 * The [GeckoView] Fetch shows pages in. On top of GeckoView it switches the render backend
 * at runtime and reports pulls: a downward drag that starts while the page cannot
 * scroll up, or an upward one ([pullsUp]) while it cannot scroll down. The engine itself decides that, per gesture, so pages that handle touch
 * themselves (maps, carousels) or scroll inside a frame are never pulled by accident.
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
        /** True to have the finger from here on: the page's own part in the gesture is called off. */
        fun onPull(pull: PagePull): Boolean

        /** The pull ended: [released] when the finger lifted, false when it was cancelled. */
        fun onPullEnd(released: Boolean)
    }

    var pullListener: PullListener? = null

    /** Whether a drag up at the page's end is a pull too. */
    var pullsUp = false

    /** Android's floating toolbar for selected text, for the session to show in this view. */
    val selectionToolbar: GeckoSession.SelectionActionDelegate? =
        context.activity()?.let(
            ::BasicSelectionActionDelegate,
        )

    /** Whether the page itself is scrolled to its very top. */
    var isPageAtTop: () -> Boolean = { false }

    /**
     * The user touched, wheeled over or typed into the page, or acted on it through assistive technology: it may scroll by
     * their hand now.
     */
    var onUserInput: (() -> Unit)? = null

    /** The user pressed a key that scrolls a page, unless the page has another use for it, or turned the wheel. */
    var onScrollInput: (() -> Unit)? = null

    /** A finger went down on the page (true), or the last one left it. */
    var onTouch: ((down: Boolean) -> Unit)? = null

    /** A finger tapped the page: it neither moved nor stayed. The page has yet to hear of it. */
    var onTap: (() -> Unit)? = null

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
    private val taps =
        GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapUp(event: MotionEvent): Boolean {
                    onTap?.invoke()
                    return false
                }
            },
        ).apply { setOnDoubleTapListener(null) }
    private var backend: RenderBackend? = null

    /** What GeckoView draws into with the `TextureView` backend. */
    private var texture: TextureView? = null
    private var textureSurface: TextureSurface? = null

    private var accessibility: PageAccessibility? = null

    /** GeckoView's own listener for the keyboard, kept from the window's root view ([addWindowInsetsListener]). */
    private var keyboardListener: KeyboardListener? = null

    /**
     * How many pixels of its own height the page has given up to the keyboard: the view is to be that much shorter
     * than without one. The engine adds them again to lay the page out, unless the page asks to be resized
     * (`interactive-widget`). To be set before the view gets its new size ([scrollToFocusedField]).
     */
    var keyboardHeight = 0
        set(value) {
            if (field == value) return
            field = value
            tellKeyboardHeight()
            keepFieldInSight()
            onKeyboard?.invoke()
        }

    /**
     * How many pixels at the view's foot are behind the keyboard, where the view is as tall as without one. Whoever hears of that
     * ([onKeyboard]) tells the engine, along with what else covers the page there ([PageFootRoom]).
     */
    var coveredHeight = 0
        set(value) {
            if (field == value) return
            field = value
            onKeyboard?.invoke()
        }

    /** [keyboardHeight] or [coveredHeight] is another. */
    var onKeyboard: (() -> Unit)? = null

    /** What of [coveredHeight] the engine is to hear of as the keyboard's. */
    private var coveredByKeyboard = 0

    fun tellCovered(byKeyboard: Int) {
        if (coveredByKeyboard == byKeyboard) return
        coveredByKeyboard = byKeyboard
        tellKeyboardHeight()
    }

    /** Has the engine scroll to the field in use, above a keyboard that covers the page. */
    fun scrollAboveKeyboard() {
        if (coveredHeight == 0 || !hasFocus()) return
        session?.scrollToFocusedField() ?: return
        textureSurface?.remeasure()
    }

    /** How tall the frame on screen is while it is from before the view changed its height ([keepFrameInPlace]), or 0. */
    private var lastFrameHeight = 0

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
        if (texture == null) return SurfaceContent.Page
        return readSmall()?.let(::surfaceContentOf) ?: SurfaceContent.Empty
    }

    /** The `TextureView`'s frame as [SAMPLE_PX] rows of as many pixels (ARGB), or null without one. */
    private fun readSmall(): IntArray? {
        val frame = texture?.takeIf { it.isAvailable }?.getBitmap(SAMPLE_PX, SAMPLE_PX) ?: return null
        val pixels = IntArray(SAMPLE_PX * SAMPLE_PX)
        frame.getPixels(pixels, 0, SAMPLE_PX, 0, 0, SAMPLE_PX, SAMPLE_PX)
        frame.recycle()
        return pixels
    }

    /** Listens in on [texture] ahead of GeckoView (see [TextureSurface]). */
    private fun followSurface(texture: TextureView): TextureSurface? {
        val gecko = texture.surfaceTextureListener ?: return null
        return TextureSurface(
            gecko,
            onFrame = {
                if (lastFrameHeight > 0) {
                    lastFrameHeight = 0
                    texture.setTransform(null)
                    // Asked as the view changes its height, the engine may have looked before it knew the new one.
                    keepFieldInSight()
                }
                onFrame?.invoke()
            },
            onLost = { onSurfaceLost?.invoke() },
            onGrowing = ::clearToPageColor,
            onNewHeight = { from, to -> keepFrameInPlace(texture, from, to) },
        ).also { texture.surfaceTextureListener = it }
    }

    /**
     * GeckoView would hear of the keyboard from the window's root view, which has room for one listener: the last view
     * attached takes it from the others, and any that is detached takes it from whoever has it. So its listener stays
     * here, and hears of [keyboardHeight] instead. Called as the view is attached, whatever its session heard before.
     */
    override fun addWindowInsetsListener(
        key: String,
        listener: KeyboardListener?,
    ) {
        keyboardListener = listener
        tellKeyboardHeight()
    }

    private fun keepFieldInSight() {
        if (keyboardHeight > 0 && hasFocus()) session?.scrollToFocusedField()
    }

    private fun tellKeyboardHeight() {
        val insets =
            WindowInsetsCompat
                .Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboardHeight + coveredByKeyboard))
                .build()
        keyboardListener?.onApplyWindowInsets(this, insets)
    }

    /**
     * A `TextureView` stretches the frame it has to its new size until there is another. At the same width, as when the
     * keyboard comes or goes, that frame is right as it is: only its foot is cut off, or missing.
     */
    private fun keepFrameInPlace(
        texture: TextureView,
        from: Int,
        to: Int,
    ) {
        if (from <= 0 || to <= 0) return
        if (lastFrameHeight == 0) lastFrameHeight = from
        texture.setTransform(Matrix().apply { setScale(1f, lastFrameHeight.toFloat() / to) })
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // Null while the constructor of a superclass runs.
        val surface = textureSurface ?: return
        if (visibility == VISIBLE) surface.onShown() else keepingActive(surface::onHidden)
    }

    /**
     * Has the engine clear its surface to the page's own background. On a surface that has grown (a
     * fold, a turn, a split screen) it first draws the page as it was laid out before, and clears the
     * rest, to white unless told otherwise. Hidden, the view has no frame left to read: a page shown
     * again in another size has the color from when its edges were last read
     * ([GeckoEngineSession.samplePageEdgeColors]).
     */
    private fun clearToPageColor() {
        val session = session ?: return
        val color = readSmall()?.let { pageSideColor(it, SAMPLE_PX) } ?: return
        session.compositorController.clearColor = color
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
        taps.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onUserInput?.invoke()
                onTouch?.invoke(true)
                rememberTouch(event)
                // On the screen, not in the view: what the pull moves may be the view itself.
                val gesture = tracker.down(event.rawX, event.rawY, event.x, event.y, event.eventTime)
                val atTop = isPageAtTop()
                val downTime = event.downTime
                // The engine answers asynchronously, usually before the drag passes the slop. On a
                // busy page it takes longer, and the finger may be resting by then.
                onTouchEventForDetailResult(event).accept { detail ->
                    if (detail != null) {
                        val handled = detail.handledResult()
                        val scrollable = detail.scrollableDirections()
                        val overscroll = detail.overscrollDirections()
                        tracker
                            .allow(
                                gesture,
                                down = canPullToRefresh(handled, scrollable, overscroll, atTop),
                                up = pullsUp && canPullUp(handled, scrollable, overscroll),
                            )?.let { pull(it, downTime) }
                    }
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                // The page under a finger already down may be a new one, which knows nothing of that.
                onUserInput?.invoke()
                tracker.move(event.rawX, event.rawY, event.eventTime)?.let { pull(it, event.downTime) }
            }

            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                if (tracker.cancel()) pullListener?.onPullEnd(released = false)
            }

            MotionEvent.ACTION_UP -> {
                // Where it was, only later: a finger that rested before it lifted sent nothing to say so.
                tracker.move(event.rawX, event.rawY, event.eventTime)?.let { pull(it, event.downTime) }
                if (tracker.up()) pullListener?.onPullEnd(released = true)
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            onTouch?.invoke(false)
        }
        return tracker.isClaimed || super.onTouchEvent(event)
    }

    /**
     * Reports [pull]. Once it is claimed the page hears no more of the gesture: with a finger on it as
     * well it would scroll as the pull is taken back up, or take a finger at rest for a long press.
     */
    private fun pull(
        pull: PagePull,
        downTime: Long,
    ) {
        if (pullListener?.onPull(pull) != true || !tracker.claim()) return
        val cancel =
            MotionEvent.obtain(
                downTime,
                SystemClock.uptimeMillis(),
                MotionEvent.ACTION_CANCEL,
                pull.grabX,
                pull.grabY,
                0,
            )
        super.onTouchEvent(cancel)
        cancel.recycle()
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            onUserInput?.invoke()
            onScrollInput?.invoke()
        }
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
        // The volume and media keys come by here too, and do nothing to the page.
        if (!event.isSystem) onUserInput?.invoke()
        if (keyCode in SCROLL_KEYS) onScrollInput?.invoke()
        return super.onKeyDown(keyCode, event)
    }

    /**
     * GeckoView can tell of a page's field and have no connection to it, as for a page that comes back with one that had
     * the focus. The input method would then get every key and could type none: without a connection there is no field.
     */
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? =
        super.onCreateInputConnection(outAttrs).also { if (it == null) outAttrs.inputType = EditorInfo.TYPE_NULL }

    /** GeckoView's own, listened in on: TalkBack and the like scroll the page without a touch. */
    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? {
        val gecko = super.getAccessibilityNodeProvider() ?: return null
        return accessibility?.takeIf { it.page === gecko }
            ?: PageAccessibility(gecko) { onUserInput?.invoke() }.also { accessibility = it }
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
    val canScrollUp = !atTop && scrollableDirections and PanZoomController.SCROLLABLE_FLAG_TOP != 0
    return isLeftToBrowser(handledResult, overscrollDirections) && !canScrollUp
}

/** Whether a touch can pull the page up, in the same way: it cannot scroll further down. */
internal fun canPullUp(
    handledResult: Int,
    scrollableDirections: Int,
    overscrollDirections: Int,
): Boolean =
    isLeftToBrowser(handledResult, overscrollDirections) &&
        scrollableDirections and PanZoomController.SCROLLABLE_FLAG_BOTTOM == 0

private fun isLeftToBrowser(
    handledResult: Int,
    overscrollDirections: Int,
): Boolean {
    val handledByBrowser =
        handledResult == PanZoomController.INPUT_RESULT_HANDLED ||
            handledResult == PanZoomController.INPUT_RESULT_UNHANDLED
    return handledByBrowser && overscrollDirections and PanZoomController.OVERSCROLL_FLAG_VERTICAL != 0
}

/**
 * Follows one touch gesture and turns it into a pull once the engine allowed it and the
 * finger moved down past the touch slop, more down than sideways, or up in the same way. Pure, so tested
 * without a view.
 */
internal class PullGestureTracker(
    private val touchSlop: Float,
) {
    private var gesture = 0
    private var touching = false
    private var allowedDown = false
    private var allowedUp = false

    /** Which way the page is pulled: 1 for down, -1 for up, and 0 while it is not. */
    private var direction = 0
    private val pulling get() = direction != 0

    /** Whether the pull has the gesture to itself, until the next one. */
    var isClaimed = false
        private set
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastTime = 0L
    private var downTime = 0L

    /** From the finger's coordinates to the page's surface, as the finger went down. */
    private var toPageX = 0f
    private var toPageY = 0f

    /** Where the finger was sideways as it began to pull. */
    private var pullX = 0f

    /** Starts a gesture, [pageX] and [pageY] in the page's surface; returns its id for [allow]. */
    fun down(
        x: Float,
        y: Float,
        pageX: Float = x,
        pageY: Float = y,
        time: Long = 0L,
    ): Int {
        gesture++
        allowedDown = false
        allowedUp = false
        direction = 0
        touching = true
        isClaimed = false
        startX = x
        startY = y
        lastX = x
        lastY = y
        lastTime = time
        downTime = time
        toPageX = pageX - x
        toPageY = pageY - y
        return gesture
    }

    /**
     * The engine's answer for [gesture], for a pull [down] and one [up]; answers for an earlier or finished one are ignored.
     * Returns the pull if the finger is already pulling: at rest it sends no more moves.
     */
    fun allow(
        gesture: Int,
        down: Boolean,
        up: Boolean = false,
    ): PagePull? {
        if (gesture != this.gesture || !touching) return null
        allowedDown = down
        allowedUp = up
        return move(lastX, lastY, lastTime)
    }

    /** The pull after a move, or null when this gesture is not one. */
    fun move(
        x: Float,
        y: Float,
        time: Long = 0L,
    ): PagePull? {
        lastX = x
        lastY = y
        lastTime = time
        val dy = y - startY
        if (!pulling) {
            if (!(if (dy > 0f) allowedDown else allowedUp)) return null
            if (abs(dy) <= touchSlop || abs(dy) <= abs(x - startX)) return null
            direction = if (dy > 0f) 1 else -1
            pullX = x
        }
        val far = (dy * direction - touchSlop).coerceAtLeast(0f)
        return PagePull(
            // Never -0, which is no 0 to compare with.
            down = if (far == 0f) 0f else far * direction,
            across = x - pullX,
            grabX = pullX + toPageX,
            grabY = startY + touchSlop * direction + toPageY,
            timeMillis = time,
            downMillis = downTime,
        )
    }

    /** Takes the gesture under way for the pull alone; true the first time, if it is a pull. */
    fun claim(): Boolean {
        if (!pulling || isClaimed) return false
        isClaimed = true
        return true
    }

    /** Ends the gesture; true if it was a pull. */
    fun up(): Boolean = end()

    /** Cancels the gesture (a second finger, or the system took it); true if it was a pull. */
    fun cancel(): Boolean = end()

    private fun end(): Boolean {
        val wasPulling = pulling
        touching = false
        allowedDown = false
        allowedUp = false
        direction = 0
        return wasPulling
    }
}

/** What Gecko scrolls a page for, if the page and its fields leave them alone. */
private val SCROLL_KEYS =
    setOf(
        KeyEvent.KEYCODE_PAGE_DOWN,
        KeyEvent.KEYCODE_PAGE_UP,
        KeyEvent.KEYCODE_MOVE_HOME,
        KeyEvent.KEYCODE_MOVE_END,
        KeyEvent.KEYCODE_SPACE,
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
    )
