package org.iloni.fetch.ui.window

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min

/** Where a floating window rests on the screen, and its controls outside it. In pixels. */
@Immutable
internal data class FloatingWindowPlan(
    val window: Rect,
    val controls: Rect,
    /** The controls stand in a column at the window's end rather than in a row under it. */
    val controlsBeside: Boolean,
)

/**
 * Lays a floating window out in [clear], the part of the [screen] free of system bars, cutouts and the keyboard.
 *
 * It takes nearly all the room a phone has, with enough of what is under it left at its edges to tell that it
 * floats and to be tapped, and keeps to a page's comfortable width on a wide screen. Its controls are a row
 * below it, where a thumb is. A screen too short to give up a row, a phone on its side, has them beside it, at its foot.
 * That goes by the [screen], so the keyboard never moves them from one place to the other. Beside it they take a row
 * for what is not a button and [buttonRows] for the buttons.
 */
internal fun Density.floatingWindowPlan(
    screen: DpSize,
    clear: Rect,
    buttonRows: Int = 1,
): FloatingWindowPlan {
    val gap = GAP.toPx()
    val side = SIDE_MARGIN.toPx()
    val top = clear.top + TOP_MARGIN.toPx()
    val bottom = clear.bottom - BOTTOM_MARGIN.toPx()
    if (screen.width > screen.height && screen.height < SHORT_SCREEN) {
        val column = COLUMN_WIDTH.toPx()
        val room = clear.width - side * 2 - gap - column
        val width = room.coerceIn(1f, MAX_WIDTH.toPx())
        val left = clear.left + side + (room - width).coerceAtLeast(0f) / 2
        val window = Rect(left, clear.top + gap, left + width, maxOf(bottom, clear.top + gap + 1f))
        val start = window.right + gap
        // No taller than they are: a tap over them is one outside the window.
        val foot = maxOf(window.top, window.bottom - (ROW_HEIGHT + (COLUMN_GAP + ROW_HEIGHT) * buttonRows).toPx())
        return FloatingWindowPlan(window, Rect(start, foot, start + column, window.bottom), true)
    }
    val row = ROW_HEIGHT.toPx()
    val share = if (clear.width >= WIDE_SCREEN.toPx()) WIDE_SHARE else 1f
    val width = minOf((clear.width - side * 2) * share, MAX_WIDTH.toPx()).coerceAtLeast(1f)
    val center = clear.center.x
    val controlsTop = bottom - row
    val window = Rect(center - width / 2, top, center + width / 2, maxOf(controlsTop - gap, top + 1f))
    val rowWidth = min(MAX_ROW_WIDTH, width.toDp()).toPx()
    return FloatingWindowPlan(
        window = window,
        controls = Rect(center - rowWidth / 2, controlsTop, center + rowWidth / 2, bottom),
        controlsBeside = false,
    )
}

private val SIDE_MARGIN = 12.dp
private val TOP_MARGIN = 16.dp
private val BOTTOM_MARGIN = 12.dp

/** Between the window and its controls. */
private val GAP = 10.dp
private val ROW_HEIGHT = 48.dp
private val MAX_ROW_WIDTH = 480.dp
private val COLUMN_WIDTH = 164.dp

/** Between the rows of controls in it. */
private val COLUMN_GAP = 8.dp

/** As wide as a page needs to be on a tablet. */
private val MAX_WIDTH = 720.dp

/** From here on a window leaves room at its sides rather than filling the width. */
private val WIDE_SCREEN = 600.dp
private const val WIDE_SHARE = 0.88f

/** A screen lower than this has no height to give to a row of controls. */
private val SHORT_SCREEN = 480.dp
