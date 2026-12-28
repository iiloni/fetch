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
    /** Whether the address is in a field. */
    val hasField: Boolean,
    /** Between that field and the buttons beside it, which stand outside it; null where they are in it. */
    val fieldGap: Float?,
    /** Between the address's row and one under it, and between that and the edge. */
    val lowerInset: Float,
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
 * going on in a further row where a narrow screen cannot fit them in one, those of a row under the address spread
 * over it as they are on the bar, and a tray of the other actions under it all, each always in the catalog's order. Positions are the centers of the icons, counted from the
 * reading start, so nothing here knows of the reading direction. Pure, as a drag tries many of them out.
 */
internal data class BarEditorPlan(
    val onBar: Map<BarAction, Offset>,
    val address: Rect,
    /** The field the address is in, alone or with the buttons beside it; null on a bar without one. */
    val field: Rect?,
    /** Where the row under the address starts; null on a bar without one. */
    val lowerTop: Float?,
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
            if (item == addressAt) {
                val gap = sizes.fieldGap ?: 0f
                address =
                    Rect(
                        left = x + if (item == items.first()) 0f else gap,
                        top = top,
                        right = x + width - if (item == items.last()) 0f else gap,
                        bottom = top + sizes.button,
                    )
            }
            x += width
        }
    }

    // A row of their own has a gap over it, as on the bar.
    val lower = buttons.below.orEmpty()
    val addressBottom = sizes.inset + rows.size * sizes.button
    val lowerTop = addressBottom + sizes.lowerInset
    val perRow = (room / sizes.button).toInt().coerceAtLeast(1)
    val lowerCenters =
        lower.chunked(perRow).flatMapIndexed { row, items ->
            val share = room / items.size
            items.mapIndexed { index, action ->
                action to
                    Offset(
                        sizes.inset + share * (index + 0.5f),
                        lowerTop + row * sizes.button + sizes.button / 2,
                    )
            }
        }

    val lowerRows = (lower.size + perRow - 1) / perRow
    val barHeight =
        if (buttons.below == null) {
            addressBottom + sizes.inset
        } else {
            lowerTop + lowerRows.coerceAtLeast(1) * sizes.button + sizes.lowerInset
        }
    val trayTop = barHeight + sizes.between + card
    val columns = (sizes.width / sizes.trayCellMin).toInt().coerceAtLeast(1)
    val cell = sizes.width / columns
    val offBar = BarAction.entries.filter { it !in buttons }
    val trayRows = (offBar.size + columns - 1) / columns
    return BarEditorPlan(
        onBar =
            (buttons.before + buttons.after).withIndex().associate { (index, action) ->
                action to centers[if (index < addressAt) index else index + 1]!!
            } + lowerCenters,
        address = address,
        field =
            when {
                !sizes.hasField -> null
                sizes.fieldGap != null -> address
                else -> Rect(sizes.inset, sizes.inset, sizes.inset + room, addressBottom)
            },
        lowerTop = lowerTop.takeIf { buttons.below != null },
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

/** The most buttons a bar has room for: [beside] the address, and in a row [below] it. */
internal data class BarCapacity(
    val beside: Int,
    val below: Int = 0,
) {
    val total: Int get() = beside + below

    operator fun contains(buttons: BarButtons): Boolean =
        buttons.besideAddress <= beside && buttons.below.orEmpty().size <= below

    companion object {
        val Any = BarCapacity(Int.MAX_VALUE / 2, Int.MAX_VALUE / 2)
    }
}

/** What letting an action go does. */
internal sealed interface BarDrop {
    val buttons: BarButtons

    /** The bar as it is with the action where it is held. */
    data class Placed(
        override val buttons: BarButtons,
    ) : BarDrop

    /** The row it is held over has all the buttons it takes, so the bar is as it was when the action was lifted. */
    data class Full(
        override val buttons: BarButtons,
    ) : BarDrop

    /** Off the bar, or its row, which the action cannot leave, so it keeps a place there. */
    data class Stays(
        override val buttons: BarButtons,
        /** It is the last of its row, rather than one the bar cannot do without. */
        val isLastOfItsRow: Boolean,
    ) : BarDrop
}

/**
 * The bar with [action], held with its icon at [center], where it is: at the nearest place on the bar while it is
 * over it or no more than [reach] below, and off it otherwise. Of two rows it is the one held over that counts, however
 * far apart the few buttons in it are. A place further away than the one it has in [buttons] by
 * less than [reluctance] is not worth the others moving for. [lifted] is the bar as it was when the action was lifted.
 */
internal fun dropAt(
    action: BarAction,
    center: Offset,
    buttons: BarButtons,
    lifted: BarButtons,
    capacity: BarCapacity,
    sizes: BarEditorSizes,
    reach: Float,
    reluctance: Float,
): BarDrop {
    val rest = buttons.without(action)
    val shown = barEditorPlan(buttons, sizes)
    val isOff = center.y > shown.barHeight + reach
    val isLastOfItsRow = !buttons.canLeaveRow(action)
    if (isOff && !action.isRemovable) return BarDrop.Stays(buttons, isLastOfItsRow = false)
    if (isOff) return if (isLastOfItsRow) BarDrop.Stays(buttons, isLastOfItsRow = true) else BarDrop.Placed(rest)

    fun distance(candidate: BarButtons): Float =
        (barEditorPlan(candidate, sizes).onBar.getValue(action) - center).getDistance()
    // The address has a place too.
    val isLower = shown.lowerTop?.let { center.y > it - sizes.inset / 2 } ?: false
    val nearest =
        (0..rest.lastPlace)
            .map { rest.with(action, it) }
            .distinct()
            .filter { (action in it.below.orEmpty()) == isLower }
            .minBy(::distance)
    if (isLastOfItsRow) {
        return if (nearest == buttons) BarDrop.Placed(buttons) else BarDrop.Stays(buttons, isLastOfItsRow = true)
    }
    if (nearest !in capacity) return BarDrop.Full(lifted)
    val isInItsRow = action in buttons && (action in buttons.below.orEmpty()) == isLower
    val stays = isInItsRow && distance(nearest) + reluctance > distance(buttons)
    return BarDrop.Placed(if (stays) buttons else nearest)
}

/**
 * [action] one place further along the bar by [step], across the address or into the other row if that is what is next;
 * null at an end, and where the row has no room.
 */
internal fun BarButtons.moved(
    action: BarAction,
    step: Int,
    capacity: BarCapacity = BarCapacity.Any,
): BarButtons? {
    val from = placeOf(action)
    val to = from + step
    if (from < 0 || to !in 0..without(action).lastPlace) return null
    return with(action, to).takeIf { it in capacity && it.below?.isEmpty() != true }
}
