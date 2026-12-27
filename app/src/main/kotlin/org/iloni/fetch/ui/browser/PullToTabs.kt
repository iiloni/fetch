package org.iloni.fetch.ui.browser

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.bar.SwipeUpFollower
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.tabs.SwitcherPull

/** Taking the page into the tab switcher: hands on a swipe up on the bar, plays its haptic and opens the switcher. */
@Stable
internal class PullToTabs(
    val state: SwitcherPull,
    private val isEnabled: () -> Boolean,
    /** Whether the page can follow a swipe up that began at a place in the root. */
    private val canLift: (from: Offset) -> Boolean,
    private val haptics: () -> FetchHaptics,
    private val onHeld: () -> Unit,
    private val onOpen: () -> Unit,
    private val onLand: () -> Unit,
) : SwipeUpFollower {
    /** Where a finger on the bar began, and when, while it has the page. */
    private var liftedFrom: Offset? = null
    private var liftedAt = 0L

    override fun onStart(
        from: Offset,
        downMillis: Long,
    ): Boolean {
        if (!isEnabled() || !state.isIdle || !canLift(from)) return false
        liftedFrom = from
        liftedAt = downMillis
        return true
    }

    override fun onDrag(
        by: Offset,
        timeMillis: Long,
    ) {
        val from = liftedFrom ?: return
        val wasHeld = state.isHeld
        val target = state.target
        val armed = state.lift(by, from, timeMillis, liftedAt)
        if (!wasHeld && state.isHeld) onHeld()
        // The same for a target taken or let go of. Once, should the finger be there as it arms the switcher.
        if (armed || (wasHeld && state.isHeld && state.target != target)) haptics().pillSnap()
    }

    /** The finger rests over a target it was too fast for, and has it now. */
    fun rest() {
        state.rest()
        if (state.target != null) haptics().pillSnap()
    }

    override fun onEnd(
        released: Boolean,
        timeMillis: Long,
    ) {
        if (liftedFrom == null) return
        liftedFrom = null
        val opens = state.onPullEnd(released && isEnabled(), timeMillis)
        if (opens) {
            onOpen()
        } else if (state.phase == SwitcherPull.Phase.Landing) {
            onLand()
        }
    }
}

/**
 * Takes the page of [session], and the one [beside] it in split view, into the tab switcher through [state], by a swipe up on the bar. [onStart] comes before
 * anything of the switcher is composed, [onOpen] as the finger lets go of a page that opens it, and [onLand] as it
 * lets go of one over its target. While not
 * [enabled] no page can be taken, and one under way goes back. It also ends with its page, also one giving way to or
 * taking over from a [blank][isBlank] one, its [layout] (a fold) and as the app is left, at once: there is no page as
 * it was to go back to.
 *
 * With reduced motion a swipe up is left to the bar, as nothing would follow it. So is one from the strip at the
 * bottom of the screen that is Android's own: its gesture would take the page away again.
 */
@Composable
internal fun rememberPullToTabs(
    state: SwitcherPull,
    session: EngineSession?,
    layout: Any?,
    isBlank: Boolean,
    enabled: Boolean,
    onStart: () -> Unit,
    onOpen: () -> Unit,
    beside: EngineSession? = null,
    onLand: () -> Unit = {},
): PullToTabs {
    val haptics by rememberUpdatedState(FetchTheme.haptics)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnOpen by rememberUpdatedState(onOpen)
    val currentOnLand by rememberUpdatedState(onLand)
    val reducedMotion by rememberUpdatedState(FetchTheme.motion.reducedMotion)
    val density by rememberUpdatedState(LocalDensity.current)
    val window = LocalWindowInfo.current
    val edges = WindowInsets.mandatorySystemGestures
    val pull =
        remember(state, window, edges) {
            PullToTabs(
                state = state,
                isEnabled = { currentEnabled },
                canLift = { from ->
                    !reducedMotion && from.y < window.containerSize.height - edges.getBottom(density)
                },
                haptics = { haptics },
                onHeld = { currentOnStart() },
                onOpen = { currentOnOpen() },
                onLand = { currentOnLand() },
            )
        }
    LaunchedEffect(pull) {
        // A finger that stops makes no more moves to say so.
        snapshotFlow { state.passedAt }.collectLatest { passed ->
            if (passed == null) return@collectLatest
            delay(SwitcherPull.RESTED_MILLIS)
            pull.rest()
        }
    }
    LaunchedEffect(state, enabled) { if (!enabled && state.isHeld) state.callOff() }
    LaunchedEffect(state, session, beside, isBlank, layout) { if (state.isHeld) state.callOff(atOnce = true) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { if (state.isHeld) state.callOff(atOnce = true) }
    return pull
}

/**
 * Back lets go of a page that a finger has, rather than leaving it. On its own, so that the screen is not composed
 * again as the finger takes it.
 */
@Composable
internal fun PullBackHandler(state: SwitcherPull) {
    val preview = rememberBackPreview()
    BackStepHandler(BackStep(preview) { state.callOff() }.takeIf { state.isHeld })
}
