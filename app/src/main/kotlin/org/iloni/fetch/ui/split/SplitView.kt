package org.iloni.fetch.ui.split

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.core.design.FetchMotion

/** The page making room for a tab on its way to a side of the screen. */
@Immutable
internal data class SplitLean(
    /** The side the page leaves free, or the one whose pane would be replaced. */
    val vacates: SplitSlot,
    /** 0 is where it was, 1 the place it would have in the split view. */
    val amount: Float,
)

/**
 * Where the pages of the split view stand (spec: Split view). A page is laid out once for the place
 * it comes to rest in, since a web page takes some frames to lay itself out anew, and everything in
 * between, a tab dragged over it or the divider, only moves the picture of it: scaled to cover its
 * place, cut to round corners, and blurred the further its width is from the one it was laid out for.
 * One above the other, panes stay as wide as they are, and a page is only cut off ([frame]).
 */
@Stable
internal class SplitView {
    var area by mutableStateOf(PaneArea(0f, 0f))

    /** How the panes lie in the window. */
    var room by mutableStateOf(SplitRoom())

    /** The first pane's share as the tabs have it: what pages are laid out for. */
    var ratio by mutableFloatStateOf(SplitPair.EVEN)
        private set

    /** The first pane's share under the finger, and until the tabs have it. */
    private var dragged by mutableStateOf<Float?>(null)

    /** Whether a finger is on the divider: the panes are then right where it is. */
    var isDividing by mutableStateOf(false)
        private set

    /** The active page has all of the screen, over the split view: fullscreen, or picture-in-picture. */
    var isMaximized by mutableStateOf(false)

    /** Whether pages go to their places at once: something covers the change, or motion is reduced. */
    var isStill by mutableStateOf(false)

    var lean by mutableStateOf<SplitLean?>(null)

    /**
     * How far the page on screen has drawn back to its pane ([drawnBackTo]), from 0 to 1, while the tab to go beside it is still
     * to be chosen. Null when none is. It is where this has it, as under a finger.
     */
    var drawnBack by mutableStateOf<(() -> Float)?>(null)

    var drawnBackTo by mutableStateOf(SplitSlot.First)

    /** Where it draws back to rather than to a pane: the place of the window it is to float in. */
    var stand by mutableStateOf<(() -> PageStand?)?>(null)

    /** Whether pages are where a finger, or whatever else has them, says. */
    val isLed: Boolean get() = isDividing || drawnBack != null

    /** The most of the area that the upper pane keeps in sight while the lower one is raised over it; null when it is not. */
    private var raisedTo by mutableStateOf<Float?>(null)

    val liveRatio: Float get() = dragged ?: ratio

    /** Whether the lower pane stands over the upper one, clear of the keyboard. */
    val isRaised: Boolean get() = raisedTo.let { it != null && it < ratio }

    /** The tabs' ratio, on the way into composition. */
    fun follow(committed: Float) {
        if (committed != ratio) {
            ratio = committed
            if (!isDividing) dragged = null
        }
    }

    fun divide(live: Float) {
        isDividing = true
        dragged = live.coerceIn(0f, 1f)
    }

    /** The divider let go, to rest at [at]; null when the split view ends or goes back as it was. */
    fun settle(at: Float?) {
        isDividing = false
        dragged = at?.takeIf { it != ratio }
    }

    /** No split view, or no divider, is there to be dragged: nothing of a drag is left for the next one. */
    fun release() {
        isDividing = false
        dragged = null
    }

    /**
     * The [keyboard], in pixels from the window's foot, is up for the pane [focused]. One above the other, the
     * lower pane then rises over the upper one, which stays as it is under it, until both show half of the
     * room above the keyboard, or [least] pixels of it. The upper pane has its field in sight as it is.
     */
    fun clear(
        keyboard: Int,
        focused: SplitSlot?,
        least: Float,
    ) {
        val rises = keyboard > 0 && focused == SplitSlot.Second && room.axis == SplitAxis.Down && !isMaximized
        val above = area.height - keyboard
        val height = maxOf((above - area.insetTop - area.gap) / 2, least)
        val to = if (rises) area.shareOf(above - height - area.gap / 2) else null
        if (to != raisedTo) raisedTo = to
    }

    /** The pane on [side], where the divider is at [ratio]. */
    private fun paneOf(
        side: SplitSlot,
        ratio: Float,
    ): PanePose = PanePose.pane(side, if (side == SplitSlot.Second) minOf(ratio, raisedTo ?: ratio) else ratio)

    /** What the page of a pane on [side] is laid out for; null is the whole area. */
    fun restOf(
        side: SplitSlot?,
        isActive: Boolean,
    ): PanePose? {
        if (side == null || (isMaximized && isActive)) return null
        val stand = if (drawnBack != null) stand?.invoke() else null
        return if (stand != null) drawingBack(1f, stand, drawnBackTo) else paneOf(side, ratio)
    }

    /** Where the page on [side] goes, or without one the page that fills the screen. */
    fun targetOf(
        side: SplitSlot?,
        isActive: Boolean,
        isClosing: Boolean,
    ): PanePose {
        val lean = lean
        val drawnBack = drawnBack
        return when {
            isMaximized && isActive -> {
                PanePose.Full
            }

            drawnBack != null && side != drawnBackTo.opposite && !isClosing -> {
                drawingBack(drawnBack(), stand?.invoke(), drawnBackTo)
            }

            side == null -> {
                if (lean == null) return PanePose.Full
                lerp(PanePose.Full, PanePose.pane(lean.vacates.opposite, SplitPair.EVEN), lean.amount)
                    // A card from the first, so its corners are round before it has moved far.
                    .copy(card = (lean.amount * CARD_LEAD).coerceIn(0f, 1f))
            }

            isClosing -> {
                PanePose.closed(side)
            }

            else -> {
                val pane = paneOf(side, liveRatio)
                if (lean?.vacates != side) return pane
                // About to be replaced: it draws back under the tab held over it.
                val inset = (pane.end - pane.start) * PRESSED_INSET * lean.amount
                pane.copy(start = pane.start + inset, end = pane.end - inset)
            }
        }
    }

    private fun drawingBack(
        amount: Float,
        stand: PageStand?,
        to: SplitSlot,
    ): PanePose {
        val card = (amount * CARD_LEAD).coerceIn(0f, 1f)
        if (stand == null) return lerp(PanePose.Full, paneOf(to, ratio), amount).copy(card = card)
        if (amount <= 0f) return PanePose.Full
        val bounds = lerp(area.bounds(PanePose.Full), stand.bounds, amount)
        return PanePose.Full.copy(card = card, stand = stand.copy(bounds = bounds))
    }

    /**
     * Where the page on screen shows, drawn back by [amount] to the pane [to] or to a [stand]: with what it has of the
     * system's bars, until it is a card.
     */
    fun drawnBackBy(
        amount: Float,
        stand: PageStand? = null,
        to: SplitSlot = SplitSlot.First,
    ): RoundRect {
        val pose = drawingBack(amount, stand, to)
        val whole = Rect(0f, 0f, area.width, area.height)
        return RoundRect(lerp(whole, area.bounds(pose), pose.card), CornerRadius(area.cornerOf(pose)))
    }

    private companion object {
        const val CARD_LEAD = 5f
        const val PRESSED_INSET = 0.08f
    }
}

/** Where one page stands, on its way or at rest. */
@Stable
internal class PaneMotion(
    initial: PanePose = PanePose.Full,
) {
    private val pose = Animatable(initial, PanePose.Converter, SETTLED)

    /** Covers the moment a page takes to lay itself out for a new place. */
    var haze by mutableFloatStateOf(0f)
        private set

    private var holds by mutableIntStateOf(0)
    private var laidOutFor: PanePose? = null
    private var laidOutIn: SplitRoom? = null

    /** The room [pose] is of. In another one, after a fold or a turn, the page is in its place at once. */
    private var movedIn by mutableStateOf<SplitRoom?>(null)
    private var isLaidOut = false

    val isAtRest: Boolean get() = !pose.isRunning && pose.value == pose.targetValue

    fun poseIn(
        view: SplitView,
        target: PanePose,
    ): PanePose {
        val moved = movedIn
        val isElsewhere = moved != null && moved != view.room
        return if (view.isStill || view.isLed || view.isMaximized || isElsewhere) target else pose.value
    }

    /** On the way into composition: the page is laid out for [rest] in [view] from this frame on. */
    fun layOut(
        rest: PanePose?,
        view: SplitView,
    ) {
        val room = view.room
        // One above the other a pane keeps its width, and its page its lines: only its foot comes and goes.
        val reflows = room.axis == SplitAxis.Across || (rest == null) != (laidOutFor == null)
        if (isLaidOut && rest != laidOutFor && reflows && room == laidOutIn && !view.isStill) {
            haze = 1f
            holds++
        }
        laidOutFor = rest
        laidOutIn = room
        isLaidOut = true
    }

    /** Follows [target], and says when it is there ([onRest]). */
    @Composable
    fun Follow(
        view: SplitView,
        motion: FetchMotion,
        target: () -> PanePose,
        onRest: () -> Unit,
    ) {
        val latestTarget by rememberUpdatedState(target)
        val latestOnRest by rememberUpdatedState(onRest)
        LaunchedEffect(this, motion) {
            snapshotFlow {
                Triple(latestTarget(), view.isStill || view.isLed || view.isMaximized, view.room)
            }.collectLatest { (to, atOnce, room) ->
                val isElsewhere = movedIn != null && movedIn != room
                if (atOnce || isElsewhere || motion.reducedMotion) {
                    pose.snapTo(to)
                    movedIn = room
                } else {
                    movedIn = room
                    pose.animateTo(to, motion.bar(SETTLED))
                }
                latestOnRest()
            }
        }
        LaunchedEffect(this, holds) {
            if (haze == 0f) return@LaunchedEffect
            delay(HAZE_HOLD_MS)
            animate(haze, 0f, animationSpec = motion.pane(FetchMotion.FRACTION_THRESHOLD)) { value, _ -> haze = value }
        }
    }

    private companion object {
        val SETTLED = PanePose(0.0005f, 0.0005f, 0.001f)

        /** About as long as a page needs to draw itself at a new width. */
        const val HAZE_HOLD_MS = 120L
    }
}
