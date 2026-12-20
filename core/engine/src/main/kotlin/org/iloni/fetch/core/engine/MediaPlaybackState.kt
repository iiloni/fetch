package org.iloni.fetch.core.engine

/**
 * What a session's media is doing, from the engine's media session (spec: Media): what the
 * system's controls show, and what picture-in-picture is sized from. [isActive] is false
 * when the page has no playing or paused media the user can control.
 *
 * The changes are pure, so the engine and test fakes move through the same states.
 */
data class MediaPlaybackState(
    val isActive: Boolean = false,
    val isPlaying: Boolean = false,
    /** The page's media metadata (Media Session API), or empty. */
    val title: String = "",
    val artist: String = "",
    val canPlay: Boolean = false,
    val canPause: Boolean = false,
    /** Known once the media went fullscreen and reported its tracks. */
    val hasVideo: Boolean = false,
    /** The video's size in pixels, or 0 while unknown. */
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    /** A media element, rather than the whole page, is fullscreen. */
    val isFullscreen: Boolean = false,
) {
    /** The page has media the user can control, not yet playing. */
    fun activated(): MediaPlaybackState = if (isActive) this else copy(isActive = true, canPlay = true, canPause = true)

    /** The page's media went away: nothing is left to control. */
    fun deactivated(): MediaPlaybackState = MediaPlaybackState()

    fun withMetadata(
        title: String?,
        artist: String?,
    ): MediaPlaybackState = copy(title = title.orEmpty().trim(), artist = artist.orEmpty().trim())

    /** Which controls the page supports; an engine that does not say keeps both. */
    fun withControls(
        canPlay: Boolean,
        canPause: Boolean,
    ): MediaPlaybackState = copy(canPlay = canPlay, canPause = canPause)

    fun playing(): MediaPlaybackState = activated().copy(isPlaying = true)

    fun paused(): MediaPlaybackState = copy(isPlaying = false)

    /** Stopped media stays controllable until the engine deactivates it. */
    fun stopped(): MediaPlaybackState = copy(isPlaying = false, isFullscreen = false)

    /**
     * A media element entered or left fullscreen. Entering reports the element's video size
     * when it is known; leaving keeps it, for picture-in-picture after a fold.
     */
    fun fullscreen(
        enabled: Boolean,
        hasVideo: Boolean = this.hasVideo,
        videoWidth: Int = this.videoWidth,
        videoHeight: Int = this.videoHeight,
    ): MediaPlaybackState =
        copy(
            isFullscreen = enabled,
            hasVideo = hasVideo,
            videoWidth = videoWidth.coerceAtLeast(0),
            videoHeight = videoHeight.coerceAtLeast(0),
        )
}
