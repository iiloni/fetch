package org.iloni.fetch.core.engine

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import org.iloni.fetch.core.engine.gecko.FetchGeckoView
import org.iloni.fetch.core.engine.gecko.GeckoEngineSession

/**
 * Shows [session]'s page. The session is attached when this enters the composition and
 * released when it leaves, never closed: the session belongs to whoever created it, so an
 * activity recreation, a fold or a backend switch never reloads the page.
 *
 * [onPull] and [onPullEnd] report a pull: the finger dragging the page down while it cannot
 * scroll up, then lifting (`released`) or being cancelled. What a pull does is up to the caller. A
 * pull [onPull] answers true to has the gesture to itself, and the page is told no more of it. With
 * [pullsUp], so is the finger dragging the page up while it cannot scroll down ([PagePull.down] is negative).
 *
 * [keyboard] is how many pixels of its own height the page has given up to the keyboard. The caller makes this as much
 * shorter, once as the keyboard comes and once as it goes rather than with every frame, since a page is laid out anew
 * each time. The page then keeps its layout and has the field being typed in above the keyboard.
 *
 * [covered] is how many pixels at the foot of this the keyboard is over instead, with this as tall as without it: for a page that
 * [fits the screen][EngineSession.fitsScreen], which then changes in one step. A new height of this gets to it later than the rest.
 *
 * A session without a native view (a test double) shows an empty box where its page is in sight, which can have the focus as a page does.
 */
@Composable
fun EngineSurface(
    session: EngineSession,
    modifier: Modifier = Modifier,
    backend: RenderBackend = RenderBackend.Default,
    onPull: (PagePull) -> Boolean = { false },
    onPullEnd: (released: Boolean) -> Unit = {},
    pullsUp: Boolean = false,
    keyboard: Int = 0,
    covered: Int = 0,
) {
    when (session) {
        is GeckoEngineSession -> {
            GeckoEngineSurface(session, backend, onPull, onPullEnd, pullsUp, keyboard, covered, modifier)
        }

        else -> {
            val inSight = with(LocalDensity.current) { Modifier.padding(bottom = covered.toDp()) }
            Box(modifier.then(inSight).testTag(ENGINE_SURFACE_TAG).focusable())
        }
    }
}

/** The test tag on [EngineSurface]'s root. */
const val ENGINE_SURFACE_TAG = "engine_surface"

@Composable
private fun GeckoEngineSurface(
    session: GeckoEngineSession,
    backend: RenderBackend,
    onPull: (PagePull) -> Boolean,
    onPullEnd: (Boolean) -> Unit,
    pullsUp: Boolean,
    keyboard: Int,
    covered: Int,
    modifier: Modifier = Modifier,
) {
    val currentOnPull by rememberUpdatedState(onPull)
    val currentOnPullEnd by rememberUpdatedState(onPullEnd)
    val listener =
        remember {
            object : FetchGeckoView.PullListener {
                override fun onPull(pull: PagePull): Boolean = currentOnPull(pull)

                override fun onPullEnd(released: Boolean) = currentOnPullEnd(released)
            }
        }
    // A new session gets a new view, so a view never shows two sessions' surfaces.
    key(session) {
        AndroidView(
            factory = { context ->
                FetchGeckoView(context).apply {
                    useBackend(backend)
                    pullListener = listener
                    isPageAtTop = { session.scroll.value.scrollY <= 0 }
                    onUserInput = session::onUserInput
                    onScrollInput = session::onScrollInput
                    onTouch = session::onTouch
                    onTap = session::onTap
                    onFrame = session::onSurfaceFrame
                    onSurfaceLost = { session.onSurfaceLost(this) }
                    session.attach(this)
                }
            },
            modifier = modifier.testTag(ENGINE_SURFACE_TAG),
            onRelease = { view ->
                view.pullListener = null
                view.onUserInput = null
                view.onScrollInput = null
                view.onTouch = null
                view.onTap = null
                view.onFrame = null
                view.onSurfaceLost = null
                session.detach(view)
            },
            update = { view ->
                view.pullsUp = pullsUp
                view.keyboardHeight = keyboard
                view.coveredHeight = covered
                if (view.useBackend(backend)) session.onSurfaceReplaced()
            },
        )
    }
}
