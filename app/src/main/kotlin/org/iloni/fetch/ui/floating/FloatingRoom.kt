package org.iloni.fetch.ui.floating

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.iloni.fetch.ui.split.SplitAxis
import org.iloni.fetch.ui.split.SplitView
import org.iloni.fetch.ui.window.EdgeWindowState
import org.iloni.fetch.ui.window.ScreenEdge

// What a floating tab's window and the others at the edges leave each other.

/** How far from the middle of their edge the handles of parked windows stand. */
@Immutable
internal data class ParkedHandles(
    val floating: Dp = 0.dp,
    val console: Dp = 0.dp,
    /** Three at one edge, where there is room for two. */
    val isCrowded: Boolean = false,
)

/**
 * Where the handles go of a [floating] tab, of the dev [console] and of a library window parked at the edge [sheet].
 * One alone is in the middle. At the top two are beside each other; at a side the library's keeps the middle.
 */
internal fun parkedHandles(
    floating: EdgeWindowState,
    console: EdgeWindowState?,
    sheet: ScreenEdge?,
): ParkedHandles = parkedHandles(floating.parkedAt, console?.parkedAt, sheet)

/** The same by the edges they are parked at, null for one that is not. */
internal fun parkedHandles(
    floating: ScreenEdge?,
    console: ScreenEdge?,
    sheet: ScreenEdge?,
): ParkedHandles {
    val meet = floating != null && floating == console
    if (meet && floating == ScreenEdge.Top) return ParkedHandles(floating = TOP_APART, console = -TOP_APART)
    val isCrowded = meet && sheet == console
    return ParkedHandles(
        floating = if (meet || (floating != null && floating == sheet)) -SIDE_APART else 0.dp,
        // Crowded, the library's is about to go, and leaves it the middle.
        console = if (console != null && console == sheet && !isCrowded) -SIDE_APART else 0.dp,
        isCrowded = isCrowded,
    )
}

private val EdgeWindowState.parkedAt: ScreenEdge? get() = edge.takeIf { presence.targetState && park.parked }

/** Whether the handle between the panes of [split] is out of the reach of the window, which would otherwise lie on it. */
internal fun FloatingTabWindow.isClearOf(
    split: SplitView,
    density: Density,
): Boolean {
    if (!isInFront) return true
    val at = split.area.along(split.ratio)
    val rest = edge.rest
    val reach = with(density) { DIVIDER_REACH.toPx() }
    // One above the other the divider lies all across, as does a window at the top.
    val (from, to) = if (split.room.axis == SplitAxis.Across) rest.left to rest.right else rest.top to rest.bottom
    return at < from - reach || at > to + reach
}

/**
 * Whether the window is to go for the keyboard of a field in the page under it, which it could otherwise cover. While [may]
 * says so, and not for a keyboard that is only on its way out, as after a touch from the window to that page.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberDucksForKeyboard(may: Boolean): Boolean {
    val density = LocalDensity.current
    val keyboard = WindowInsets.imeAnimationTarget
    val latestMay by rememberUpdatedState(may)
    var ducks by remember { mutableStateOf(false) }
    LaunchedEffect(keyboard, density) {
        snapshotFlow { latestMay && keyboard.getBottom(density) > 0 }.collectLatest {
            if (it) delay(KEYBOARD_SETTLE_MS)
            ducks = it
        }
    }
    return ducks
}

/** Two handles at the top, from the middle: they are 88 dp wide, and 12 dp apart. */
private val TOP_APART = 50.dp

/** Two at a side: the same. */
private val SIDE_APART = 100.dp

/** What the divider's handle has around it to be taken by. */
private val DIVIDER_REACH = 24.dp

/** How long a keyboard may stay on its way out before it counts as one that is there. */
private const val KEYBOARD_SETTLE_MS = 250L
