package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import kotlin.math.roundToInt

/**
 * The pinned tabs at the foot of the grid (ADR 0009), where the thumb is: small cards on a ground of their own, [top]
 * down the plan. Its [places], the ground first, are measured from its own top left corner, as it does not always
 * stand where the plan has it: while the list is scrolled away from its end the shelf stays in sight over the dock.
 */
internal class SwitcherShelf(
    val top: Int,
    val height: Int,
    val places: List<SwitcherPlace>,
    private val header: Int,
    private val rowStep: Int,
) {
    val bottom: Int get() = top + height

    /** How much of it stays in sight in [room]: all, or as many whole rows as fit, or nothing where none does. */
    fun stuckHeight(room: Int): Int {
        if (height <= room) return height
        val rows = (room - header) / rowStep
        return if (room > header && rows > 0) header + rows * rowStep else 0
    }

    /** The tab whose card is at [x], [y] of the shelf. */
    fun tabsAt(
        x: Float,
        y: Float,
    ): List<String> =
        places
            .firstOrNull { place ->
                place is SwitcherPlace.Pinned && x >= place.bounds.left && x < place.bounds.right &&
                    y >= place.bounds.top && y < place.bounds.bottom
            }?.let { listOfNotNull(it.tabId) }
            .orEmpty()
}

/** The shelf for [pinned], [top] down the plan, or null without any. */
internal fun switcherShelf(
    pinned: List<TabCard>,
    metrics: SwitcherMetrics,
    top: Int,
): SwitcherShelf? {
    if (pinned.isEmpty()) return null
    val columns = metrics.shelfColumns
    val step = (metrics.width - metrics.inset) / columns.toFloat()
    val cardHeight = ((step - metrics.inset) / PINNED_ASPECT).roundToInt()
    val rowStep = cardHeight + metrics.inset
    val height = metrics.shelfHeader + (pinned.size + columns - 1) / columns * rowStep
    val cards =
        pinned.mapIndexed { index, card ->
            val column = index % columns
            val row = metrics.shelfHeader + index / columns * rowStep
            val left = metrics.inset + (column * step).roundToInt()
            SwitcherPlace.Pinned(card, IntRect(left, row, ((column + 1) * step).roundToInt(), row + cardHeight))
        }
    return SwitcherShelf(
        top = top,
        height = height,
        places = listOf(SwitcherPlace.Shelf(IntRect(0, 0, metrics.width, height))) + cards,
        header = metrics.shelfHeader,
        rowStep = rowStep,
    )
}

/** How many of the shelf's cards stand side by side in a grid [width] wide: twice the grid's, but none too narrow to use. */
internal fun shelfColumns(
    width: Dp,
    columns: Int,
): Int = ((width - GROUP_INSET) / (PINNED_MIN_WIDTH + GROUP_INSET)).toInt().coerceIn(columns, columns * 2)

/**
 * Where the shelf stands on its way from plan to plan: how far down the list its top is, and how much of it stays in
 * sight. Read while placing.
 */
@Stable
internal class ShelfRest {
    private var top = Animatable(0f)
    private var kept = Animatable(0f)
    private var isThere = false

    /** Where its top is, in a list whose plan starts at [planTop] and whose part in sight ends at [end]. */
    fun topIn(
        planTop: Int,
        end: Int,
    ): Int {
        val inSight = kept.value.roundToInt()
        return if (inSight > 0) minOf(naturalTop(planTop), end - inSight) else naturalTop(planTop)
    }

    /** Where the plan has it. */
    fun naturalTop(planTop: Int): Int = planTop + top.value.roundToInt()

    /** While composing: a [shelf] that is new is simply there, with [inSight] of it, and one that goes stays where it was. */
    fun update(
        shelf: SwitcherShelf?,
        inSight: Int,
    ) {
        if (shelf != null && !isThere) {
            top = Animatable(shelf.top.toFloat())
            kept = Animatable(inSight.toFloat())
        }
        isThere = shelf != null
    }

    suspend fun moveTo(
        shelf: SwitcherShelf,
        inSight: Int,
        spec: AnimationSpec<Float>,
    ) = coroutineScope {
        launch { top.animateTo(shelf.top.toFloat(), spec) }
        launch { kept.animateTo(inSight.toFloat(), spec) }
    }
}

/** The [ShelfRest] of the [shelf] in a grid laid out with [metrics], which keeps [inSight] of it in sight. */
@Composable
internal fun rememberShelfRest(
    shelf: SwitcherShelf?,
    inSight: Int,
    metrics: SwitcherMetrics,
): ShelfRest {
    val motion = FetchTheme.motion
    val rest = remember(metrics) { ShelfRest() }
    rest.update(shelf, inSight)
    // The spring the cards move on.
    LaunchedEffect(rest, shelf?.top, inSight) { if (shelf != null) rest.moveTo(shelf, inSight, motion.bar()) }
    return rest
}

/** The ground the pinned tabs' cards lie on, which hides the cards that pass under it and says what these are. */
@Composable
internal fun PinnedShelfGround(
    headerHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val shape = FetchTheme.shapes.card
    Box(
        modifier
            .clip(shape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.border, shape)
            .consumeTaps()
            .testTag(TAB_SHELF_TAG),
    ) {
        Row(
            Modifier.fillMaxWidth().height(headerHeight).padding(horizontal = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Icon(
                imageVector = FetchIcons.PinFilled,
                contentDescription = null,
                tint = colors.contentMuted,
                modifier = Modifier.size(SHELF_ICON_SIZE),
            )
            Text(
                text = stringResource(R.string.tabs_pinned),
                style = FetchTheme.typography.caption,
                color = colors.contentMuted,
                maxLines = 1,
                modifier = Modifier.semantics { heading() },
            )
        }
    }
}

/** At most this much of the room for cards is the shelf's while the list is scrolled away from it. */
internal const val SHELF_SHARE = 0.4f

/** Room for a site's icon and a close control as large as a finger. */
private val PINNED_MIN_WIDTH = 72.dp
private const val PINNED_ASPECT = 0.7f
private val SHELF_ICON_SIZE = 12.dp

const val TAB_SHELF_TAG = "tab_shelf"
