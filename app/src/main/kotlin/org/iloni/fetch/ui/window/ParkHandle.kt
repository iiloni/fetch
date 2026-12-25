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
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.actions.icon
import org.iloni.fetch.ui.actions.title
import kotlin.math.roundToInt

/** The middle of a window's edge toward the page, which a [ParkHandle] sits on. */
internal val UrlPillSide.inner: Alignment
    get() = if (this == UrlPillSide.Left) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft

/**
 * What is left at the edge of a window [park]ed over that [side]: a short tab with the icon of the [action] it came
 * from. A pull, which the window follows, or a tap ([onPull]) brings it back, and [swipeModifier] dismisses it as it does the
 * window. It rides on the window's edge toward the page, coming out from under it as it goes. It keeps the system's
 * Back gesture off its own few dp of the edge, as that starts where it is pulled from. It fades while not [shown].
 */
@Composable
internal fun ParkHandle(
    action: BarAction,
    park: EdgePark,
    side: UrlPillSide,
    shown: Boolean,
    onPull: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    swipeModifier: Modifier = Modifier,
) {
    val sight by animateFloatAsState(if (shown) 1f else 0f, FetchTheme.motion.quick(), label = "parkHandle")
    val isThere by remember(park) { derivedStateOf { (park.parked || park.out > 0f) && sight > 0f } }
    if (!isThere) return
    val label = stringResource(R.string.library_parked, stringResource(action.title))
    val pullOut = stringResource(R.string.library_pull_out)
    val close = stringResource(R.string.library_close)
    val density = LocalDensity.current
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val direction = LocalLayoutDirection.current
    // Clear of a bar or cutout at that side, and out to the edge under it.
    val inset =
        with(density) {
            (if (side == UrlPillSide.Left) insets.getLeft(this, direction) else insets.getRight(this, direction)).toDp()
        }
    val isAtLeft = side == UrlPillSide.Left
    val usable = shown && park.parked
    Box(
        modifier
            .offset {
                // Joined to the window's edge all the way, but for the last of it, where it goes in under the window.
                val way = (TOUCH_WIDTH + inset).toPx() * park.handleOut
                IntOffset((-way * side.outward).roundToInt(), 0)
            }.size(TOUCH_WIDTH + inset, HEIGHT)
            .then(if (usable) Modifier.systemGestureExclusion() else Modifier)
            .then(swipeModifier)
            .parksSideways(park)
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
        contentAlignment = if (isAtLeft) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight,
    ) {
        val shapes = FetchTheme.shapes
        val shape =
            remember(shapes, isAtLeft) {
                val round = shapes.radii.card
                if (isAtLeft) {
                    AbsoluteRoundedCornerShape(topRight = round, bottomRight = round)
                } else {
                    AbsoluteRoundedCornerShape(topLeft = round, bottomLeft = round)
                }
            }
        Box(
            Modifier
                // On under the window, which is still fading in as the first of it comes over the screen's edge.
                .absoluteOffset(x = if (isAtLeft) -BLEED else BLEED)
                .width(WIDTH + inset + BLEED)
                .fillMaxHeight()
                .fetchGlassFade { sight * park.handleOut }
                .fetchGlassThick(FetchTheme.glass, shape)
                .absolutePadding(
                    left = if (isAtLeft) inset + BLEED else 0.dp,
                    right = if (isAtLeft) 0.dp else inset + BLEED,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(action.icon, contentDescription = null, Modifier.size(ICON), tint = FetchTheme.colors.content)
        }
    }
}

/** Keeps a window that is [parked] from the keyboard's focus and from assistive technology, as it is from sight. */
internal fun Modifier.parkedAway(parked: Boolean): Modifier =
    this
        .focusProperties { onEnter = { if (parked) cancelFocusChange() } }
        .focusGroup()
        .then(if (parked) Modifier.clearAndSetSemantics {} else Modifier)

const val PARK_HANDLE_TAG = "park_handle"

/** Wide enough for a thumb, though only [WIDTH] of it shows. */
private val TOUCH_WIDTH = 48.dp
private val WIDTH = 32.dp
private val HEIGHT = 88.dp
private val ICON = 20.dp
private val BLEED = EdgePark.EDGE_FADE

/** How far out a window is, of its way, as all of its handle has come out from under it. */
private const val HANDLE_OUT = 0.25f

private val EdgePark.handleOut: Float get() = (out / HANDLE_OUT).coerceAtMost(1f)
