package org.iloni.fetch.ui.browser

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.iloni.fetch.R
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchPageEdge
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.FetchTopSafeArea
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.EngineSurface
import org.iloni.fetch.core.engine.PagePull
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.floating.FloatingShadow
import org.iloni.fetch.ui.floating.FloatingTabWindow
import org.iloni.fetch.ui.floating.floatingPage
import org.iloni.fetch.ui.split.SPLIT_FIRST_TAG
import org.iloni.fetch.ui.split.SPLIT_SECOND_TAG
import org.iloni.fetch.ui.split.SplitAxis
import org.iloni.fetch.ui.split.SplitView
import org.iloni.fetch.ui.split.focusesPane
import org.iloni.fetch.ui.split.paneBlur
import org.iloni.fetch.ui.split.splitArea
import org.iloni.fetch.ui.split.splitPane
import org.iloni.fetch.ui.tabs.PageInsets
import org.iloni.fetch.ui.tabs.SwitcherPull
import org.iloni.fetch.ui.tabs.TabPictures
import org.iloni.fetch.ui.tabs.pageInsets
import org.iloni.fetch.ui.tabs.recordedFor
import kotlin.math.roundToInt

/**
 * The page area: the active tab's page and, for a moment after a switch, the one before it
 * ([PageStack]). Only the active tab's page takes touches, keeps focus and speaks to
 * accessibility services. The page the user sees is recorded into [edge] for the status bar.
 * While a swipe slides between tabs ([PageSlide]), the pages move side by side.
 *
 * In split view the active tab's page and its companion are both live, each in its pane of [split],
 * and a touch in the companion gives its tab the focus ([onFocusPane]) before the page sees it.
 *
 * The page gives way to a [back] gesture that will take a step in its tab ([pageBack]), and is recorded for the tab
 * switcher to show under the finger while a [pull] takes it there, as is the one beside it.
 *
 * [newTabPage] draws Fetch's own page over a blank one. While one [comes in][newTabArriving], the engine's
 * blank surface under it is left out: it would hide what the page grows over. [onCover] tells, for the active tab,
 * whether its page's cover looks as it will stay.
 *
 * Every page in sight ends above the keyboard while one of them has the focus, or while [finding][isFinding] in the page.
 * With one pane above the other that is the focused one alone: the lower rises over the upper ([SplitView.clear]).
 *
 * Over all of them is the floating tab's page, in its [window], which gives and takes the focus as a pane does
 * ([windowHasFocus]). Only the page with the focus gives way to the keyboard then.
 *
 * While nothing else has a use for the keyboard's keys, the page the bar is for [takes them][takesKeys] as it comes up.
 */
@Composable
internal fun PageStage(
    stack: PageStack,
    pictures: TabPictures,
    backend: RenderBackend,
    edge: FetchPageEdge,
    pictureInPicture: Boolean,
    onPull: (PagePull) -> Boolean,
    onPullEnd: (released: Boolean) -> Unit,
    onCover: (PageCoverState) -> Unit,
    newTabPage: @Composable (content: PageContent, isActive: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    split: SplitView = remember { SplitView() },
    newTabArriving: Boolean = false,
    onFocusPane: (tabId: String) -> Unit = {},
    back: BackPreview? = null,
    pull: SwitcherPull? = null,
    isFinding: Boolean = false,
    window: FloatingTabWindow? = null,
    windowHasFocus: Boolean = false,
    takesKeys: Boolean = false,
    focusReleases: Int = 0,
) {
    // The bar's own keyboard, and a sheet's, only cover the page. Find in page needs what it finds in sight.
    var hasFocus by remember { mutableStateOf(false) }
    val keyboardHeight by rememberKeyboardHeight()
    val risen = if (hasFocus || isFinding) keyboardHeight else 0
    val keyboard = if (windowHasFocus) 0 else risen
    val layers = stack.layers
    val slide = stack.slide
    val gap = with(LocalDensity.current) { SLIDE_GAP.toPx() }
    split.clear(keyboard, stack.current?.side, least = with(LocalDensity.current) { LEAST_OVER_KEYBOARD.toPx() })
    val motion = FetchTheme.motion
    val insets = pageInsets()
    Box(
        modifier
            .onFocusChanged {
                hasFocus = it.hasFocus
            }.splitArea(split)
            .onSizeChanged { slide.measure(it.width.toFloat(), gap) },
    ) {
        val floating = stack.floating.takeIf { window != null }
        for (layer in (layers + listOfNotNull(floating)).sortedBy { it.order }) {
            // Its view stays as the page goes from active to leaving, or back, and a new tab page
            // stays as it is from one new tab to the next.
            key(layer.order) {
                val isFloating = layer === floating
                val isActive = layer === stack.current
                val isLive =
                    if (isFloating) window?.isLive == true else isActive || layer === stack.companion
                // A lone page is one of two as well, while there is a window over it.
                val hasBar = if (isFloating) windowHasFocus else isActive && !windowHasFocus
                val content = layer.content
                val session = content.session
                val page by session.collectState()
                val surfacePainted by session.collectSurfacePainted()
                val latest = rememberPageCover(content.tabId, page, content.opening, surfacePainted, pictures)
                // A page on its way out stays as it was seen, though its tab may close under it.
                val kept = remember { KeptCover(latest) }
                if (isLive || session == null) kept.cover = latest
                val cover = kept.cover
                var area by remember { mutableStateOf(Size.Zero) }
                // One above the other, panes are as wide as the whole page area, and show the top of what it would.
                val whole =
                    if (layer.side == null || split.room.axis == SplitAxis.Across) {
                        Size.Zero
                    } else {
                        split.area.run { Size(width - insets.left - insets.right, height - insets.top) }
                    }
                val hasPicture = cover.picture?.fits(area, whole) ?: false
                SideEffect {
                    // A picture stands in at once for a page still to load; one that is loaded is
                    // worth the wait for its first frame, rather than going soft and sharp again.
                    layer.isReady =
                        content.showsNewTabPage || !cover.visible || (hasPicture && !page.hasPainted)
                    if (isActive) onCover(cover)
                }
                val side = layer.side
                val pane = layer.pane
                pane.layOut(split.restOf(side, isActive), split)
                key(pane) {
                    pane.Follow(
                        view = split,
                        motion = motion,
                        target = { split.targetOf(layer.side, layer === stack.current, layer.isClosing) },
                        onRest = {
                            layer.isLanding = false
                            stack.prune()
                        },
                    )
                }
                val isBelow = side == SplitSlot.Second && split.room.axis == SplitAxis.Down
                // The page's own color goes on where the page ends before its pane, as the divider is dragged.
                var ground by remember { mutableStateOf<Color?>(null) }
                val outgrows =
                    if (isFloating) {
                        window?.edge?.run { isResizing || opensInPlace } == true
                    } else {
                        // Under an open window too: its page may go beside this one at any time.
                        isLive && split.room.axis == SplitAxis.Down &&
                            (split.isDividing || split.isRaised || window?.isInFront == true)
                    }
                LaunchedEffect(session, outgrows) {
                    if (outgrows) ground = session?.samplePageEdgeColors()?.let { Color(it.bottom) }
                }
                val height =
                    when {
                        // Over all the others, and what a swipe shows of them.
                        isFloating -> layers.size + 2

                        // Over the pane beside it while it has the whole screen for a video.
                        isActive && split.isMaximized -> layers.size + 1

                        layer.isLanding -> layers.size + 1

                        // Over the upper pane, into which the keyboard can have it rise.
                        isBelow && isLive -> layers.size

                        else -> layers.indexOf(layer)
                    }
                val letsTouchesThrough = stack.isFadingOverActive(layer)
                val blur =
                    if (isFloating) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier.fillMaxSize().paneBlur(split, pane, side, isActive, layer.isClosing)
                    }
                // The page a step back brings in takes over where the last one is, and they
                // settle together; one that Back is not for has no part in it.
                val cue = back.takeIf { hasBar || !isLive }
                val placed =
                    if (window != null && isFloating) {
                        val veil = with(FetchTheme.colors) { if (content.isPrivate) privateSurface else background }
                        Modifier.floatingPage(window) { ground ?: veil }.pageBack(cue, inPane = true)
                    } else {
                        Modifier
                            .pageBack(cue, inPane = side != null)
                            .slidingPage(slide, layer.slot, fade = { layer.alpha.value })
                            .splitPane(
                                view = split,
                                motion = pane,
                                side = side,
                                isActive = isActive,
                                isClosing = layer.isClosing,
                                isPrivate = content.isPrivate,
                                ground = { ground },
                                isPaired = stack.companion != null && !windowHasFocus,
                            )
                    }
                val tag =
                    when {
                        isFloating -> FLOATING_PAGE_TAG
                        side == SplitSlot.First -> SPLIT_FIRST_TAG
                        side == SplitSlot.Second -> SPLIT_SECOND_TAG
                        window?.isInFront == true -> STAGE_PAGE_TAG
                        else -> null
                    }
                Box(
                    Modifier
                        .fillMaxSize()
                        .zIndex(height.toFloat())
                        .then(placed)
                        .focusesPane(
                            // Not before the pane is in sight: a touch then is for what is over it.
                            tag = tag.takeIf { isLive && layer.isRevealed },
                            isActive = hasBar,
                            title = if (isFloating) stringResource(R.string.floating_pane, page.title) else page.title,
                            onFocus = { layer.content.tabId?.let(onFocusPane) },
                        ).leaving(!isLive, letsTouchesThrough = letsTouchesThrough),
                ) {
                    // The window's page is a picture for as long as it is one in the background.
                    if ((session != null || isFloating) && !(newTabArriving && content.showsNewTabPage)) {
                        // The page stays clear of the status bar, which shows the page's top edge
                        // blurred under glass, until the page goes fullscreen.
                        FetchTopSafeArea(
                            enabled = side == null && !isFloating && !page.isFullScreen && !pictureInPicture,
                            modifier = Modifier.fillMaxSize(),
                            edge = edge.takeIf { side == null && layer === stack.shown },
                        ) {
                            // Under Fetch's own page this one is blank, and not what the finger takes.
                            // One let go of over the window's place is still on its way there, as it was then.
                            val isTaken =
                                !content.showsNewTabPage &&
                                    if (isFloating) pull?.page(content.tabId) != null else isLive
                            val pageBottom = split.restOf(side, isActive)?.let { split.area.bounds(it).bottom }
                            val below = pageBottom?.let { (split.area.height - it).roundToInt() } ?: 0
                            // The upper pane stays as it is under the lower one, which the keyboard is for.
                            val gives = isActive || side == null || split.room.axis == SplitAxis.Across
                            val covered =
                                when {
                                    isFloating -> if (windowHasFocus) window?.coveredBy(risen) ?: 0 else 0
                                    gives -> keyboardOver(keyboard, below, area.height.roundToInt())
                                    else -> 0
                                }
                            Box(if (isTaken && pull != null) blur.recordedFor(pull, content.tabId) else blur) {
                                val shown = Modifier.fillMaxSize().onSizeChanged { area = it.toSize() }
                                if (session == null) {
                                    Box(shown)
                                } else {
                                    EngineSurface(
                                        session = session,
                                        modifier =
                                            shown
                                                .shorterBy(covered)
                                                .takesKeys(
                                                    takesKeys && hasBar && !content.showsNewTabPage,
                                                    { keyboardHeight },
                                                    focusReleases,
                                                    onTake = session::holdKeyboard,
                                                ),
                                        backend = backend,
                                        onPull = { isActive && onPull(it) },
                                        onPullEnd = { if (isActive) onPullEnd(it) },
                                        keyboard = covered,
                                    )
                                }
                                // Out of sight there is nothing to cover, nor a fade to finish in sight.
                                if (layer.isRevealed) {
                                    PageCover(
                                        cover = cover,
                                        isPrivate = content.isPrivate,
                                        modifier = Modifier.fillMaxSize(),
                                        whole = whole,
                                        looks = pull?.covers.takeIf { isLive },
                                        speaks = hasBar,
                                    )
                                }
                            }
                        }
                    }
                    if (content.showsNewTabPage) {
                        // In a pane it is clear of the system's bars.
                        val beyond = if (side == null) pageInsets() else PageInsets()
                        val isTaken = isLive && !isFloating
                        Box(if (isTaken && pull != null) blur.recordedFor(pull, content.tabId, beyond) else blur) {
                            newTabPage(content, isActive)
                        }
                    }
                    // Over all of it: what is let through is not for the page on its way out as well.
                    if (letsTouchesThrough) Box(Modifier.fillMaxSize().pointerInput(Unit) {})
                }
            }
        }
        if (window != null && floating != null) {
            FloatingShadow(window, Modifier.fillMaxSize().zIndex(layers.size + 1f))
        }
        for (face in stack.faces) {
            key(face) {
                PageFaceContent(
                    face = face,
                    newTabPage = newTabPage,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .zIndex(layers.size.toFloat())
                            .slidingPage(slide, face.slot),
                )
            }
        }
    }
}

/** Between two pages at full size; as cards they stand a little further apart ([slidingPage]). */
private val SLIDE_GAP = 8.dp

/** The least that the keyboard leaves of a lower pane. */
private val LEAST_OVER_KEYBOARD = 200.dp

/** The cover a page had while its tab was active. Not state: it changes as its page composes. */
private class KeptCover(
    var cover: PageCoverState,
)

/**
 * For a page on its way out, once [isLeaving]: it is a picture of the tab, nothing more. It keeps touches from
 * what is under it, unless it [letsTouchesThrough].
 */
@Composable
internal fun Modifier.leaving(
    isLeaving: Boolean,
    tag: String = LEAVING_PAGE_TAG,
    letsTouchesThrough: Boolean = false,
): Modifier {
    val focus = LocalFocusManager.current
    var hasFocus by remember { mutableStateOf(false) }
    // Keys must not reach the last tab's page. Focus that has moved on, to the bar, stays there.
    LaunchedEffect(isLeaving) { if (isLeaving && hasFocus) focus.clearFocus(force = true) }
    val followed = onFocusChanged { hasFocus = it.hasFocus }
    if (!isLeaving) return followed
    val picture = followed.clearAndSetSemantics { testTag = tag }
    if (letsTouchesThrough) return picture.then(SharedTouchesElement)
    return picture
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
}

/** Has the pages under this one, its siblings, take part in the touches on it. Compose otherwise stops at the first. */
private data object SharedTouchesElement : ModifierNodeElement<SharedTouchesNode>() {
    override fun create() = SharedTouchesNode()

    override fun update(node: SharedTouchesNode) = Unit
}

private class SharedTouchesNode :
    Modifier.Node(),
    PointerInputModifierNode {
    override fun sharePointerInputWithSiblings() = true

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize,
    ) = Unit

    override fun onCancelPointerInput() = Unit
}

// Keyed by the session: the state would otherwise start as the last session's and show it, under
// the new tab, until the new flow is first collected a frame later.

@Composable
internal fun EngineSession?.collectState() = (this?.state ?: NoSession).collectAnew()

@Composable
internal fun EngineSession?.collectSurfacePainted() = (this?.surfacePainted ?: NoSurface).collectAnew()

/**
 * What this has now, from the first moment on when it is another flow than before. By a `key` of the session, two
 * readers of the same one side by side would be mixed up, and Compose crashes once one of them goes on to another.
 */
@Composable
private fun <T> StateFlow<T>.collectAnew(): State<T> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state = remember(this) { mutableStateOf(value) }
    LaunchedEffect(this, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { collect { state.value = it } }
    }
    return state
}

private val NoSession: StateFlow<EngineSessionState> = MutableStateFlow(EngineSessionState())
private val NoSurface: StateFlow<Boolean> = MutableStateFlow(false)

/** The page that a floating tab's window stands over, where it fills the screen. */
const val STAGE_PAGE_TAG = "stage_page"

/** The page of a floating tab, in its window. */
const val FLOATING_PAGE_TAG = "floating_page"

/** A page that is still on screen, though its tab is no longer the active one. */
const val LEAVING_PAGE_TAG = "leaving_page"
