package org.iloni.fetch.ui.browser

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import org.iloni.fetch.core.design.FetchHaptics
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.PagePull
import org.iloni.fetch.ui.tabs.SwitcherPull

/** Pulling the page into the tab switcher: takes the engine's pull, plays its haptic and opens the switcher. */
@Stable
internal class PullToTabs(
    val state: SwitcherPull,
    private val isEnabled: () -> Boolean,
    private val haptics: () -> FetchHaptics,
    private val onStart: () -> Unit,
    private val onOpen: () -> Unit,
    private val now: () -> Long,
) {
    /** When the page last scrolled, or was last swiped at so soon after that the swipe belongs to the scroll. */
    private var scrolledAt = Long.MIN_VALUE / 2
    private var wasResting = true

    /** When the finger was last heard of, by its own clock: handling it can take longer than it rests. */
    private var heardAt = 0L

    fun onScrolled() {
        scrolledAt = now()
    }

    /** The finger is at [pull]. True while the page is held, which then is not to scroll as well. */
    fun onPull(pull: PagePull): Boolean {
        if (!isEnabled()) state.callOff()
        val wasHeld = state.isHeld
        heardAt = pull.timeMillis
        if (!wasHeld) wasResting = pull.timeMillis - scrolledAt >= RESTING_MILLIS
        val armed = state.onPull(pull, resting = wasResting)
        if (!wasHeld && state.isHeld) onStart()
        if (armed) haptics().pillSnap()
        return state.isHeld
    }

    fun onPullEnd(released: Boolean) {
        if (state.isHeld && !wasResting) onScrolled()
        if (state.onPullEnd(released && isEnabled(), heardAt)) onOpen()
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
 * Pulls the page of [session] into the tab switcher through [state]. [onStart] comes before anything of the
 * switcher is composed, and [onOpen] as the finger lets go of a pull that opens it. While not [enabled]
 * nothing can be pulled, and a pull under way goes back. It also ends with its page, its [layout] (a fold)
 * and as the app is left, at once: there is no page as it was to go back to.
 */
@Composable
internal fun rememberPullToTabs(
    state: SwitcherPull,
    session: EngineSession?,
    layout: Any?,
    enabled: Boolean,
    onStart: () -> Unit,
    onOpen: () -> Unit,
    now: () -> Long = SystemClock::uptimeMillis,
): PullToTabs {
    val haptics by rememberUpdatedState(FetchTheme.haptics)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnOpen by rememberUpdatedState(onOpen)
    val pull =
        remember(state) {
            PullToTabs(
                state = state,
                isEnabled = { currentEnabled },
                haptics = { haptics },
                onStart = { currentOnStart() },
                onOpen = { currentOnOpen() },
                now = now,
            )
        }
    LaunchedEffect(state, enabled) { if (!enabled && state.isHeld) state.callOff() }
    LaunchedEffect(state, session, layout) { if (state.isHeld) state.callOff(atOnce = true) }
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
