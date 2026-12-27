package org.iloni.fetch.ui.bar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.util.lerp
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import kotlin.math.roundToInt

/** Where each of the strip's entries stands, in pixels from the start of its content. */
@Immutable
internal data class StripLayout(
    /** The room each entry takes, the gap after it included. */
    val extents: List<Int>,
    val gapPx: Int,
) {
    fun start(index: Int): Int = extents.take(index).sum()

    /** How wide the entry itself is; nothing once its room is down to the gap. */
    fun width(index: Int): Int = (extents[index] - gapPx).coerceAtLeast(0)

    /** How far a list that starts [offset] pixels into its entry [index] is scrolled. */
    fun scrolled(
        index: Int,
        offset: Int,
    ): Int = start(index) + offset

    /** The entry at [position], and how far into it that is. */
    fun entryAt(position: Int): Pair<Int, Int> {
        val index = extents.indices.lastOrNull { start(it) <= position } ?: 0
        return index to position - start(index)
    }
}

/** The room an entry takes in the strip, in pixels with the gap after it, and how much of it shows. */
@Immutable
internal data class StripRoom(
    val extent: Float,
    val alpha: Float = 1f,
) {
    fun toward(
        other: StripRoom,
        fraction: Float,
    ) = StripRoom(lerp(extent, other.extent, fraction), lerp(alpha, other.alpha, fraction))

    companion object {
        val None = StripRoom(0f, 0f)
    }
}

/** An entry on its way between two rooms. One that has left keeps its place until its room is gone. */
@Immutable
internal data class StripSlot(
    val entry: StripEntry,
    val from: StripRoom,
    val to: StripRoom,
    val isLeaving: Boolean = false,
    /** The group that was just dissolved around it, whose tint is still going. */
    val formerGroup: TabStripGroup? = null,
    /** What an entry that now stands elsewhere leaves in its old place, to close up. */
    val isTrace: Boolean = false,
) {
    val key: String get() = if (isTrace) "trace:${entry.key}" else entry.key

    /** The group whose tint it stands on. */
    val tintGroup: TabStripGroup? get() = entry.group ?: formerGroup

    fun at(fraction: Float): StripRoom = from.toward(to, fraction)
}

/** An entry and the room it is to have. */
@Immutable
internal data class SizedEntry(
    val entry: StripEntry,
    val extent: Int,
)

/**
 * The strip's entries going from one arrangement to the next, all on one [progress], so that chips,
 * the tint behind a group and the active tab's backing never disagree about where an edge is: entries
 * that come grow out of the seam they stand in, those that go close up into it, and the rest share
 * what that leaves. A tab that moves as it comes on screen does both, one at either place.
 */
internal class StripMove(
    val slots: List<StripSlot>,
    val gapPx: Int,
    val progress: Animatable<Float, AnimationVector1D>,
) {
    /** Where everything stands now. Read while laying out or drawing, it follows the move frame by frame. */
    val layout: StripLayout by derivedStateOf { layoutAt(progress.value) }

    /** Where everything will stand, those leaving at no size. */
    val settled: StripLayout = layoutAt(1f)

    val hasLanded: Boolean get() = progress.value >= 1f

    /** The same arrangement at rest, without the entries that have left. */
    val landed: StripMove by lazy(LazyThreadSafetyMode.NONE) {
        if (slots.none { it.isLeaving || it.from != it.to }) {
            this
        } else {
            StripMove(
                slots.filterNot { it.isLeaving }.map { it.copy(from = it.to, formerGroup = null) },
                gapPx,
                Animatable(1f),
            )
        }
    }

    fun alpha(index: Int): Float = slots[index].at(progress.value).alpha

    private fun layoutAt(fraction: Float): StripLayout {
        val extents = slots.map { it.at(fraction).extent.roundToInt() }.toMutableList()
        // A list takes a first item without any size for one scrolled past, and would leave it there as it grows.
        if (slots.firstOrNull()?.isLeaving == false) extents[0] = extents[0].coerceAtLeast(1)
        return StripLayout(extents, gapPx)
    }

    /**
     * The move from here to [places]. New names or widths for the same entries (a page's title, a strip
     * that is itself being resized) are taken over as they are, midway through a move too; entries that come
     * and go start a move from wherever everything is now. A strip with nothing left of the last one, as
     * between regular and private tabs, is simply there. A tab that comes down to its icon, or gets its title back,
     * takes the others along as those that come and go do.
     */
    fun toward(places: List<SizedEntry>): StripMove {
        val staying = slots.filterNot { it.isLeaving }
        val isSame = staying.map { it.key } == places.map { it.entry.key }
        if (isSame && staying.zip(places).all { (slot, place) -> slot.entry.iconForm == place.entry.iconForm }) {
            val byKey = places.associateBy { it.entry.key }
            val updated =
                slots.map { slot ->
                    val place = byKey[slot.key].takeUnless { slot.isLeaving } ?: return@map slot
                    val room = StripRoom(place.extent.toFloat())
                    slot.copy(entry = place.entry, from = if (hasLanded) room else slot.from, to = room)
                }
            return StripMove(updated, gapPx, progress)
        }
        val shown = slots.associateBy { it.key }
        if (places.none { it.entry.key in shown }) return at(places, gapPx)
        return StripMove(merge(slots, places, progress.value), gapPx, Animatable(0f))
    }

    companion object {
        /** [places] at rest. */
        fun at(
            places: List<SizedEntry>,
            gapPx: Int,
        ): StripMove {
            val slots =
                places.map { place ->
                    StripRoom(place.extent.toFloat()).let { StripSlot(place.entry, from = it, to = it) }
                }
            return StripMove(slots, gapPx, Animatable(1f))
        }

        /** [places], with those of [slots] not among them closing up behind the entry they stood after. */
        private fun merge(
            slots: List<StripSlot>,
            places: List<SizedEntry>,
            fraction: Float,
        ): List<StripSlot> {
            val shown = slots.associateBy { it.key }
            val next = places.mapTo(HashSet()) { it.entry.key }
            val leaving = mutableMapOf<String?, MutableList<StripSlot>>()
            // Without its label a group is no more, though its tabs stay.
            val dissolved =
                slots.mapNotNullTo(HashSet()) { slot ->
                    slot.tintGroup?.id.takeIf { slot.entry is StripEntry.Label && slot.key !in next }
                }
            val moved = movedTabs(slots, places)
            var after: String? = null
            for (slot in slots) {
                if (slot.key in next && slot.key !in moved) {
                    after = slot.key
                } else if (!slot.isTrace || slot.entry.key !in moved) {
                    leaving.getOrPut(after) { mutableListOf() } +=
                        StripSlot(
                            slot.entry,
                            from = slot.at(fraction),
                            to = StripRoom.None,
                            isLeaving = true,
                            isTrace = slot.isTrace || slot.key in moved,
                        )
                }
            }
            return buildList {
                addAll(leaving[null].orEmpty())
                for (place in places) {
                    val key = place.entry.key
                    add(
                        StripSlot(
                            entry = place.entry,
                            from = shown[key]?.takeUnless { key in moved }?.at(fraction) ?: StripRoom.None,
                            to = StripRoom(place.extent.toFloat()),
                            formerGroup = shown[key]?.tintGroup?.takeIf { it.id in dissolved },
                        ),
                    )
                    addAll(leaving[key].orEmpty())
                }
            }
        }

        /**
         * The tabs that [places] has on another side of their neighbors than [slots]: those that were pinned or are no
         * longer, or else the active one, if all but that is as it was.
         */
        private fun movedTabs(
            slots: List<StripSlot>,
            places: List<SizedEntry>,
        ): Set<String> {
            val active = places.firstOrNull { (it.entry as? StripEntry.Chip)?.tab?.isActive == true }?.entry?.key
            val before = slots.map { it.key }
            val after = places.map { it.entry.key }
            val stayed = before.intersect(after.toSet()).toList()
            val now = after.intersect(before.toSet()).toList()
            if (stayed == now) return emptySet()
            val wasPinned = slots.filter { !it.isLeaving && it.entry.isPinned }.mapTo(HashSet()) { it.entry.key }
            val changed = places.map { it.entry }.filter { it.isPinned != (it.key in wasPinned) }.map { it.key }
            // The active one may only seem to have moved, as others went past it.
            if (changed.isEmpty()) return setOfNotNull(active.takeIf { stayed - it == now - it })
            // Without those that stand among the rest as they did, such as the first of several that are pinned.
            return changed.fold(changed.toSet()) { moved, key ->
                val fewer = moved - key
                if (stayed - fewer == now - fewer) fewer else moved
            }
        }
    }
}

private val StripEntry.isPinned: Boolean get() = (this as? StripEntry.Chip)?.tab?.isPinned == true

/** Which of the widths of its own a chip that is only an icon has; 0 for all others. */
private val StripEntry.iconForm: Int
    get() {
        val tab = (this as? StripEntry.Chip)?.tab ?: return 0
        return if (!tab.asIcon) {
            0
        } else if (tab.inSplit) {
            2
        } else {
            1
        }
    }

/** The strip's move to [places], [gapPx] apart, from wherever it was. At rest the first time. */
@Composable
internal fun rememberStripMove(
    places: List<SizedEntry>,
    gapPx: Int,
): StripMove {
    val last = remember(gapPx) { LastMove() }
    val move =
        remember(places, last) {
            // Where it is right now, once; following it here would compose every frame.
            Snapshot.withoutReadObservation { last.move?.toward(places) ?: StripMove.at(places, gapPx) }
        }
    // Without overshoot: chips are cut to their room, and would show it.
    val spring = FetchTheme.motion.pane<Float>(FetchMotion.FRACTION_THRESHOLD)
    LaunchedEffect(move.progress) {
        if (!move.hasLanded) move.progress.animateTo(1f, spring)
    }
    val hasLanded by remember(move) { derivedStateOf { move.hasLanded } }
    val shown = if (hasLanded) move.landed else move
    SideEffect { last.move = shown }
    return shown
}

/** The move last shown. Not state: only the next one asks. */
private class LastMove {
    var move: StripMove? = null
}

/** A tab group's part of the strip: the slots from [first] to [last], those on their way out included. */
@Immutable
internal data class StripGroupSpan(
    val group: TabStripGroup,
    val first: Int,
    val last: Int,
)

/** Where each group among [slots] starts and ends. */
internal fun groupSpans(slots: List<StripSlot>): List<StripGroupSpan> =
    buildList {
        slots.forEachIndexed { index, slot ->
            val group = slot.tintGroup ?: return@forEachIndexed
            val open = lastOrNull()
            if (open != null && open.last == index - 1 && open.group.id == group.id) {
                this[lastIndex] = open.copy(last = index)
            } else {
                add(StripGroupSpan(group, index, index))
            }
        }
    }
