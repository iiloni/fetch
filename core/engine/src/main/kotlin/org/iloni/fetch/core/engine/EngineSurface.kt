package org.iloni.fetch.core.engine

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import org.iloni.fetch.core.engine.gecko.FetchGeckoView
import org.iloni.fetch.core.engine.gecko.GeckoEngineSession

/**
 * Shows [session]'s page. The session is attached when this enters the composition and
 * released when it leaves, never closed: the session belongs to whoever created it, so an
 * activity recreation, a fold or a backend switch never reloads the page.
 *
 * [onPull] and [onPullEnd] report a pull-to-refresh gesture: the finger dragging down
 * (distance in pixels) while the page cannot scroll up, then lifting (`released`) or being
 * cancelled. What a pull does is up to the caller.
 *
 * A session without a native view (a test double) shows an empty box.
 */
@Composable
fun EngineSurface(
    session: EngineSession,
    modifier: Modifier = Modifier,
    backend: RenderBackend = RenderBackend.Default,
    onPull: (distancePx: Float) -> Unit = {},
    onPullEnd: (released: Boolean) -> Unit = {},
) {
    when (session) {
        is GeckoEngineSession -> GeckoEngineSurface(session, backend, onPull, onPullEnd, modifier)
        else -> Box(modifier.testTag(ENGINE_SURFACE_TAG))
    }
}

/** The test tag on [EngineSurface]'s root. */
const val ENGINE_SURFACE_TAG = "engine_surface"

@Composable
private fun GeckoEngineSurface(
    session: GeckoEngineSession,
    backend: RenderBackend,
    onPull: (Float) -> Unit,
    onPullEnd: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnPull by rememberUpdatedState(onPull)
    val currentOnPullEnd by rememberUpdatedState(onPullEnd)
    val listener =
        remember {
            object : FetchGeckoView.PullListener {
                override fun onPull(distancePx: Float) = currentOnPull(distancePx)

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
                    onTouch = session::onTouch
                    onFrame = session::onSurfaceFrame
                    onSurfaceLost = { session.onSurfaceLost(this) }
                    session.attach(this)
                }
            },
            modifier = modifier.testTag(ENGINE_SURFACE_TAG),
            onRelease = { view ->
                view.pullListener = null
                view.onUserInput = null
                view.onTouch = null
                view.onFrame = null
                view.onSurfaceLost = null
                session.detach(view)
            },
            update = { view -> if (view.useBackend(backend)) session.onSurfaceReplaced() },
        )
    }
}
