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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.iloni.fetch.browser.SplitPair
import org.iloni.fetch.browser.SplitSide
import org.iloni.fetch.core.design.FetchMotion

/** The page making room for a tab on its way to a side of the screen. */
@Immutable
internal data class SplitLean(
    /** The side the page leaves free, or the one whose pane would be replaced. */
    val vacates: SplitSide,
    /** 0 is where it was, 1 the place it would have in the split view. */
    val amount: Float,
)

/**
 * Where the pages of the split view stand (spec: Split view). A page is laid out once for the place
 * it comes to rest in, since a web page takes some frames to lay itself out anew, and everything in
 * between, a tab dragged over it or the divider, only moves the picture of it: scaled to cover its
 * place, cut to round corners, and blurred the further its width is from the one it was laid out for.
 */
@Stable
internal class SplitView {
    var area by mutableStateOf(PaneArea(0f, 0f))

    /** The left pane's share as the tabs have it: what pages are laid out for. */
    var ratio by mutableFloatStateOf(SplitPair.EVEN)
        private set

    /** The left pane's share under the finger, and until the tabs have it. */
    private var dragged by mutableStateOf<Float?>(null)

    /** Whether a finger is on the divider: the panes are then right where it is. */
    var isDividing by mutableStateOf(false)
        private set

    /** The active page has all of the screen, over the split view: fullscreen, or picture-in-picture. */
    var isMaximized by mutableStateOf(false)

    /** Whether pages go to their places at once: something covers the change, or motion is reduced. */
    var isStill by mutableStateOf(false)

    var lean by mutableStateOf<SplitLean?>(null)

    val liveRatio: Float get() = dragged ?: ratio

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

    /** What the page of a pane on [side] is laid out for; null is the whole area. */
    fun restOf(
        side: SplitSide?,
        isActive: Boolean,
    ): PanePose? = if (side == null || (isMaximized && isActive)) null else PanePose.pane(side, ratio)

    /** Where the page on [side] goes, or without one the page that fills the screen. */
    fun targetOf(
        side: SplitSide?,
        isActive: Boolean,
        isClosing: Boolean,
    ): PanePose {
        val lean = lean
        return when {
            isMaximized && isActive -> {
                PanePose.Full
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
                val pane = PanePose.pane(side, liveRatio)
                if (lean?.vacates != side) return pane
                // About to be replaced: it draws back under the tab held over it.
                val inset = (pane.right - pane.left) * PRESSED_INSET * lean.amount
                pane.copy(left = pane.left + inset, right = pane.right - inset)
            }
        }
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
    private var isLaidOut = false

    val isAtRest: Boolean get() = !pose.isRunning && pose.value == pose.targetValue

    fun poseIn(
        view: SplitView,
        target: PanePose,
    ): PanePose = if (view.isStill || view.isDividing || view.isMaximized) target else pose.value

    /** On the way into composition: the page is laid out for [rest] from this frame on. */
    fun layOut(
        rest: PanePose?,
        still: Boolean,
    ) {
        if (isLaidOut && rest != laidOutFor && !still) {
            haze = 1f
            holds++
        }
        laidOutFor = rest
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
            snapshotFlow { latestTarget() to (view.isStill || view.isDividing || view.isMaximized) }
                .collectLatest { (to, atOnce) ->
                    if (atOnce || motion.reducedMotion) pose.snapTo(to) else pose.animateTo(to, motion.bar(SETTLED))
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
