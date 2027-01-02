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
 * Picks the tab the media controls follow, the system's and the bar's alike. Media keeps playing in
 * a tab the user switched away from, so the controls stay with it until another tab's media starts
 * or it stops being active itself (the page left, the tab closed). What is still playing then comes
 * first, in whichever tab, and after that the tab on screen if it has media.
 *
 * Follows [activeSession], the tab on screen, and every tab seen there for as long as it has media. Methods run on [scope]'s thread, the main one.
 */
class MediaPlaybackTracker(
    private val scope: CoroutineScope,
    private val activeSession: StateFlow<EngineSession?>,
) {
    private val mutableTarget = MutableStateFlow<MediaTarget?>(null)

    /** The media the system's controls should show, or null for none. */
    val target: StateFlow<MediaTarget?> = mutableTarget.asStateFlow()

    private val watched = linkedMapOf<EngineSession, Job>()
    private var bound: EngineSession? = null

    /** The last tab that was [bound]: its page may be between two tracks, with no media for a moment. */
    private var lastBound: EngineSession? = null

    /** Told to pause by [pauseAll], and not yet heard to have done so. */
    private val silenced = mutableSetOf<EngineSession>()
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

    /**
     * Pauses whatever plays, as when another app takes the audio. Meanwhile none of it takes the
     * controls from another tab that has paused already, which would claim the audio back.
     */
    fun pauseAll() {
        val playing = watched.keys.filter { it.media.isPlaying }
        silenced += playing
        playing.forEach { it.pauseMedia() }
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
        if (!media.isPlaying) silenced -= session
        val holder = bound
        // Media that starts playing takes the controls from a tab that is only paused.
        val takesOver = holder == null || holder === session || (session.isHeard && !holder.media.isPlaying)
        when {
            media.isActive && takesOver -> bound = session
            !media.isActive && holder === session -> bound = null
        }
        // Pages can play over each other: silencing one leaves the controls with what is still heard.
        if (bound?.media?.isPlaying != true) watched.keys.lastOrNull { it.isHeard }?.let { bound = it }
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

    /** Stops watching tabs that are not on screen and have no media left, but for the last that had the controls. */
    private fun prune() {
        val active = activeSession.value
        bound?.let { lastBound = it }
        val gone = watched.keys.filter { it !== active && it !== lastBound && !it.media.isActive }
        for (session in gone) {
            watched.remove(session)?.cancel()
            silenced -= session
        }
    }

    private val EngineSession.media: MediaPlaybackState get() = state.value.media

    private val EngineSession.isHeard: Boolean get() = media.isPlaying && this !in silenced
}
