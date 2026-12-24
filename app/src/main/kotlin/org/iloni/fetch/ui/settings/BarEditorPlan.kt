package org.iloni.fetch.ui.settings

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.BarButtons

/** The sizes the toolbar editor is laid out by, in pixels. */
internal data class BarEditorSizes(
    val width: Float,
    /** A button's touch target. */
    val button: Float,
    /** Between the edge of the bar and what is on it. */
    val inset: Float,
    /** The least room the address is shown with. */
    val addressMin: Float,
    /** What is between the bar and the tray under it: the hint and the tray's heading. */
    val between: Float,
    /** The least width of a button's place in the tray, with its name. */
    val trayCellMin: Float,
    val trayCellHeight: Float,
)

/**
 * Where everything in the toolbar editor is: the bar's own buttons and the address in reading order,
 * going on in a further row where a narrow screen cannot fit them in one, over a tray of the other
 * actions, each always in the catalog's order. Positions are the centers of the icons, counted from the
 * reading start, so nothing here knows of the reading direction. Pure, as a drag tries many of them out.
 */
internal data class BarEditorPlan(
    val onBar: Map<BarAction, Offset>,
    val address: Rect,
    val barHeight: Float,
    val inTray: Map<BarAction, Offset>,
    val trayCellWidth: Float,
    val height: Float,
) {
    fun centerOf(action: BarAction): Offset? = onBar[action] ?: inTray[action]
}

/** The editor's plan with [buttons] on the bar, and room for a [card] that tall between it and the tray. */
internal fun barEditorPlan(
    buttons: BarButtons,
    sizes: BarEditorSizes,
    card: Float = 0f,
): BarEditorPlan {
    val room = (sizes.width - sizes.inset * 2).coerceAtLeast(sizes.addressMin)
    val widths =
        buttons.before.map { sizes.button } + sizes.addressMin + buttons.after.map { sizes.button }
    val addressAt = buttons.before.size

    // Which row each item is in, filled one after the other.
    val rows = mutableListOf(mutableListOf<Int>())
    var used = 0f
    widths.forEachIndexed { index, width ->
        if (used + width > room && rows.last().isNotEmpty()) {
            rows += mutableListOf<Int>()
            used = 0f
        }
        rows.last() += index
        used += width
    }

    val centers = arrayOfNulls<Offset>(widths.size)
    var address = Rect.Zero
    rows.forEachIndexed { row, items ->
        val top = sizes.inset + row * sizes.button
        val spare = room - items.sumOf { widths[it].toDouble() }.toFloat()
        var x = sizes.inset
        for (item in items) {
            // The address takes what its row has left over.
            val width = widths[item] + if (item == addressAt) spare else 0f
            centers[item] = Offset(x + width / 2, top + sizes.button / 2)
            if (item == addressAt) address = Rect(x, top, x + width, top + sizes.button)
            x += width
        }
    }

    val barHeight = sizes.inset * 2 + rows.size * sizes.button
    val trayTop = barHeight + sizes.between + card
    val columns = (sizes.width / sizes.trayCellMin).toInt().coerceAtLeast(1)
    val cell = sizes.width / columns
    val offBar = BarAction.entries.filter { it !in buttons }
    val trayRows = (offBar.size + columns - 1) / columns
    return BarEditorPlan(
        onBar =
            buttons.all.withIndex().associate { (index, action) ->
                action to centers[if (index < addressAt) index else index + 1]!!
            },
        address = address,
        barHeight = barHeight,
        inTray =
            offBar.withIndex().associate { (index, action) ->
                val row = index / columns
                action to
                    Offset(
                        cell * (index % columns + 0.5f),
                        trayTop + row * sizes.trayCellHeight + sizes.button / 2,
                    )
            },
        trayCellWidth = cell,
        height = trayTop + trayRows * sizes.trayCellHeight,
    )
}

/** What letting an action go does. */
internal sealed interface BarDrop {
    val buttons: BarButtons

    /** The bar as it is with the action where it is held. */
    data class Placed(
        override val buttons: BarButtons,
    ) : BarDrop

    /** The bar has all the buttons it takes, so the action goes back. */
    data class Full(
        override val buttons: BarButtons,
    ) : BarDrop

    /** Off the bar, which the action cannot leave, so it keeps a place there. */
    data class Stays(
        override val buttons: BarButtons,
    ) : BarDrop
}

/**
 * The bar with [action], held with its icon at [center], where it is: at the nearest place on the bar while it is
 * over it or no more than [reach] below, and off it otherwise. A place further away than the one it has in [buttons] by
 * less than [reluctance] is not worth the others moving for.
 */
internal fun dropAt(
    action: BarAction,
    center: Offset,
    buttons: BarButtons,
    capacity: Int,
    sizes: BarEditorSizes,
    reach: Float,
    reluctance: Float,
): BarDrop {
    val rest = buttons.without(action)
    val isOff = center.y > barEditorPlan(buttons, sizes).barHeight + reach
    if (isOff) return if (action.isRemovable) BarDrop.Placed(rest) else BarDrop.Stays(buttons)
    if (rest.size >= capacity) return BarDrop.Full(rest)

    fun distance(candidate: BarButtons): Float =
        (barEditorPlan(candidate, sizes).onBar.getValue(action) - center).getDistance()
    // The address has a place too.
    val nearest = (0..rest.size + 1).map { rest.with(action, it) }.distinct().minBy(::distance)
    val stays = action in buttons && distance(nearest) + reluctance > distance(buttons)
    return BarDrop.Placed(if (stays) buttons else nearest)
}

/** [action] one place further along the bar by [step], across the address if that is what is next; null at an end. */
internal fun BarButtons.moved(
    action: BarAction,
    step: Int,
): BarButtons? {
    val from = placeOf(action)
    val to = from + step
    // Without the action there are as many places as there are buttons with it, and the address.
    if (from < 0 || to !in 0..size) return null
    return with(action, to)
}
