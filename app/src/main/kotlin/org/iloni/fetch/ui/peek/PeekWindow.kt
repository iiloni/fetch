package org.iloni.fetch.ui.peek

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.R
import org.iloni.fetch.browser.LinkPeek
import org.iloni.fetch.browser.PeekEnd
import org.iloni.fetch.browser.PeekPlace
import org.iloni.fetch.core.data.settings.PreviewExpansion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.animateFractionAsState
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassSource
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.EngineSurface
import org.iloni.fetch.core.engine.PageEdgeColors
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.HoldTooltipState
import org.iloni.fetch.ui.bar.BarAnchor
import org.iloni.fetch.ui.bar.GestureAction
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.bar.lentWhile
import org.iloni.fetch.ui.bar.recordingInto
import org.iloni.fetch.ui.bar.webHost
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.browser.collectState
import org.iloni.fetch.ui.browser.collectSurfacePainted
import org.iloni.fetch.ui.browser.isOnWeb
import org.iloni.fetch.ui.browser.rememberKeyboardHeight
import org.iloni.fetch.ui.browser.rememberPageCover
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.displayUrl
import org.iloni.fetch.ui.window.BoundsShape
import org.iloni.fetch.ui.window.DragAway
import org.iloni.fetch.ui.window.FloatingWindow
import org.iloni.fetch.ui.window.drawFloating
import org.iloni.fetch.ui.window.floatingWindowPlan
import kotlin.math.roundToInt

internal class PeekActions(
    /** The user is done with it. */
    val onClose: () -> Unit,
    /** Puts it aside, its page as it is, for the pill over the bar to bring back. */
    val onPark: () -> Unit,
    /** Keeps the page, live, in a tab of its own, in the place of the page it is over, beside that or in a window over it. */
    val onKeep: (PeekPlace) -> Unit,
    /** Told when it is gone, and no tab has its page, while that had the focus: any keyboard that is up was for it. */
    val onFocusLeft: () -> Unit = {},
    /** Which of the first two the expand button does. Held, it does the other. */
    val expansion: PreviewExpansion = PreviewExpansion.NewTab,
    /** Whether there is room for it in a split view with the page. */
    val canSplit: Boolean = false,
    /** Whether there is room for it in a floating tab's window over the page. */
    val canFloat: Boolean = false,
    /** Offers the page it shows to other apps, over the preview. */
    val onShare: (title: String, url: String) -> Unit = { _, _ -> },
    val onCopy: (url: String) -> Unit = {},
)

/**
 * The preview as the screen has it. One that ends because its page opened a window stays as it was until [letGo],
 * while the window it is in gets ready to open to the page's size, as it does before the user keeps one.
 */
@Stable
internal class PeekInSight {
    private var last by mutableStateOf<LinkPeek?>(null)

    /** The preview to show, given the one that is [open]. None is made to wait unless it [mayStay]. */
    fun of(
        open: LinkPeek?,
        mayStay: Boolean,
    ): LinkPeek? {
        if (open != null || !mayStay || last?.opened == null) last = open
        return last
    }

    fun letGo() {
        last = null
    }
}

/** Where a kept page goes that does not fill the page area, and how round it is there, at its [foot] too. In pixels. */
@Immutable
internal data class KeptPlace(
    val bounds: Rect,
    val corner: Float,
    val foot: Float = corner,
)

/** What the screen knows of a preview that its page becomes a tab of. */
internal class PeekHandover(
    /** Whether the tab that has the kept page is the active one and has drawn it. Snapshot state. */
    val isDrawn: (LinkPeek) -> Boolean,
    /** Whether that tab, or the window its page opened, is in its place on screen. Snapshot state. */
    val isShown: (LinkPeek) -> Boolean,
    /** Returns once another page than those is the active tab's. */
    val awaitLeft: suspend (LinkPeek) -> Unit,
    /** Told while the window opens to the page's size, over the page it leaves. */
    val onGrowing: (Boolean) -> Unit,
    /** Told once the page has its size, and the bar is in its place. */
    val onLanded: () -> Unit = {},
    /** The split view's pane that has the page it is over, or the floating tab's window, if one of them does. */
    val pane: () -> KeptPlace? = { null },
    /** Where the page would be in the floating tab's window, on a screen that large; null without room for one. */
    val window: (IntSize) -> KeptPlace? = { null },
    /** Told the colors along the page's edges, for the tab it is about to be in. */
    val onColors: (PageEdgeColors) -> Unit = {},
    /** Told what is behind the status bar's icons while the growing window has reached them, and null once it has not. */
    val onBehindStatusBar: (Color?) -> Unit = {},
)

/**
 * A link's page in a window that floats over the page it is in (spec: Link peek), with its controls outside
 * it: close, park, the site, which is also what it is dragged by and has a [menu][PeekMenu], share where there is
 * room for it, split view, a floating window and expand. It grows out of the link, and the page under it dims. The page is live: it
 * scrolls, and its links open in the window. It can also become a floating tab's, whose window it turns into.
 *
 * Close, a tap outside, [Back][back] or a drag on the controls to a side takes the window back
 * into its link, leaving nothing in the tabs or history. Park, a drag on the controls up or down, or a pull on a page
 * that cannot scroll any further that way has it shrink into the pill at the [dock] and wait there, and it comes back
 * out of that one. Expand has it grow to the page's own size
 * instead, a picture of it standing in until the tab's page, which is the same one, has drawn under it, while the site
 * turns into the [bar] ([PeekBar]). On the way it takes in the status bar as well, in the page's color there. It does the
 * same by itself when the page has [opened a window][LinkPeek.opened], which is then what comes up under it.
 *
 * It lies under the bar, which comes back over the growing page. Its Back step is the caller's to handle.
 */
@Composable
internal fun PeekWindow(
    peek: LinkPeek?,
    actions: PeekActions,
    back: BackPreview,
    handover: PeekHandover,
    tooltips: HoldTooltipState,
    modifier: Modifier = Modifier,
    bar: BarAnchor = remember { BarAnchor() },
    dock: PeekDock = remember { PeekDock() },
    backend: RenderBackend = RenderBackend.Default,
) {
    val haptics = FetchTheme.haptics
    // One that was there before the screen was, as after a recreation, does not come in again. Parked, it does.
    var first by remember { mutableStateOf(peek) }
    // The peek that was open, on its way out.
    var last by remember { mutableStateOf(peek) }
    if (peek != null && last !== peek) last = peek
    LaunchedEffect(peek) {
        if (peek == null) {
            first = null
        } else if (peek !== first) {
            haptics.sheetOpen()
        }
    }
    val shown = last ?: return
    key(shown) {
        PeekContent(
            peek = shown,
            isOpen = peek === shown,
            startsOpen = shown === first,
            actions = actions,
            back = back,
            handover = handover,
            tooltips = tooltips,
            bar = bar,
            dock = dock,
            backend = backend,
            onLeave = { if (last === shown) last = null },
            modifier = modifier,
        )
    }
}

@Composable
private fun PeekContent(
    peek: LinkPeek,
    isOpen: Boolean,
    startsOpen: Boolean,
    actions: PeekActions,
    back: BackPreview,
    handover: PeekHandover,
    tooltips: HoldTooltipState,
    bar: BarAnchor,
    dock: PeekDock,
    backend: RenderBackend,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val window = remember { FloatingWindow(scope, back = { back.progress }, startsOpen = startsOpen) }
    val morph = remember(bar) { PeekBarMorph(window, bar) }
    val page by peek.session.collectState()
    val surfacePainted by peek.session.collectSurfacePainted()
    // As a tab's page: the engine's blank colors never show, but one that draws nothing it counts as content does.
    val isDrawn = !rememberPageCover(null, page, opening = page.isBlank, surfacePainted, pictures = null).visible
    var picture by remember { mutableStateOf<PagePicture?>(null) }
    val open by rememberUpdatedState(isOpen)
    val latestDrawn by rememberUpdatedState(isDrawn)
    val latestHandover by rememberUpdatedState(handover)
    val latestOnLeave by rememberUpdatedState(onLeave)
    val pageArea = rememberPageArea()
    val screen = remember { ScreenPlace() }
    val latestActions by rememberUpdatedState(actions)
    // One function for good: a new one would have a drag under way start over.
    val dismiss = remember { { latestActions.onClose() } }
    val park = remember { { latestActions.onPark() } }
    val haptics by rememberUpdatedState(FetchTheme.haptics)
    val drag =
        remember(window) {
            PeekDrag(window, { haptics }) { way -> if (way == DragAway.Sideways) dismiss() else park() }
        }
    // Where the pill was that it comes back out of. By the time it goes again, that is gone.
    var pill by remember { mutableStateOf(dock.bounds.takeIf { peek.isReturned && !startsOpen && it != Rect.Zero }) }
    val isDocking = peek.isReturned || (!isOpen && peek.end == PeekEnd.Parked)
    DisposableEffect(dock, isDocking) {
        if (isDocking) dock.share = { window.handedOver }
        onDispose { if (isDocking) dock.share = null }
    }
    var inPlace by remember { mutableStateOf(false) }
    var keptIn by remember { mutableStateOf(PeekPlace.NewTab) }
    // The pane or the window it opens to, rather than the whole page's area.
    var keptAt by remember { mutableStateOf<KeptPlace?>(null) }
    // The whole page's area, if it opens to that: then the status bar above is the page's too.
    var openedArea by remember { mutableStateOf<Rect?>(null) }

    /** Where a page kept in [place] goes. */
    fun placeOf(place: PeekPlace): Rect {
        val at =
            when (place) {
                PeekPlace.ThisTab -> latestHandover.pane()
                PeekPlace.Floating -> latestHandover.window(screen.size)
                PeekPlace.NewTab, PeekPlace.Beside -> null
            }
        keptAt = at
        val area = pageArea(screen.size, density)
        openedArea = area.takeIf { at == null }
        return at?.bounds ?: area
    }

    fun land() {
        morph.end()
        latestHandover.onLanded()
    }

    var hasFocus by remember { mutableStateOf(false) }
    // As it was when it ended: a page that went from under it takes its surface, and the focus, along at once.
    val hadFocus = remember(isOpen) { hasFocus }
    LaunchedEffect(isOpen) {
        if (!isOpen && hadFocus && peek.end != PeekEnd.Kept) latestActions.onFocusLeft()
    }

    // The floating window has moves of its own meanwhile: a fold has it at another edge, a keyboard makes it shorter.
    val turnsIntoWindow = window.isFilling && keptIn == PeekPlace.Floating
    LaunchedEffect(turnsIntoWindow) {
        if (!turnsIntoWindow) return@LaunchedEffect
        snapshotFlow { latestHandover.window(screen.size) }.collect { at ->
            if (at == null || at == keptAt) return@collect
            keptAt = at
            window.refill(at.bounds)
        }
    }

    BackPreviewSurface(back, isOpen)
    DisposableEffect(Unit) {
        onDispose {
            latestHandover.onGrowing(false)
            latestHandover.onBehindStatusBar(null)
            land()
        }
    }
    LaunchedEffect(window) {
        snapshotFlow {
            // From where it fades, what is under it is what counts.
            val isOver =
                window.isFilling && window.pose.alpha == 1f && openedArea?.let(window::reachesStatusBar) == true
            picture?.top.takeIf { isOver }
        }.collect { latestHandover.onBehindStatusBar(it) }
    }
    LaunchedEffect(isOpen) {
        if (isOpen) {
            window.open()
            if (pill != null) {
                pill = null
                window.origin = null
            }
            return@LaunchedEffect
        }
        // A bar that stays away, as while the page's keyboard is up, comes in its own way later.
        val missing =
            launch {
                awaitDrawn()
                if (bar.bounds == Rect.Zero) morph.end()
                morph.awaitPassed()
            }
        when {
            peek.end == PeekEnd.Dismissed -> {
                window.leave()
            }

            peek.end == PeekEnd.Parked -> {
                // For its way back, until the page has drawn again. The page does not wait for it.
                val capturing =
                    launch {
                        if (latestDrawn) {
                            peek.picture = withTimeoutOrNull(CAPTURE_TIMEOUT_MS) { peek.session.captureFrame() }
                        }
                    }
                window.leave(into = { dock.bounds.takeIf { it != Rect.Zero }?.translate(-morph.origin) })
                capturing.join()
            }

            peek.end == PeekEnd.Kept && inPlace -> {
                coroutineScope {
                    launch {
                        window.finishFilling()
                        land()
                    }
                    window.fadeOut()
                }
            }

            peek.end == PeekEnd.Kept && window.isFilling -> {
                coroutineScope {
                    val handingOver =
                        launch {
                            window.finishFilling()
                            land()
                            // Drawn before it is let in, the tab's page needs no cover, which would show through the fade.
                            withTimeoutOrNull(HANDOVER_TIMEOUT_MS) {
                                // A window opens as from any tab: the page before it waits no longer than usual.
                                if (peek.opened == null) snapshotFlow { latestHandover.isDrawn(peek) }.first { it }
                                latestHandover.onGrowing(false)
                                snapshotFlow { latestHandover.isShown(peek) }.first { it }
                                awaitDrawn()
                            }
                        }
                    // The bar and Back work by now. Over the page the user has gone on to, the picture has no business.
                    val watching =
                        launch {
                            latestHandover.awaitLeft(peek)
                            handingOver.cancel()
                        }
                    handingOver.join()
                    watching.cancel()
                }
                latestHandover.onGrowing(false)
                coroutineScope {
                    // The user may have gone on before the address was there: it still goes all the way.
                    launch {
                        window.finishFilling()
                        land()
                    }
                    window.fadeOut()
                }
            }
        }
        missing.cancel()
        latestHandover.onGrowing(false)
        latestOnLeave()
    }

    /** Has the window open to the page's size, then its page be a tab's. One that goes beside the page only makes way. */
    fun keep(place: PeekPlace) {
        val staysInPlace = place == PeekPlace.Beside
        if (!open || window.isLeaving) return
        scope.launch {
            val isPageDrawn = latestDrawn
            val reading =
                async {
                    if (!isPageDrawn) return@async null
                    withTimeoutOrNull(CAPTURE_TIMEOUT_MS) { peek.session.samplePageEdgeColors() }
                }
            val pixels =
                if (isPageDrawn) {
                    withTimeoutOrNull(CAPTURE_TIMEOUT_MS) { peek.session.captureFrame() }
                } else {
                    null
                }
            val colors = reading.await()
            if (!open || window.isLeaving) return@launch
            keptIn = place
            val bounds = if (staysInPlace) null else placeOf(place)
            picture =
                PagePicture(
                    image = pixels?.asImageBitmap(),
                    below = pixels?.bottomColor(),
                    // As the status bar has it: the page's very top, or its background once that is scrolled away.
                    top =
                        colors?.let { Color(if (peek.session.scroll.value.scrollY == 0) it.top else it.background) },
                    keepsSize = pixels != null && bounds != null && bounds.width <= pixels.width * NEAR_WIDTH,
                )
            inPlace = staysInPlace
            // A SurfaceView cannot wait under the page before it: this covers the change.
            val atOnce = !staysInPlace && !backend.supportsBackdropBlur
            window.fill(bounds, atOnce)
            // The page leaves this window's surface empty the moment it is a tab's, and that can be drawn before the
            // tab has it on screen. So the picture has to be there first.
            awaitDrawn()
            if (!open) return@launch
            latestHandover.onGrowing(!staysInPlace)
            // There is no way for the site to go along with a window that is there at once.
            if (!atOnce) morph.begin()
            colors?.let(latestHandover.onColors)
            latestActions.onKeep(place)
            if (peek.end != PeekEnd.Kept) morph.end()
        }
    }

    val hasOpened = isOpen && peek.opened != null
    LaunchedEffect(hasOpened) { if (hasOpened) keep(PeekPlace.NewTab) }

    val colors = FetchTheme.colors
    val ground = if (peek.isPrivate) colors.privateSurface else colors.background
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .onPlaced { place ->
                val before = screen.size
                screen.settle(place.size, density)
                morph.origin = place.positionInRoot()
                // Folded or turned on its way.
                if (window.isFilling && !inPlace && before != place.size) window.refill(placeOf(keptIn))
                // After a fold or a turn the link is no longer where it was.
                window.origin =
                    if (peek.isReturned) {
                        pill?.takeIf { screen.isAsOpened }?.translate(-morph.origin)
                    } else {
                        peek.origin
                            ?.takeIf { screen.isAsOpened && !startsOpen }
                            ?.translate(-place.positionInWindow())
                            ?.atLeast(MIN_ORIGIN_PX)
                    }
            },
    ) {
        val size = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val screenSize = DpSize(maxWidth, maxHeight)
        val controls =
            density.floatingWindowPlan(screenSize, clearArea(size, WindowInsets.ime.getBottom(density)), BUTTON_ROWS)
        // The page is laid out once as the keyboard comes and once as it goes, while the controls ride on it.
        val room = density.floatingWindowPlan(screenSize, clearArea(size, rememberKeyboardHeight().value), BUTTON_ROWS)
        val without = density.floatingWindowPlan(screenSize, clearArea(size, 0), BUTTON_ROWS)
        val plan = controls.copy(window = room.window)
        SideEffect {
            window.motion = motion
            window.rest = plan.window
        }
        val controlsAt by rememberUpdatedState(plan.controls.topLeft)
        val scrim = colors.scrim
        Box(Modifier.fillMaxSize().drawBehind { drawRect(scrim, alpha = window.pose.presence) })
        if (isOpen) DismissScrim(dismiss, Modifier.testTag(PEEK_SCRIM_TAG))
        if (isOpen || !window.isFilling) {
            val title = stringResource(R.string.peek_title)
            val edge = colors.glassBorder
            Box(
                Modifier
                    .placedAt(plan.window)
                    .graphicsLayer { drawFloating(window, WINDOW_RADIUS) }
                    .testTag(PEEK_WINDOW_TAG)
                    .onFocusChanged { hasFocus = it.hasFocus }
                    .then(if (isOpen) Modifier.semantics { paneTitle = title } else Modifier.clearAndSetSemantics {})
                    .consumeTaps()
                    .background(ground)
                    .drawWithContent {
                        drawContent()
                        // Lifts it off a page of its own color. It is drawn at the window's scale.
                        val scale = (window.pose.bounds.width / this.size.width).coerceAtLeast(0.01f)
                        drawRoundRect(
                            color = edge,
                            size = Size(this.size.width, window.pose.bounds.height / scale),
                            cornerRadius = CornerRadius(WINDOW_RADIUS.toPx() / scale),
                            style = Stroke(EDGE_WIDTH.toPx() * 2 / scale),
                        )
                    },
            ) {
                PeekPage(
                    peek,
                    page,
                    isDrawn,
                    window,
                    ground,
                    backend,
                    isOpen,
                    keyboard = (without.window.height - plan.window.height).roundToInt(),
                    onPark = park,
                    density,
                )
            }
        }
        if (window.isFilling) {
            KeptPage(
                window,
                picture,
                ground,
                keptAt,
                openedArea,
                Modifier.fetchGlassSource(FetchTheme.glass),
            )
        }
        var menuOpen by remember { mutableStateOf(false) }
        val takesMenu = isOpen && !window.isFilling
        LaunchedEffect(takesMenu) { if (!takesMenu) menuOpen = false }
        // Of the page that is there, as in the browser's own menu, whatever is on its way.
        val share = { latestActions.onShare(page.title, page.url) }
        val siteItems =
            listOf(
                MenuItem(
                    label = stringResource(R.string.link_copy),
                    icon = FetchIcons.Copy,
                    onClick = {
                        menuOpen = false
                        latestActions.onCopy(page.url)
                    },
                    enabled = page.isOnWeb,
                    tag = PEEK_MENU_COPY_TAG,
                ),
                MenuItem(
                    label = stringResource(R.string.link_share),
                    icon = FetchIcons.Share,
                    onClick = {
                        menuOpen = false
                        share()
                    },
                    enabled = page.isOnWeb,
                    tag = PEEK_MENU_SHARE_TAG,
                ),
            )
        val isRoomy = plan.controlsBeside || plan.controls.width >= with(density) { ROOMY_ROW.toPx() }
        PeekControls(
            peek = peek,
            page = page,
            isOpen = isOpen,
            beside = plan.controlsBeside,
            tooltips = tooltips,
            morph = morph,
            onClose = dismiss,
            onPark = park,
            expansion = actions.expansion,
            onKeep = ::keep,
            canSplit = actions.canSplit,
            canFloat = actions.canFloat,
            isRoomy = isRoomy,
            onShare = share,
            siteItems = siteItems,
            onOpenMenu = { menuOpen = true },
            modifier =
                Modifier
                    .placedAt(plan.controls)
                    .then(if (isOpen) Modifier.dragsAway(drag) { controlsAt } else Modifier)
                    // Moved inside what hears the finger, so that it never moves under it.
                    .graphicsLayer {
                        val shift = window.pose.controlsShift
                        translationX = shift.x
                        translationY = shift.y
                    }.fetchGlassFade { window.pose.controlsAlpha },
        )
        if (window.isFilling) PeekBar(morph)
        PeekMenu(
            open = menuOpen && takesMenu,
            url = page.url.takeUnless { page.isBlank } ?: peek.url,
            items = siteItems,
            anchor = { morph.siteBounds.translate(-morph.origin) },
            onDismiss = { menuOpen = false },
        )
    }
}

/** The live page, its load and, until it has painted, Fetch's own ground over it. */
@Composable
private fun PeekPage(
    peek: LinkPeek,
    page: EngineSessionState,
    isDrawn: Boolean,
    window: FloatingWindow,
    ground: Color,
    backend: RenderBackend,
    isOpen: Boolean,
    keyboard: Int,
    onPark: () -> Unit,
    density: Density,
) {
    val motion = FetchTheme.motion
    // What it looked like before it was parked, for a page that comes back and has yet to draw.
    val before = remember(peek) { peek.picture?.asImageBitmap() }
    LaunchedEffect(isDrawn, isOpen) { if (isDrawn && isOpen) peek.picture = null }
    Box(Modifier.fillMaxSize()) {
        // Its session stays open for as long as it takes the window to leave, unless the page went from under it.
        if (isOpen || peek.end == PeekEnd.Dismissed || peek.end == PeekEnd.Parked) {
            val pull = rememberPeekPull(peek.session, window, onPark)
            EngineSurface(
                session = peek.session,
                modifier = Modifier.fillMaxSize(),
                backend = backend,
                onPull = { at -> isOpen && pull.onPull(at, window.rest.topLeft, density) },
                onPullEnd = { released -> if (isOpen) pull.onEnd(released, density) },
                pullsUp = true,
                keyboard = keyboard,
            )
        }
        // A SurfaceView trails behind a window that moves, so it waits for it to rest.
        val covered = !isDrawn || (!backend.supportsBackdropBlur && !window.isAtRest)
        val cover = animateFloatAsState(if (covered) 1f else 0f, motion.quick(), label = "peekCover")
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = cover.value }
                .background(ground)
                .drawBehind {
                    val image = before ?: return@drawBehind
                    val drawn = IntSize(size.width.roundToInt(), (size.width * image.height / image.width).roundToInt())
                    drawImage(image, dstSize = drawn, filterQuality = FilterQuality.Medium)
                },
        )
        PeekProgress(page, peek.isPrivate)
    }
}

/** A hairline along the window's top. */
@Composable
private fun PeekProgress(
    page: EngineSessionState,
    isPrivate: Boolean,
) {
    val motion = FetchTheme.motion
    val colors = FetchTheme.colors
    val label = stringResource(R.string.peek_loading)
    val fraction by animateFractionAsState(
        if (page.isLoading) page.progress.coerceAtLeast(MIN_PROGRESS) / 100f else 1f,
        motion.quick,
        label = "peekProgress",
    )
    val opacity = animateFloatAsState(if (page.isLoading) 1f else 0f, motion.quick(), label = "peekProgressAlpha")
    Box(Modifier.fillMaxWidth().height(PROGRESS_HEIGHT)) {
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .graphicsLayer { alpha = opacity.value }
                .background(if (isPrivate) colors.privateAccent else colors.accent)
                .then(
                    if (page.isLoading) {
                        Modifier
                            .semantics {
                                contentDescription = label
                                progressBarRangeInfo = ProgressBarRangeInfo(page.progress / 100f, 0f..1f)
                            }.testTag(PEEK_PROGRESS_TAG)
                    } else {
                        Modifier
                    },
                ),
        )
    }
}

/** A row under the window, or [beside] it a block at the column's foot, as near to a thumb. */
@Composable
private fun PeekControls(
    peek: LinkPeek,
    page: EngineSessionState,
    isOpen: Boolean,
    beside: Boolean,
    tooltips: HoldTooltipState,
    morph: PeekBarMorph,
    onClose: () -> Unit,
    onPark: () -> Unit,
    expansion: PreviewExpansion,
    onKeep: (PeekPlace) -> Unit,
    canSplit: Boolean,
    canFloat: Boolean,
    /**
     * Whether there is room for every button. Otherwise the site would be left with too little beside them: its menu then has
     * share, and holding the button for a floating window opens split view.
     */
    isRoomy: Boolean,
    onShare: () -> Unit,
    /** What the site's menu has, which assistive technology is offered without opening it. */
    siteItems: List<MenuItem>,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val colors = FetchTheme.colors
    val close: @Composable () -> Unit = {
        PeekButton(FetchIcons.Close, stringResource(R.string.peek_close), onClose, isOpen, tooltips, PEEK_CLOSE_TAG)
    }
    val haptics = FetchTheme.haptics
    val park: @Composable () -> Unit = {
        PeekButton(
            icon = FetchIcons.Park,
            label = stringResource(R.string.peek_park),
            onClick = {
                haptics.pillSnap()
                onPark()
            },
            enabled = isOpen,
            tooltips = tooltips,
            tag = PEEK_PARK_TAG,
        )
    }

    val share: @Composable () -> Unit = {
        PeekButton(
            icon = FetchIcons.Share,
            label = stringResource(R.string.link_share),
            onClick = onShare,
            enabled = isOpen && page.isOnWeb,
            tooltips = tooltips,
            tag = PEEK_SHARE_TAG,
        )
    }

    fun keepTapped(place: PeekPlace) {
        haptics.confirm()
        onKeep(place)
    }
    val split: @Composable () -> Unit = {
        PeekButton(
            icon = FetchIcons.SplitView,
            label = stringResource(R.string.peek_split),
            onClick = { keepTapped(PeekPlace.Beside) },
            enabled = isOpen,
            tooltips = tooltips,
            tag = PEEK_SPLIT_TAG,
        )
    }
    val sharesButton = canSplit && !isRoomy
    val splitHold = GestureAction(stringResource(R.string.peek_split)) { onKeep(PeekPlace.Beside) }
    val float: @Composable () -> Unit = {
        PeekButton(
            icon = FetchIcons.FloatingWindow,
            label = stringResource(R.string.floating_open),
            // The window has a haptic of its own as it opens.
            onClick = { onKeep(PeekPlace.Floating) },
            enabled = isOpen,
            tooltips = tooltips,
            tag = PEEK_FLOAT_TAG,
            hold = splitHold.takeIf { isOpen && sharesButton },
        )
    }
    val other = expansion.other
    // What holding does has a haptic of its own.
    val hold =
        GestureAction(
            label = stringResource(other.labelRes),
            done = stringResource(other.doneRes),
            onPerform = { onKeep(other.place) },
        )
    val promote: @Composable () -> Unit = {
        PeekButton(
            icon = FetchIcons.Expand,
            label = stringResource(expansion.labelRes),
            onClick = { keepTapped(expansion.place) },
            enabled = isOpen,
            tooltips = tooltips,
            tag = PEEK_PROMOTE_TAG,
            hold = hold.takeIf { isOpen },
            fill = if (peek.isPrivate) colors.privateAccent else colors.accent,
            ink = if (peek.isPrivate) colors.onPrivateAccent else colors.onAccent,
        )
    }
    val quiet = if (isOpen) Modifier else Modifier.clearAndSetSemantics {}
    // Those before the site and those after it, for as many as fit a phone's width with something of the site left.
    val leading = listOf(close, park)
    val trailing =
        listOfNotNull(
            share.takeIf { isRoomy },
            split.takeIf { canSplit && !(canFloat && sharesButton) },
            float.takeIf { canFloat },
            promote,
        )
    if (beside) {
        Column(
            modifier.then(quiet),
            verticalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.Bottom),
        ) {
            // With the keyboard up there can be too little height for all of it, and the buttons go first.
            PeekSite(
                peek,
                page,
                morph,
                isOpen,
                siteItems,
                onOpenMenu,
                Modifier.fillMaxWidth().weight(1f, fill = false).drawWithContent {
                    if (size.height.roundToInt() >= spacing.touchTarget.roundToPx()) drawContent()
                },
            )
            for (row in (leading + trailing).inRows()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    row.forEach { it() }
                }
            }
        }
    } else {
        Row(modifier.then(quiet), horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
            leading.forEach { it() }
            PeekSite(peek, page, morph, isOpen, siteItems, onOpenMenu, Modifier.weight(1f))
            trailing.forEach { it() }
        }
    }
}

/** The buttons in the column beside the window: up to six, the first of the [BUTTON_ROWS] with the odd one. */
private fun <T> List<T>.inRows(): List<List<T>> = chunked((size + BUTTON_ROWS - 1) / BUTTON_ROWS)

private val PreviewExpansion.place: PeekPlace
    get() =
        when (this) {
            PreviewExpansion.NewTab -> PeekPlace.NewTab
            PreviewExpansion.CurrentTab -> PeekPlace.ThisTab
        }

private val PreviewExpansion.labelRes: Int
    get() =
        when (this) {
            PreviewExpansion.NewTab -> R.string.peek_new_tab
            PreviewExpansion.CurrentTab -> R.string.peek_current_tab
        }

/** What to say once holding the button has done it. */
private val PreviewExpansion.doneRes: Int
    get() =
        when (this) {
            PreviewExpansion.NewTab -> R.string.peek_new_tab_done
            PreviewExpansion.CurrentTab -> R.string.peek_current_tab_done
        }

/** Where the preview is, read from the address alone, and whether the connection is private. A tap opens its menu. */
@Composable
private fun PeekSite(
    peek: LinkPeek,
    page: EngineSessionState,
    morph: PeekBarMorph,
    isOpen: Boolean,
    items: List<MenuItem>,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val face = rememberGraphicsLayer()
    val unseen = rememberGraphicsLayer()
    SideEffect { morph.siteFace = face }
    val spacing = FetchTheme.spacing
    val least = with(LocalDensity.current) { spacing.touchTarget.roundToPx() }
    // The keyboard can leave it no room, and then it does not show.
    var isWhole by remember { mutableStateOf(true) }
    Box(
        modifier
            .height(spacing.touchTarget)
            .onSizeChanged { isWhole = it.height >= least }
            .lentWhile(unseen) { morph.hasSite }
            .onGloballyPositioned { morph.siteBounds = it.boundsInRoot() }
            .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.pill)
            .clip(FetchTheme.shapes.pill)
            .clickable(
                enabled = isOpen && isWhole,
                onClickLabel = stringResource(R.string.link_menu),
                role = Role.Button,
                onClick = onOpenMenu,
            ).semantics {
                customActions =
                    items.filter { it.enabled }.map { item ->
                        CustomAccessibilityAction(item.label) {
                            item.onClick()
                            true
                        }
                    }
            }.testTag(PEEK_SITE_TAG)
            .padding(horizontal = spacing.md),
        contentAlignment = Alignment.Center,
    ) {
        SiteLabel(
            peek,
            page,
            onPlace = { morph.labelBounds = it },
            Modifier.onGloballyPositioned { morph.markedBounds = it.boundsInRoot() }.recordingInto(face),
        )
    }
}

@Composable
private fun SiteLabel(
    peek: LinkPeek,
    page: EngineSessionState,
    /** Told where the site itself is, in the root's pixels. */
    onPlace: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val scale = siteScale()
    val url = page.address.takeUnless { page.isBlank } ?: peek.url
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xs),
    ) {
        if (peek.isPrivate) {
            Icon(
                FetchIcons.Private,
                contentDescription = stringResource(R.string.tabs_segment_private),
                tint = colors.privateAccent,
                modifier = Modifier.size(18.dp),
            )
        }
        Row(
            Modifier.weight(1f, fill = false).onGloballyPositioned { onPlace(it.boundsInRoot()) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm * scale),
        ) {
            if (page.hasPage && page.loadingUrl == null) {
                Icon(
                    imageVector = if (page.isSecure) FetchIcons.Lock else FetchIcons.LockOpen,
                    contentDescription =
                        stringResource(
                            if (page.isSecure) R.string.bar_secure else R.string.bar_not_secure,
                        ),
                    tint = colors.content,
                    modifier = Modifier.size(18.dp * scale),
                )
            }
            Text(
                text = webHost(url)?.removePrefix("www.") ?: displayUrl(url),
                style = FetchTheme.typography.label,
                color = colors.content,
                maxLines = 1,
                // The end of a host says whose it is.
                overflow = TextOverflow.StartEllipsis,
                modifier = Modifier.testTag(PEEK_HOST_TAG),
            )
        }
        // Says that there is more to it than the name: the menu comes up out of it.
        Icon(
            FetchIcons.ChevronUp,
            contentDescription = null,
            tint = colors.contentMuted,
            modifier = Modifier.size(CHEVRON_SIZE),
        )
    }
}

@Composable
private fun PeekButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    tooltips: HoldTooltipState,
    tag: String,
    hold: GestureAction? = null,
    fill: Color? = null,
    ink: Color = FetchTheme.colors.content,
) {
    Box(
        Modifier
            .fetchGlassThick(FetchTheme.glass, CircleShape)
            .then(if (fill != null) Modifier.clip(CircleShape).background(fill) else Modifier),
    ) {
        PillIconButton(
            icon = icon,
            label = label,
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            tint = ink,
            tooltips = tooltips,
            hold = hold,
            modifier = Modifier.testTag(tag),
        )
    }
}

/** Returns once what is composed now has been drawn. */
private suspend fun awaitDrawn() = repeat(2) { withFrameNanos {} }

/** A page as it was in its window, for as long as the tab that has it now needs to draw it. */
private class PagePicture(
    /** Null for a page that had yet to paint. */
    val image: ImageBitmap?,
    /** What goes on below the picture, which is not as tall for its width as the page's own place. */
    val below: Color?,
    /** What the status bar above it is; null while that is not known. */
    val top: Color?,
    /**
     * In a tab little wider than the window the page keeps its text size and margins and only wraps anew, so the
     * picture is not enlarged either: what does not wrap then stays where it is as the page takes over.
     */
    val keepsSize: Boolean,
)

/**
 * The window as it grows to a page's [area] on a screen [width] wide, with what it has taken in by now of what is around
 * that: the status bar above and, on a phone on its side, what is kept clear of a navigation bar or a cutout. Nothing as it
 * sets off and all of it as it lands, so its edges go on to the screen's.
 */
private fun FloatingWindow.boundsAround(
    area: Rect,
    width: Float,
): Rect {
    val share = fillFraction.coerceIn(0f, 1f)
    val bounds = pose.bounds
    return Rect(
        left = bounds.left - area.left * share,
        top = bounds.top - area.top * share,
        right = bounds.right + (width - area.right) * share,
        bottom = bounds.bottom,
    )
}

/** Whether that is behind most of the clock and the icons by now. */
private fun FloatingWindow.reachesStatusBar(area: Rect): Boolean =
    area.top > 0f && boundsAround(area, area.right).top < area.top / 2

/**
 * The [picture] of a page growing from its window to the page's own size, and with it, if that is the whole page [area],
 * the status bar.
 */
@Composable
private fun KeptPage(
    window: FloatingWindow,
    picture: PagePicture?,
    ground: Color,
    /** Where it goes, if that is not the whole page. */
    place: KeptPlace?,
    area: Rect?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer {
                val radius = lerp(WINDOW_RADIUS.toPx(), place?.corner ?: 0f, window.fillFraction)
                val foot = lerp(WINDOW_RADIUS.toPx(), place?.foot ?: 0f, window.fillFraction)
                alpha = window.pose.alpha
                clip = true
                shape =
                    BoundsShape(
                        area?.let { window.boundsAround(it, size.width) } ?: window.pose.bounds,
                        radius.coerceAtLeast(0f),
                        foot.coerceAtLeast(0f),
                    )
            }.testTag(PEEK_KEPT_TAG)
            .drawBehind {
                val bounds = window.pose.bounds
                if (area == null) {
                    drawRect(picture?.below ?: ground, bounds.topLeft, bounds.size)
                } else {
                    val around = window.boundsAround(area, size.width)
                    // What is kept clear at the page's sides has Fetch's own ground, but only there: the page goes on up to it.
                    val page =
                        around.copy(
                            left = maxOf(around.left, area.left),
                            right = minOf(around.right, area.right),
                        )
                    drawRect(ground, around.topLeft, around.size)
                    drawRect(picture?.below ?: ground, page.topLeft, page.size)
                    // Over that, and a pixel into the page: the picture starts at a whole one, and nothing is to show between.
                    drawRect(picture?.top ?: ground, around.topLeft, Size(around.width, bounds.top - around.top + 1f))
                }
                val image = picture?.image ?: return@drawBehind
                val width = if (picture.keepsSize) minOf(bounds.width, image.width.toFloat()) else bounds.width
                val at = IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt())
                val drawn = IntSize(width.roundToInt(), (width * image.height / image.width).roundToInt())
                drawImage(image, dstOffset = at, dstSize = drawn, filterQuality = FilterQuality.Medium)
                val beside = bounds.right.roundToInt() - at.x - drawn.width
                if (beside > 0) {
                    // What reaches the page's side goes on to the new one.
                    drawImage(
                        image = image,
                        srcOffset = IntOffset(image.width - 1, 0),
                        srcSize = IntSize(1, image.height),
                        dstOffset = at + IntOffset(drawn.width, 0),
                        dstSize = IntSize(beside, drawn.height),
                        filterQuality = FilterQuality.None,
                    )
                }
            },
    )
}

/** The size of the screen the window came up on, which its link's place goes by. Only used while laying out. */
private class ScreenPlace {
    var size = IntSize.Zero
        private set
    private var openedAt: IntSize? = null
    private var density = 0f

    val isAsOpened: Boolean get() = size == openedAt

    fun settle(
        size: IntSize,
        density: Density,
    ) {
        this.size = size
        if (openedAt == null || this.density != density.density) {
            openedAt = if (openedAt == null) size else IntSize.Zero
            this.density = density.density
        }
    }
}

/** Where a page of its own size is: clear of the status bar and of what stands at the sides, as `FetchTopSafeArea`. */
@Composable
private fun rememberPageArea(): (IntSize, Density) -> Rect {
    val top = WindowInsets.systemBarsIgnoringVisibility
    val sides = top.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)
    val direction = LocalLayoutDirection.current
    return { size, density ->
        Rect(
            left = sides.getLeft(density, direction).toFloat(),
            top = top.getTop(density).toFloat(),
            right = (size.width - sides.getRight(density, direction)).toFloat(),
            bottom = size.height.toFloat(),
        )
    }
}

/** What of a screen of [size] nothing of the system covers, nor a [keyboard] of so many pixels. */
@Composable
private fun clearArea(
    size: Size,
    keyboard: Int,
): Rect {
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return Rect(
        left = insets.getLeft(density, direction).toFloat(),
        top = insets.getTop(density).toFloat(),
        right = size.width - insets.getRight(density, direction),
        bottom = size.height - maxOf(insets.getBottom(density), keyboard),
    )
}

/**
 * Has the window follow a finger that [drag]s what this is on, any way the finger goes. [at] says where in its holder
 * that is, which can change under the finger, as while the keyboard leaves.
 */
internal fun Modifier.dragsAway(
    drag: PeekDrag,
    at: () -> Offset,
): Modifier =
    pointerInput(drag) {
        val tracker = VelocityTracker()
        var by = Offset.Zero
        var isHeld = false
        try {
            detectDragGestures(
                onDragStart = { point ->
                    tracker.resetTracking()
                    by = Offset.Zero
                    isHeld = true
                    drag.start(at() + point)
                },
                onDragEnd = {
                    isHeld = false
                    val velocity = tracker.calculateVelocity()
                    drag.end(Offset(velocity.x, velocity.y), this)
                },
                onDragCancel = {
                    isHeld = false
                    drag.cancel()
                },
            ) { change, amount ->
                tracker.addPointerInputChange(change)
                change.consume()
                by += amount
                drag.move(by, this)
            }
        } finally {
            // Called off without a word, as when the density changes.
            if (isHeld) drag.cancel()
        }
    }

/** Lays this out to fill [bounds] of what holds it, whatever way it reads. */
private fun Modifier.placedAt(bounds: Rect): Modifier =
    layout { measurable, constraints ->
        val place = bounds.roundToIntRect()
        val placeable =
            measurable.measure(Constraints.fixed(place.width.coerceAtLeast(0), place.height.coerceAtLeast(0)))
        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(place.left, place.top) }
    }

/** A link can be a sliver, which nothing can grow out of. */
private fun Rect.atLeast(size: Float): Rect {
    val more = Offset(maxOf(0f, size - width) / 2, maxOf(0f, size - height) / 2)
    return Rect(left - more.x, top - more.y, right + more.x, bottom + more.y)
}

/** The color a page ends in, at its edge, where there is seldom anything else. */
private fun Bitmap.bottomColor(): Color? =
    if (width < 1 || height < 1 || isRecycled) null else Color(getPixel(0, height - 1))

private val WINDOW_RADIUS = 24.dp
private val EDGE_WIDTH = 1.dp
private val PROGRESS_HEIGHT = 2.dp
private const val MIN_PROGRESS = 8
private const val MIN_ORIGIN_PX = 16f

/** How many rows the buttons take in the column beside the window, which has room for three side by side. */
private const val BUTTON_ROWS = 2

/** A row of controls from here on has room for a button to share with: six buttons and 128 dp for the site. */
private val ROOMY_ROW = 440.dp
private val CHEVRON_SIZE = 14.dp

/** A page this much wider than the window has much the same layout in both. */
private const val NEAR_WIDTH = 1.15f

/** How long the picture of a page about to be a tab's may take, before the window goes on without one. */
private const val CAPTURE_TIMEOUT_MS = 150L

/** How long the tab may take to have the page drawn under the picture of it. */
private const val HANDOVER_TIMEOUT_MS = 1_500L

const val PEEK_WINDOW_TAG = "peek_window"
const val PEEK_SCRIM_TAG = "peek_scrim"
const val PEEK_HOST_TAG = "peek_host"
const val PEEK_CLOSE_TAG = "peek_close"
const val PEEK_PARK_TAG = "peek_park"
const val PEEK_PROMOTE_TAG = "peek_promote"
const val PEEK_SPLIT_TAG = "peek_split"
const val PEEK_FLOAT_TAG = "peek_float"
const val PEEK_SITE_TAG = "peek_site"
const val PEEK_SHARE_TAG = "peek_share"
const val PEEK_PROGRESS_TAG = "peek_progress"

/** The page as it grows to a tab's size. */
const val PEEK_KEPT_TAG = "peek_kept"
