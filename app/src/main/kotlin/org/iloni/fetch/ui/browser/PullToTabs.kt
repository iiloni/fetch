package org.iloni.fetch.ui.browser

import android.os.SystemClock
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.PagePull
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.bar.SwipeUpFollower
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.tabs.SwitcherPull

/**
 * Taking the page into the tab switcher: hands on the engine's pull down the page, or a swipe up on the bar, plays its
 * haptic and opens the switcher. One finger at a time has the page.
 */
@Stable
internal class PullToTabs(
    val state: SwitcherPull,
    private val isEnabled: () -> Boolean,
    /** Whether the page can follow a swipe up that began at a place in the root. */
    private val canLift: (from: Offset) -> Boolean,
    private val haptics: () -> FetchHaptics,
    private val onHeld: () -> Unit,
    private val onOpen: () -> Unit,
    private val now: () -> Long,
) : SwipeUpFollower {
    /** When the page last scrolled, or was last swiped at so soon after that the swipe belongs to the scroll. */
    private var scrolledAt = Long.MIN_VALUE / 2
    private var wasResting = true

    /** When the finger was last heard of, by its own clock: handling it can take longer than it rests. */
    private var heardAt = 0L

    /** Where a finger on the bar began, and when, while it has the page. */
    private var liftedFrom: Offset? = null
    private var liftedAt = 0L

    fun onScrolled() {
        scrolledAt = now()
    }

    /** The finger is at [pull]. True while the page is held, which then is not to scroll as well. */
    fun onPull(pull: PagePull): Boolean {
        if (liftedFrom != null) return false
        if (!isEnabled()) state.callOff()
        val wasHeld = state.isHeld
        heardAt = pull.timeMillis
        if (!wasHeld) wasResting = pull.timeMillis - scrolledAt >= RESTING_MILLIS
        val armed = state.onPull(pull, resting = wasResting)
        if (!wasHeld && state.isHeld) onHeld()
        if (armed) haptics().pillSnap()
        return state.isHeld
    }

    fun onPullEnd(released: Boolean) {
        if (liftedFrom != null) return
        if (state.isHeld && !wasResting) onScrolled()
        if (state.onPullEnd(released && isEnabled(), heardAt)) onOpen()
    }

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
        val armed = state.lift(by, from, timeMillis, liftedAt)
        if (!wasHeld && state.isHeld) onHeld()
        if (armed) haptics().pillSnap()
    }

    override fun onEnd(
        released: Boolean,
        timeMillis: Long,
    ) {
        if (liftedFrom == null) return
        liftedFrom = null
        if (state.onPullEnd(released && isEnabled(), timeMillis)) onOpen()
    }

    private companion object {
        /**
         * How long the page must have been still for a flick to open the switcher. Swipes that scroll a
         * long page to its top follow each other sooner, and the last often finds it there already.
         */
        const val RESTING_MILLIS = 500L
    }
}

/**
 * Takes the page of [session] into the tab switcher through [state], pulled down or by a swipe up on the bar. [onStart] comes before anything of the
 * switcher is composed, and [onOpen] as the finger lets go of a pull that opens it. While not [enabled]
 * nothing can be pulled, and a pull under way goes back. It also ends with its page, also one giving way to or taking over from a [blank][isBlank] one, its [layout] (a fold)
 * and as the app is left, at once: there is no page as it was to go back to.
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
    now: () -> Long = SystemClock::uptimeMillis,
): PullToTabs {
    val haptics by rememberUpdatedState(FetchTheme.haptics)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnOpen by rememberUpdatedState(onOpen)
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
                now = now,
            )
        }
    LaunchedEffect(state, enabled) { if (!enabled && state.isHeld) state.callOff() }
    LaunchedEffect(state, session, isBlank, layout) { if (state.isHeld) state.callOff(atOnce = true) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { if (state.isHeld) state.callOff(atOnce = true) }
    LaunchedEffect(pull, session) {
        session
            ?.scroll
            ?.map { it.scrollY }
            ?.distinctUntilChanged()
            ?.drop(1)
            ?.collect { pull.onScrolled() }
    }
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
