package org.iloni.fetch.core.engine

/**
 * The video that has the whole screen, as its page tells of it ([EngineSession.video]): what Fetch's own controls over
 * it show. Times are in milliseconds.
 */
data class PageVideo(
    /** Where it was at [toldAt], on the clock of `SystemClock.elapsedRealtime`; [positionAt] goes on from there. */
    val position: Long = 0,
    /** Null while unknown, and for a stream without an end. */
    val duration: Long? = null,
    val isLive: Boolean = false,
    /** What can be gone to, which is empty where the site lets nothing be. */
    val seekable: LongRange = LongRange.EMPTY,
    val speed: Float = 1f,
    /** Not paused. It may still be [isWaiting]. */
    val isPlaying: Boolean = false,
    /** For more of it to arrive. */
    val isWaiting: Boolean = false,
    /** In pixels, or 0 while unknown. */
    val width: Int = 0,
    val height: Int = 0,
    val toldAt: Long = 0,
) {
    val canSeek: Boolean get() = seekable.last - seekable.first >= MIN_SEEKABLE_MS

    fun positionAt(now: Long): Long {
        if (!isPlaying || isWaiting) return position
        val reached = position + ((now - toldAt).coerceAtLeast(0) * speed).toLong()
        return if (duration == null) reached else reached.coerceAtMost(maxOf(duration, position))
    }

    private companion object {
        const val MIN_SEEKABLE_MS = 1_000L
    }
}

/** What the user asks of the [PageVideo]. Nothing comes of one that its page does not allow. */
sealed interface VideoCommand {
    data object Play : VideoCommand

    data object Pause : VideoCommand

    /** Goes [to] a place in it. */
    data class Seek(
        val to: Long,
    ) : VideoCommand

    /** Goes forward, or back below 0, from wherever it is by then. */
    data class Skip(
        val by: Long,
    ) : VideoCommand

    /** Plays it at [speed], and whatever takes its place until fullscreen ends. */
    data class SetSpeed(
        val speed: Float,
    ) : VideoCommand

    /** Takes all but the video out of sight, the site's own controls with it, for as long as Fetch's are over it. */
    data class Cover(
        val covered: Boolean,
    ) : VideoCommand
}
