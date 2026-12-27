package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.iloni.fetch.browser.SplitSlot
import kotlin.math.abs

/**
 * A page that a flight of the [TabSwitcherTransition] carries between its place on the screen and [tabId]'s card:
 * the page that fills the screen or, in split view, either of the two.
 */
@Stable
internal class FlownPage(
    val tabId: String,
    /** Its pane in the split view; null for a page that fills the screen. */
    val slot: SplitSlot?,
    /** Where its card shows its picture at rest, as the flight started, or the screen's edge on the way there. */
    var card: Rect,
) {
    /** How far each of its edges still is off its way after a finger let go of it, in pixels. */
    val drift = Animatable(Rect.Zero, Rect.VectorConverter, DRIFT_THRESHOLD)

    /** Its way is to its half of the screen, for a tab to be chosen beside it ([TabPicker]), rather than to its card. */
    var lands = false
        private set

    /** How far it was from there as it was let go. */
    private var landsFrom = 1f

    /** How much of that is left, from 1 to 0. */
    val leftToLand: Float get() = if (lands) (drift.value.reach() / landsFrom).coerceIn(0f, 1f) else 0f

    fun land(from: Float) {
        lands = true
        landsFrom = from.coerceAtLeast(1f)
    }

    /** Whether anything shows of that card, which has then read the page's picture. */
    var isInSight = true

    /** The page in the other pane. */
    var other: FlownPage? = null

    /** The page it keeps to the side of under a finger; null for the one that the finger has. */
    var leader: FlownPage? = null
}

/** The cards as a grid's [plan] has them, mirrored if [isRtl]. */
internal class PlannedCards(
    private val plan: SwitcherPlan,
    private val isRtl: Boolean,
) {
    /** Where [tabId]'s card has its picture, from where any other card of the plan has its own by [measured]. */
    fun pictureOf(
        tabId: String,
        measured: Map<String, Rect>,
    ): Rect? {
        // Those on the shelf only say where another there is, which may not stand where the plan has it.
        val places = plan.places.takeIf { all -> all.any { it.tabId == tabId } } ?: plan.shelf?.places.orEmpty()
        val card = places.firstOrNull { it.tabId == tabId }?.bounds ?: return null
        val (known, picture) =
            places.firstNotNullOfOrNull { place -> measured[place.tabId]?.let { place.bounds to it } } ?: return null
        val (left, right) =
            if (isRtl) {
                known.right - card.right to known.left - card.left
            } else {
                card.left - known.left to card.right - known.right
            }
        return Rect(
            left = picture.left + left,
            top = picture.top + (card.top - known.top),
            right = picture.right + right,
            bottom = picture.bottom + (card.bottom - known.bottom),
        )
    }
}

/** A page in a finger's hold: from [place], which it leaves at 0, to where [wayAt] has it for a fraction of the way. */
internal class HeldPage(
    val place: Rect,
    val wayAt: (fraction: Float) -> Rect,
    /** The page the finger has, if that is the one in the other pane, which this one stays beside. */
    val leader: HeldPage? = null,
)

/**
 * Moved along the axis on which [place] lies beside [otherPlace], to lie on the same side of [other] and as far from
 * it, by its scale.
 */
internal fun Rect.beside(
    other: Rect,
    place: Rect,
    otherPlace: Rect,
): Rect {
    val scale = if (otherPlace.width > 0f) other.width / otherPlace.width else 1f
    return when {
        place.bottom <= otherPlace.top -> {
            translate(0f, other.top - (otherPlace.top - place.bottom) * scale - bottom)
        }

        place.top >= otherPlace.bottom -> {
            translate(0f, other.bottom + (place.top - otherPlace.bottom) * scale - top)
        }

        place.right <= otherPlace.left -> {
            translate(other.left - (otherPlace.left - place.right) * scale - right, 0f)
        }

        place.left >= otherPlace.right -> {
            translate(other.right + (place.left - otherPlace.right) * scale - left, 0f)
        }

        else -> {
            this
        }
    }
}

/** Each edge moved by as much as [by] has for it. */
internal fun Rect.moved(by: Rect): Rect = Rect(left + by.left, top + by.top, right + by.right, bottom + by.bottom)

/** How far each edge is from that of [other]. */
internal fun Rect.from(other: Rect): Rect =
    Rect(left - other.left, top - other.top, right - other.right, bottom - other.bottom)

/** The furthest that any of its edges says to move. */
internal fun Rect.reach(): Float = maxOf(maxOf(abs(left), abs(right)), maxOf(abs(top), abs(bottom)))

/** Pixels off its way at which a page is in place. */
private val DRIFT_THRESHOLD = Rect(0.5f, 0.5f, 0.5f, 0.5f)
