package org.iloni.fetch.ui.window

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassThick
import kotlin.math.roundToInt

/** The middle of a window's edge toward the page, which a [ParkHandle] sits on. */
internal val UrlPillSide.inner: Alignment get() = edge.inner

/** Where on a window's edge toward the page its [ParkHandle] sits: in the middle of a side, or at the end of its foot. */
internal val ScreenEdge.inner: Alignment
    get() =
        when (this) {
            ScreenEdge.Top -> Alignment.BottomEnd
            ScreenEdge.Left -> AbsoluteAlignment.CenterRight
            ScreenEdge.Right -> AbsoluteAlignment.CenterLeft
        }

/**
 * What is left of a window called [title] that is [park]ed over an edge: a short tab with its [content], such as an icon.
 * A pull, which the window follows, or a tap ([onPull]) brings it back, and [swipeModifier] dismisses it. It rides on the
 * window's side toward the page, coming out from under it as it goes, and at the top it stays under the status bar. It
 * keeps the system's Back gesture off its own few dp of a side, as that starts where it is pulled from. It fades while not
 * [shown].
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
    content: @Composable () -> Unit,
) {
    val sight by animateFloatAsState(if (shown) 1f else 0f, FetchTheme.motion.quick(), label = "parkHandle")
    val isThere by remember(park) { derivedStateOf { (park.parked || park.drawnOut > 0f) && sight > 0f } }
    if (!isThere) return
    val edge = park.edge
    val label = stringResource(R.string.library_parked, title)
    val pullOut = stringResource(R.string.library_pull_out)
    val close = stringResource(R.string.library_close)
    val density = LocalDensity.current
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val direction = LocalLayoutDirection.current
    // Clear of a bar or cutout there. At a side the tab goes on under it, out to the edge.
    val inset =
        with(density) {
            when (edge) {
                ScreenEdge.Top -> insets.getTop(this)
                ScreenEdge.Left -> insets.getLeft(this, direction)
                ScreenEdge.Right -> insets.getRight(this, direction)
            }.toDp()
        }
    val usable = shown && park.parked
    Box(
        modifier
            // Joined to the window's edge all the way, but for the last of it, where it goes in under the window.
            .offset {
                if (edge.isSide) {
                    val way = (TOUCH_DEPTH + inset).toPx() * park.handleOut
                    IntOffset((-way * edge.outward).roundToInt(), 0)
                } else {
                    val depth = TOUCH_DEPTH.toPx()
                    IntOffset(0, maxOf(depth * park.handleOut, depth + inset.toPx() - park.reach).roundToInt())
                }
            }.then(if (edge.isSide) Modifier.size(TOUCH_DEPTH + inset, LENGTH) else Modifier.size(LENGTH, TOUCH_DEPTH))
            .then(if (usable && edge.isSide) Modifier.systemGestureExclusion() else Modifier)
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
        Box(
            Modifier
                .then(
                    if (edge.isSide) {
                        Modifier
                            // On under the window, which is still fading in as the first of it comes over the screen's edge.
                            .absoluteOffset(x = BLEED * edge.outward)
                            .width(DEPTH + inset + BLEED)
                            .fillMaxHeight()
                    } else {
                        Modifier.fillMaxWidth().height(DEPTH)
                    },
                ).fetchGlassFade { sight * park.handleOut }
                .fetchGlassThick(FetchTheme.glass, shape)
                .absolutePadding(
                    left = if (edge == ScreenEdge.Left) inset + BLEED else 0.dp,
                    right = if (edge == ScreenEdge.Right) inset + BLEED else 0.dp,
                ),
            contentAlignment = Alignment.Center,
        ) { content() }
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

/** Along the edge. */
private val LENGTH = 88.dp
private val ICON = 20.dp
private val BLEED = EdgePark.EDGE_FADE

/** How far out a window is, of its way, as all of its handle has come out from under it. */
private const val HANDLE_OUT = 0.25f

private val EdgePark.handleOut: Float get() = (drawnOut / HANDLE_OUT).coerceAtMost(1f)
