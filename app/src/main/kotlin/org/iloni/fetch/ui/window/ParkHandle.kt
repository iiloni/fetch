package org.iloni.fetch.ui.window

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toComposeRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.core.view.ViewCompat
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassThick
import kotlin.math.roundToInt

/** The middle of a window's edge toward the page, which a [ParkHandle] sits on. */
internal val UrlPillSide.inner: Alignment get() = edge.inner

/** The middle of a window's edge toward the page, which its [ParkHandle] sits on. */
internal val ScreenEdge.inner: Alignment
    get() =
        when (this) {
            ScreenEdge.Top -> Alignment.BottomCenter
            ScreenEdge.Left -> AbsoluteAlignment.CenterRight
            ScreenEdge.Right -> AbsoluteAlignment.CenterLeft
        }

/**
 * What is left of a window called [title] that is [park]ed over an edge: a short tab with its [content], such as an icon
 * and what there is to tell beside it. A pull, which the window follows, or a tap ([onPull]) brings it back, and
 * [swipeModifier] dismisses it. It rides on the window's side toward the page, coming out from under it as it goes. It
 * fades while not [shown].
 *
 * At a side it goes on under a bar or cutout there, out to the edge, and keeps the system's Back gesture off its own few
 * dp, as that starts where it is pulled from. At the top it comes to stand in the status bar's place, which its owner
 * hides meanwhile, with its content to both sides of the [cutouts] there.
 */
@Composable
internal fun ParkHandle(
    title: String,
    park: EdgePark,
    shown: Boolean,
    onPull: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    swipeModifier: Modifier = Modifier,
    cutouts: List<Rect> = emptyList(),
    content: @Composable () -> Unit,
) {
    val sight by animateFloatAsState(if (shown) 1f else 0f, FetchTheme.motion.quick(), label = "parkHandle")
    val isThere by remember(park) { derivedStateOf { (park.parked || park.drawnOut > 0f) && sight > 0f } }
    if (!isThere) return
    val edge = park.edge
    val label = stringResource(R.string.library_parked, title)
    val pullOut = stringResource(R.string.library_pull_out)
    val close = stringResource(R.string.library_close)
    val inset = edgeInset(edge)
    // What shows of it from the edge, and what a finger finds.
    val depth =
        if (edge.isSide) {
            DEPTH + inset
        } else if (inset >= STRIP_LEAST) {
            inset
        } else {
            DEPTH
        }
    val touchDepth = if (edge.isSide) TOUCH_DEPTH + inset else maxOf(TOUCH_DEPTH, inset)
    val usable = shown && park.parked
    Box(
        modifier
            // Joined to the window's edge all the way, but for the last of it, where it goes in under the window.
            .offset { edge.toward(-edge.outward * touchDepth.toPx() * park.handleOut).round() }
            .then(
                if (edge.isSide) {
                    Modifier.size(touchDepth, LENGTH)
                } else {
                    Modifier.height(touchDepth).widthIn(min = LENGTH)
                },
            ).then(if (usable && edge.isSide) Modifier.systemGestureExclusion() else Modifier)
            .then(swipeModifier)
            .parksWhenPushed(park)
            .then(
                if (usable) {
                    Modifier
                        .clickable(
                            interactionSource = null,
                            indication = null,
                            onClickLabel = pullOut,
                            role = Role.Button,
                            onClick = onPull,
                        ).semantics {
                            contentDescription = label
                            customActions =
                                listOf(
                                    CustomAccessibilityAction(close) {
                                        onClose()
                                        true
                                    },
                                )
                        }.testTag(PARK_HANDLE_TAG)
                } else {
                    Modifier.clearAndSetSemantics {}
                },
            ),
        contentAlignment = edge.outer,
    ) {
        val shapes = FetchTheme.shapes
        val shape =
            remember(shapes, edge) {
                val round = shapes.radii.card
                when (edge) {
                    ScreenEdge.Top -> AbsoluteRoundedCornerShape(bottomLeft = round, bottomRight = round)
                    ScreenEdge.Left -> AbsoluteRoundedCornerShape(topRight = round, bottomRight = round)
                    ScreenEdge.Right -> AbsoluteRoundedCornerShape(topLeft = round, bottomLeft = round)
                }
            }
        // Under what covers the edge at a side. At the top there is nothing but the cutouts.
        val covered = (if (edge.isSide) inset else 0.dp) + BLEED
        Box(
            Modifier
                // On under the window, which is still fading in as the first of it comes over the screen's edge.
                .offset { edge.toward(BLEED.toPx() * edge.outward).round() }
                .then(
                    if (edge.isSide) {
                        Modifier.width(depth + BLEED).fillMaxHeight()
                    } else {
                        Modifier.height(depth + BLEED).widthIn(min = LENGTH)
                    },
                ).fetchGlassFade { sight * park.handleOut }
                .fetchGlassThick(FetchTheme.glass, shape)
                .absolutePadding(
                    left = if (edge == ScreenEdge.Left) covered else 0.dp,
                    top = if (edge == ScreenEdge.Top) covered else 0.dp,
                    right = if (edge == ScreenEdge.Right) covered else 0.dp,
                ),
            contentAlignment = Alignment.Center,
        ) { HandleParts(edge, cutouts, content) }
    }
}

/** How much the system's bars and cutouts cover at an [edge]. The status bar counts while it is hidden for the handle too. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun edgeInset(edge: ScreenEdge): Dp {
    val insets = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    val direction = LocalLayoutDirection.current
    return with(LocalDensity.current) {
        when (edge) {
            ScreenEdge.Top -> insets.getTop(this)
            ScreenEdge.Left -> insets.getLeft(this, direction)
            ScreenEdge.Right -> insets.getRight(this, direction)
        }.toDp()
    }
}

/**
 * What is on a handle, one beside the other along its [edge]. If one of the [cutouts] is in the way at the top, the first
 * goes to one side of it and the rest to the other, with the handle still in the middle of the screen.
 */
@Composable
private fun HandleParts(
    edge: ScreenEdge,
    cutouts: List<Rect>,
    content: @Composable () -> Unit,
) {
    val middle = LocalWindowInfo.current.containerSize.width / 2f
    Layout(content) { measurables, constraints ->
        val parts = measurables.map { it.measure(Constraints()) }
        val apart = PARTS_APART.roundToPx()
        val lengths = parts.map { if (edge.isSide) it.height else it.width }
        val plain = lengths.sum() + apart * (parts.size - 1).coerceAtLeast(0)
        if (edge.isSide) {
            val width = parts.maxOfOrNull { it.width } ?: 0
            return@Layout layout(width, plain) {
                var at = 0
                for (part in parts) {
                    part.place((width - part.width) / 2, at)
                    at += part.height + apart
                }
            }
        }
        val margin = PARTS_MARGIN.roundToPx()
        val height = parts.maxOfOrNull { it.height } ?: 0
        val width = maxOf(plain + margin * 2, LENGTH.roundToPx())
        val half = clearHalf(cutouts, middle, width / 2f)
        if (half == 0f) {
            return@Layout layout(width, height) {
                var at = (width - plain) / 2
                for (part in parts) {
                    part.placeRelative(at, (height - part.height) / 2)
                    at += part.width + apart
                }
            }
        }
        val first = lengths.firstOrNull() ?: 0
        val rest = (plain - first - apart).coerceAtLeast(0)
        val lobe = maxOf(first, rest) + margin * 2
        val split = ((half + lobe) * 2).roundToInt().coerceAtMost(constraints.maxWidth)
        layout(split, height) {
            parts.firstOrNull()?.let { it.placeRelative((lobe - first) / 2, (height - it.height) / 2) }
            var at = split - lobe + (lobe - rest) / 2
            for (part in parts.drop(1)) {
                part.placeRelative(at, (height - part.height) / 2)
                at += part.width + apart
            }
        }
    }
}

/**
 * How far to either side of the [middle] of the screen the [cutouts] reach that are within [reach] of it, in pixels, or 0
 * if none is.
 */
internal fun clearHalf(
    cutouts: List<Rect>,
    middle: Float,
    reach: Float,
): Float =
    cutouts
        .filter { it.right > middle - reach && it.left < middle + reach }
        .maxOfOrNull { maxOf(middle - it.left, it.right - middle) } ?: 0f

/** The cutouts of the display along the top of this window. */
@Composable
internal fun topCutouts(): List<Rect> {
    val view = LocalView.current
    val depth = WindowInsets.displayCutout.getTop(LocalDensity.current)
    val size = LocalWindowInfo.current.containerSize
    return remember(view, depth, size) {
        ViewCompat
            .getRootWindowInsets(view)
            ?.displayCutout
            ?.boundingRects
            .orEmpty()
            .map { it.toComposeRect() }
            .filter { it.top < depth }
    }
}

/** The usual [content][ParkHandle] of a handle. */
@Composable
internal fun ParkHandleIcon(
    icon: ImageVector,
    modifier: Modifier = Modifier,
) = Icon(icon, contentDescription = null, modifier.size(ICON), tint = FetchTheme.colors.content)

/** Keeps a window that is [parked] from the keyboard's focus and from assistive technology, as it is from sight. */
internal fun Modifier.parkedAway(parked: Boolean): Modifier =
    this
        .focusProperties { onEnter = { if (parked) cancelFocusChange() } }
        .focusGroup()
        .then(if (parked) Modifier.clearAndSetSemantics {} else Modifier)

const val PARK_HANDLE_TAG = "park_handle"

private val ScreenEdge.outer: Alignment
    get() =
        when (this) {
            ScreenEdge.Top -> Alignment.TopCenter
            ScreenEdge.Left -> AbsoluteAlignment.CenterLeft
            ScreenEdge.Right -> AbsoluteAlignment.CenterRight
        }

/** From the edge, enough for a thumb, though only [DEPTH] of it shows. */
private val TOUCH_DEPTH = 48.dp
private val DEPTH = 32.dp

/** A status bar any lower than this has no room for a handle, which then is as deep as elsewhere. */
private val STRIP_LEAST = 24.dp

/** Along the edge. */
private val LENGTH = 88.dp
private val ICON = 20.dp

/** Between what is on a handle, and around it along the edge. */
private val PARTS_APART = 6.dp
private val PARTS_MARGIN = 10.dp
private val BLEED = EdgePark.EDGE_FADE

/** How far out a window is, of its way, as all of its handle has come out from under it. */
private const val HANDLE_OUT = 0.25f

private val EdgePark.handleOut: Float get() = (drawnOut / HANDLE_OUT).coerceAtMost(1f)
