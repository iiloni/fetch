package org.iloni.fetch.media

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.util.Rational
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.PageVideo

/**
 * How the activity should go to picture-in-picture (spec: Media): on its own when the user
 * leaves during fullscreen playback ([autoEnter]), in the video's shape.
 */
data class PictureInPictureSpec(
    val autoEnter: Boolean = false,
    val aspectWidth: Int = DEFAULT_ASPECT_WIDTH,
    val aspectHeight: Int = DEFAULT_ASPECT_HEIGHT,
) {
    companion object {
        const val DEFAULT_ASPECT_WIDTH = 16
        const val DEFAULT_ASPECT_HEIGHT = 9
    }
}

/**
 * The picture-in-picture spec for the page on screen: only a fullscreen page playing media
 * enters it, since a whole browser page shrunk to a thumbnail helps nobody. The shape is the
 * video's when known, 16:9 otherwise, clamped to what Android accepts.
 */
fun pictureInPictureSpec(page: EngineSessionState?): PictureInPictureSpec {
    val media = page?.media ?: return PictureInPictureSpec()
    val fullscreen = page.isFullScreen || media.isFullscreen
    val (width, height) = clampedAspectRatio(media.videoWidth, media.videoHeight)
    return PictureInPictureSpec(
        autoEnter = fullscreen && media.isPlaying,
        aspectWidth = width,
        aspectHeight = height,
    )
}

/**
 * [width]:[height] within Android's picture-in-picture limits (from 1:2.39 to 2.39:1), or
 * 16:9 when either is unknown. A ratio past a limit becomes the limit itself.
 */
fun clampedAspectRatio(
    width: Int,
    height: Int,
): Pair<Int, Int> {
    if (width <= 0 || height <= 0) {
        return PictureInPictureSpec.DEFAULT_ASPECT_WIDTH to PictureInPictureSpec.DEFAULT_ASPECT_HEIGHT
    }
    val ratio = width.toDouble() / height
    return when {
        ratio > MAX_RATIO -> MAX_RATIO_WIDTH to MAX_RATIO_HEIGHT
        ratio < 1 / MAX_RATIO -> MAX_RATIO_HEIGHT to MAX_RATIO_WIDTH
        else -> width to height
    }
}

/** Shrinks the activity to picture-in-picture at the user's word, in the shape of [video]; it may have no sound, and be paused. */
fun Activity.enterPictureInPicture(video: PageVideo) {
    val (width, height) = clampedAspectRatio(video.width, video.height)
    try {
        enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(width, height)).build())
    } catch (e: IllegalStateException) {
        Log.w(LOG_TAG, "Picture-in-picture is not available", e)
    }
}

/** Whether the device has picture-in-picture at all. */
val Context.hasPictureInPicture: Boolean
    get() = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

/** Applies [spec] to the activity, where the device supports picture-in-picture at all. */
fun Activity.applyPictureInPicture(spec: PictureInPictureSpec) {
    if (!hasPictureInPicture) return
    val params =
        PictureInPictureParams
            .Builder()
            .setAspectRatio(Rational(spec.aspectWidth, spec.aspectHeight))
            .setAutoEnterEnabled(spec.autoEnter)
            .build()
    try {
        setPictureInPictureParams(params)
    } catch (e: IllegalArgumentException) {
        Log.w(LOG_TAG, "Picture-in-picture refused its parameters", e)
    } catch (e: IllegalStateException) {
        Log.w(LOG_TAG, "Picture-in-picture is not available", e)
    }
}

// Android's limit is 2.39:1 inclusive; 239:100 is that limit in whole numbers.
private const val MAX_RATIO = 2.39
private const val MAX_RATIO_WIDTH = 239
private const val MAX_RATIO_HEIGHT = 100
private const val LOG_TAG = "FetchMedia"
