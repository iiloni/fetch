package org.iloni.fetch.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.MediaPlaybackState

/** The session whose media the system's controls follow, and what that media is doing. */
data class MediaTarget(
    val session: EngineSession,
    val media: MediaPlaybackState,
)

/**
 * Picks the tab the system's media controls follow. Media keeps playing in a tab the user
 * switched away from, so the controls stay with it until another tab's media becomes active
 * or it stops being active itself (the page left, the tab closed); then the tab on screen
 * takes over if it has media.
 *
 * Follows [activeSession], the tab on screen. Methods run on [scope]'s thread, the main one.
 */
class MediaPlaybackTracker(
    private val scope: CoroutineScope,
    private val activeSession: StateFlow<EngineSession?>,
) {
    private val mutableTarget = MutableStateFlow<MediaTarget?>(null)

    /** The media the system's controls should show, or null for none. */
    val target: StateFlow<MediaTarget?> = mutableTarget.asStateFlow()

    private val watched = mutableMapOf<EngineSession, Job>()
    private var bound: EngineSession? = null
    private var started = false

    /** Starts following the tabs; calling it again does nothing. */
    fun start() {
        if (started) return
        started = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            activeSession.collect { active ->
                active?.let(::watch)
                prune()
                choose()
            }
        }
    }

    private fun watch(session: EngineSession) {
        if (session in watched) return
        watched[session] =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.state
                    .map { it.media }
                    .distinctUntilChanged()
                    .collect { media -> onMedia(session, media) }
            }
    }

    private fun onMedia(
        session: EngineSession,
        media: MediaPlaybackState,
    ) {
        when {
            // Media that starts playing takes the controls from a tab that is only paused.
            media.isActive && (bound == null || bound === session || media.isPlaying && !bound!!.media.isPlaying) -> {
                bound = session
            }

            !media.isActive && bound === session -> {
                bound = null
            }
        }
        prune()
        choose()
    }

    private fun choose() {
        val active = activeSession.value
        val session =
            bound?.takeIf { it.media.isActive }
                ?: active?.takeIf { it.media.isActive }?.also { bound = it }
        mutableTarget.value = session?.let { MediaTarget(it, it.media) }
    }

    /** Stops watching tabs that are neither on screen nor holding the controls. */
    private fun prune() {
        val keep = setOfNotNull(activeSession.value, bound)
        val gone = watched.keys - keep
        for (session in gone) watched.remove(session)?.cancel()
    }

    private val EngineSession.media: MediaPlaybackState get() = state.value.media
}
