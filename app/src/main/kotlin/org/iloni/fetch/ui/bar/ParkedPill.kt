package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.browser.LinkPeek
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.ui.FaviconPlate
import org.iloni.fetch.ui.library.displayUrl
import org.iloni.fetch.ui.peek.PeekDock
import org.iloni.fetch.ui.window.FloatingWindow
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** The preview put aside over the bar; without a [peek] there is none. */
@Immutable
class ParkedChrome(
    val peek: LinkPeek? = null,
    /** False while something else is over the page: the pill makes way, and is back after it. */
    val shown: Boolean = true,
    /** What the preview's window goes into and comes out of. */
    val dock: PeekDock? = null,
    /** What its page asks for is waiting: an answer, or a permission. */
    val isAsking: Boolean = false,
    val onOpen: () -> Unit = {},
    val onClose: () -> Unit = {},
    /** What holding the pill does; nothing yet. */
    val hold: GestureAction? = null,
    /** What else assistive technology offers on it, before closing it. */
    val moreActions: List<GestureAction> = emptyList(),
) {
    /** The same behind something else. */
    internal fun hidden() = ParkedChrome(peek, shown = false, dock, isAsking, onOpen, onClose, hold, moreActions)
}

/** Where [ParkedPill] is and how much room it has. */
@Immutable
internal data class ParkedPlace(
    /** At the right of what holds it over the full bar, or the left. */
    val onRight: Boolean,
    /** Beside the mini-pill: at its right, or its left, which is always the inner side of one that is at a side. */
    val isRightOfMini: Boolean,
    /** Over a collapsed bar: the site's icon alone, as high as the mini-pill. */
    val isMini: Boolean,
    /** With the icon alone, at the usual height. */
    val iconOnly: Boolean,
    val maxWidth: Dp,
    /** How far it is on its way to the mini-pill's side, where its glass keeps to that rather than to the end of the row. */
    val beside: State<Float>,
) {
    /** Where the glass is in what can be touched, which is larger over a collapsed bar: 0 at its left to 1 at its right. */
    fun glassAt(): Float = lerp(if (onRight) 1f else 0f, if (isRightOfMini) 0f else 1f, beside.value)
}

/**
 * [ParkedChrome] on a glass pill over the bar, across from Back and Forward (spec: Links and peek previews): the icon
 * and the name of the site. A tap brings the preview back out of it, and a swipe to a side closes that.
 *
 * It rises out of the bar and sinks back into it as other things come and go over the page. With a preview's window
 * on its way into it or out of it, it only fades, in step with that ([PeekDock.share]).
 */
@Composable
internal fun ParkedPill(
    parked: ParkedChrome,
    place: ParkedPlace,
    modifier: Modifier = Modifier,
) {
    // What it was, for its way out.
    var last by remember { mutableStateOf(parked.peek) }
    if (parked.peek != null && last !== parked.peek) last = parked.peek
    val peek = last ?: return
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    val haptics = FetchTheme.haptics
    val density = LocalDensity.current
    val dock = parked.dock
    val isShown = parked.shown && parked.peek != null
    // There from the first frame, as after a recreation; otherwise it comes in.
    val away = remember { Animatable(if (isShown) 0f else 1f) }
    val swipe = remember { Animatable(0f) }
    // Which way it was swiped off, to go on that way.
    var swept by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val isGone = parked.peek == null
    LaunchedEffect(isShown, isGone) {
        if (isShown) {
            swept = 0f
            swipe.snapTo(0f)
        }
        away.animateTo(if (isShown) 0f else 1f, motion.bar(FetchMotion.FRACTION_THRESHOLD))
        if (isGone) last = null
    }
    if (dock != null) DisposableEffect(dock) { onDispose { dock.bounds = Rect.Zero } }

    val page by peek.session.state.collectAsStateWithLifecycle()
    val favicon by peek.session.favicon.collectAsStateWithLifecycle()
    val url = page.url.takeUnless { page.isBlank } ?: peek.url
    val name = webHost(url)?.removePrefix("www.") ?: displayUrl(url)
    val height by animateDpAsState(
        if (place.isMini) MINI_PILL_HEIGHT else spacing.touchTarget,
        motion.quick(),
        "parkedHeight",
    )
    val placed = remember { GlassPlace() }
    val press = remember { MutableInteractionSource() }
    val pressIndication = LocalIndication.current

    val label = stringResource(R.string.peek_parked, name)
    val openLabel = stringResource(R.string.peek_bring_back)
    val closeLabel = stringResource(R.string.peek_close)
    val asking = stringResource(R.string.peek_parked_asking)
    val actions =
        (parked.moreActions + GestureAction(closeLabel, parked.onClose)).mapNotNull { it.accessibilityAction() }
    var aimed by remember { mutableStateOf(false) }
    val far = with(density) { FloatingWindow.DISMISS_DISTANCE.toPx() }
    val fast = with(density) { FloatingWindow.DISMISS_VELOCITY.toPx() }
    val shape = FetchTheme.shapes.pill
    val hold = parked.hold
    Box(
        modifier
            // Where it rests, before anything moves it. The glass is smaller than what can be touched over a collapsed bar.
            .onGloballyPositioned {
                placed.touchable = it.boundsInRoot()
                dock?.bounds = placed.glass(place.glassAt())
            }.graphicsLayer {
                val docking = dock?.share != null
                val gone = if (docking) 0f else away.value
                translationX = swipe.value + if (motion.reducedMotion) 0f else swept * gone * size.width
                translationY = if (motion.reducedMotion || swept != 0f) 0f else gone * spacing.touchTarget.toPx()
            }.then(
                if (isShown) {
                    Modifier
                        // It can be swiped from the very edge of the screen, where that is otherwise Back.
                        .systemGestureExclusion()
                        .draggable(
                            state =
                                rememberDraggableState { by ->
                                    val at = swipe.value + by
                                    val aims = abs(at) > far
                                    if (aims && !aimed) haptics.pillSnap()
                                    aimed = aims
                                    scope.launch { swipe.snapTo(at) }
                                },
                            orientation = Orientation.Horizontal,
                            onDragStarted = { aimed = false },
                            onDragStopped = { velocity ->
                                val at = swipe.value
                                val onward = velocity * at >= 0f
                                val flicked = abs(velocity) > fast && at != 0f
                                if (onward && (abs(at) > far || flicked)) {
                                    if (!aimed) haptics.pillSnap()
                                    swept = at.sign
                                    parked.onClose()
                                } else {
                                    swipe.animateTo(0f, motion.quick(), velocity)
                                }
                            },
                        ).combinedClickable(
                            interactionSource = press,
                            indication = null,
                            onClickLabel = openLabel,
                            role = Role.Button,
                            onLongClickLabel = hold?.label,
                            onLongClick = hold?.onPerform,
                            onClick = parked.onOpen,
                        ).semantics(mergeDescendants = true) {
                            contentDescription = label
                            if (parked.isAsking) stateDescription = asking
                            customActions = actions
                            // Said once, as it is parked, and not each time the pill comes back from under something.
                            if (dock?.share != null) liveRegion = LiveRegionMode.Polite
                        }.testTag(PARKED_PILL_TAG)
                } else {
                    Modifier.clearAndSetSemantics {}
                },
            ).height(spacing.touchTarget)
            .widthIn(min = spacing.touchTarget),
        contentAlignment =
            remember(place) {
                Alignment { size, space, _ ->
                    IntOffset(((space.width - size.width) * place.glassAt()).roundToInt(), space.height - size.height)
                }
            },
    ) {
        Box(
            Modifier
                .fetchGlassFade {
                    val swiped = if (swept != 0f) 0f else (abs(swipe.value) / far / SWIPE_FADE_REACH).coerceIn(0f, 1f)
                    val there = dock?.share?.invoke() ?: (1f - away.value).coerceIn(0f, 1f)
                    there * (1f - swiped * SWIPE_FADE)
                }.onSizeChanged {
                    placed.size = it
                    // Once it has a place: before that, its holder is about to say so.
                    if (placed.touchable != Rect.Zero) dock?.bounds = placed.glass(place.glassAt())
                }.fetchGlass(FetchTheme.glass, shape)
                .clip(shape)
                .indication(press, pressIndication),
        ) {
            Row(
                Modifier.height(height).widthIn(min = height, max = place.maxWidth),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val inset by animateDpAsState(
                    if (place.isMini) (MINI_PILL_HEIGHT - ICON_SIZE) / 2 else (spacing.touchTarget - ICON_SIZE) / 2,
                    motion.quick(),
                    "parkedInset",
                )
                SiteBadge(name, url, peek.isPrivate, favicon?.icon?.asImageBitmap(), Modifier.padding(inset))
                AnimatedVisibility(
                    visible = !place.iconOnly && !place.isMini,
                    // Only as much as there is room for: the end of a host says whose it is.
                    modifier = Modifier.weight(1f, fill = false),
                    enter = fadeIn(motion.quick()) + expandHorizontally(motion.pane(), Alignment.Start),
                    exit = fadeOut(motion.quick()) + shrinkHorizontally(motion.quick(), Alignment.Start),
                ) {
                    Text(
                        text = name,
                        style = FetchTheme.typography.label,
                        color = FetchTheme.colors.content,
                        maxLines = 1,
                        overflow = TextOverflow.StartEllipsis,
                        modifier = Modifier.padding(end = spacing.lg),
                    )
                }
            }
            if (parked.isAsking) {
                val colors = FetchTheme.colors
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .offset(DOT_INSET, DOT_INSET)
                        .size(DOT_SIZE)
                        .background(if (peek.isPrivate) colors.privateAccent else colors.accent, CircleShape)
                        .testTag(PARKED_ASKING_TAG),
                )
            }
        }
    }
}

/** Where the pill's glass is, at the foot of what can be touched. Only used while laying out. */
private class GlassPlace {
    var touchable = Rect.Zero
    var size = IntSize.Zero

    fun glass(at: Float): Rect {
        if (size == IntSize.Zero) return Rect.Zero
        val left = touchable.left + (touchable.width - size.width) * at
        return Rect(left, touchable.bottom - size.height, left + size.width, touchable.bottom)
    }
}

/** The site's icon as the preview's own page has it, or as a tab's: a preview keeps none for later. */
@Composable
private fun SiteBadge(
    name: String,
    url: String,
    isPrivate: Boolean,
    icon: ImageBitmap?,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        if (icon != null) {
            FaviconPlate(icon, ICON_SIZE)
        } else {
            TabIcon(TabStripItem(id = "", title = name, isActive = false, host = name, url = url), isPrivate)
        }
    }
}

/**
 * How wide the mini-pill may be in a row [rowWidth] wide, where the pills beside it, as a parked preview's, take [parked] of it, the gaps
 * between them included, or nothing. In the middle ([bias] 0) it leaves as much on its other side, to stay there.
 */
internal fun miniPillMaxWidth(
    rowWidth: Dp,
    bias: Float,
    parked: Dp,
): Dp = miniPillRoom(rowWidth, bias, parked).coerceIn(MINI_PILL_MIN, MINI_PILL_MAX)

/** Whether there is a mini-pill's room left where the pills beside it take [taken]. */
internal fun miniPillLeaves(
    rowWidth: Dp,
    bias: Float,
    taken: Dp,
): Boolean = miniPillRoom(rowWidth, bias, taken) >= MINI_PILL_MIN

private fun miniPillRoom(
    rowWidth: Dp,
    bias: Float,
    taken: Dp,
): Dp = rowWidth - if (bias == 0f) taken * 2 else taken

/** The widest a site's name makes it. */
internal val PARKED_MAX = 200.dp

/** Its icon, and room beside it. */
internal val PARKED_MIN = 56.dp

/** With less room than this, a name would be cut to nothing, and the icon does better by itself. */
internal val PARKED_NAME_FROM = 120.dp

/** What the offer to reopen a tab takes at most, for one on the same row. */
internal val REOPEN_ROOM = 172.dp

private val ICON_SIZE = 24.dp
private val DOT_SIZE = 8.dp
private val DOT_INSET = 6.dp

/** How much of it fades as it is swiped, over this many times the way that closes it. */
private const val SWIPE_FADE = 0.5f
private const val SWIPE_FADE_REACH = 2f

const val PARKED_PILL_TAG = "bar_parked"
const val PARKED_ASKING_TAG = "bar_parked_asking"
