package org.iloni.fetch.ui.window

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.UrlPillSide

/**
 * How large a window at the side of a wide screen is, in the [room] it can float in: about as wide as a phone,
 * so what is made for one fits as it is, and the page keeps the larger part of the screen.
 */
internal fun sideWindowSize(room: DpSize): DpSize =
    DpSize(
        width = (room.width * WIDTH_SHARE).coerceIn(MIN_WIDTH, MAX_WIDTH).coerceAtMost(room.width),
        height = room.height,
    )

/**
 * The sizes of a window at a side with [clear] room, which its inner edge resizes. It is no narrower than
 * [firstLeast] when it first opens.
 */
internal fun resizableSideSizes(
    clear: DpSize,
    firstLeast: Dp = MIN_WIDTH,
): EdgeWindowSizes =
    EdgeWindowSizes(
        least = RESIZED_LEAST,
        first = (clear.width * WIDTH_SHARE).coerceIn(firstLeast, MAX_WIDTH).coerceAtMost(clear.width),
        most = minOf(clear.width * RESIZED_MOST_SHARE, RESIZED_MOST, clear.width - RESIZED_LEAST),
    )

/** Gives what follows the size of a side window in the room there is, or, if it [wraps] its content, at most that height. */
internal fun Modifier.sideWindowSize(wraps: Boolean = false): Modifier =
    layout { measurable, constraints ->
        val size = sideWindowSize(DpSize(constraints.maxWidth.toDp(), constraints.maxHeight.toDp()))
        val width = size.width.roundToPx()
        val height = size.height.roundToPx()
        val window = measurable.measure(Constraints(width, width, if (wraps) 0 else height, height))
        layout(window.width, window.height) { window.place(0, 0) }
    }

/**
 * The side of a screen [screenWidth] pixels wide that such a window opens at: the one the menu is on, for the
 * same thumb. That is [pillSide], but on the card of two rows, which is as wide as the screen, wherever the
 * user has put the [menuButton].
 */
internal fun sideWindowSide(
    style: ExpandedBarStyle,
    pillSide: UrlPillSide,
    menuButton: Rect,
    screenWidth: Int,
): UrlPillSide =
    when {
        style == ExpandedBarStyle.OneRow || menuButton.isEmpty -> pillSide
        menuButton.center.x < screenWidth / 2f -> UrlPillSide.Left
        else -> UrlPillSide.Right
    }

private const val WIDTH_SHARE = 0.46f
private val MIN_WIDTH = 360.dp
private val MAX_WIDTH = 420.dp
private val RESIZED_LEAST = 320.dp
private const val RESIZED_MOST_SHARE = 0.6f
private val RESIZED_MOST = 640.dp
