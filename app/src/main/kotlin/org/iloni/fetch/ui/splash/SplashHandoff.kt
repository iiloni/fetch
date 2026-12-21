package org.iloni.fetch.ui.splash

import androidx.compose.animation.core.animate
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme

/** The splash as it leaves: a layer over the window that Fetch now moves and removes. */
internal interface SplashLayer {
    /** Where the splash shows the icon, in the window; null when it shows none. */
    val iconBounds: Rect?

    /** The paper behind the icon. */
    fun fadeBackground(alpha: Float)

    /** Draws the icon over [bounds] (in the window) instead. */
    fun placeIcon(
        bounds: Rect,
        alpha: Float,
    )

    /** The splash as a whole. */
    fun fade(alpha: Float)

    fun remove()
}

/**
 * Hands a cold start's splash over to the first screen. Over the new tab page its icon flies to
 * the wordmark's icon and becomes it, while the rest of the page and the bar come in behind.
 * Over anything else (a page, Settings) and with reduced motion, the splash fades.
 *
 * The two icons are drawn differently (the launcher masks the splash's, and the wordmark's is
 * the brand's own tile), so both make the same flight, one fading into the other on the way.
 */
@Stable
class SplashHandoff {
    /**
     * Whether what the splash uncovers is settled: the saved tabs are back, and the page's
     * cover, if it has one, has its picture. The splash is held for it, so nothing is seen to
     * change just after it goes.
     */
    internal var screenReady = false

    internal var layer: SplashLayer? by mutableStateOf(null)
        private set

    /** Where the wordmark's icon rests, in the window, while the new tab page shows it. */
    internal var wordmarkBounds: Rect? = null

    /** Where the flight started; null while nothing flies. */
    private var from: Rect? by mutableStateOf(null)
    private var progress by mutableFloatStateOf(1f)

    /** The system gave the splash up as [layer]; it stays over the window until [run] ends. */
    internal fun begin(layer: SplashLayer) {
        this.layer?.remove()
        this.layer = layer
    }

    /** Plays the exit and removes the splash, also when cancelled. [toWordmark] allows the flight. */
    internal suspend fun run(
        motion: FetchMotion,
        toWordmark: Boolean,
    ) {
        val splash = layer ?: return
        try {
            val start = splash.iconBounds
            val rest = wordmarkBounds
            if (toWordmark && !motion.reducedMotion && start != null && rest != null) {
                progress = 0f
                from = start
                animate(0f, 1f, animationSpec = motion.emphasized()) { value, _ ->
                    progress = value
                    splash.fadeBackground(1f - ramp(value, 0f, PAPER_GONE))
                    splash.placeIcon(
                        // Followed as it is now: insets may still move the page under the splash.
                        bounds = lerp(start, wordmarkBounds ?: rest, value),
                        alpha = 1f - ramp(value, WORDMARK_SOLID, SPLASH_ICON_GONE),
                    )
                }
            } else {
                animate(1f, 0f, animationSpec = motion.quick()) { value, _ -> splash.fade(value.coerceIn(0f, 1f)) }
            }
        } finally {
            from = null
            progress = 1f
            splash.remove()
            if (layer === splash) layer = null
        }
    }

    /** The wordmark icon's place in the flight, or at rest. */
    internal fun wordmarkFlight(): IconFlight {
        val start = from ?: return IconFlight.Rest
        val rest = wordmarkBounds ?: return IconFlight.Rest
        return IconFlight.between(rest, lerp(start, rest, progress), alpha = ramp(progress, 0f, WORDMARK_SOLID))
    }

    /**
     * How round the wordmark's icon is cut in the flight, as a share of its width, or null when
     * it is whole. The launcher's mask is a circle at its roundest: starting there keeps the
     * tile's corners from showing behind the splash's icon.
     */
    internal fun wordmarkCorner(): Float? = if (from == null) null else lerp(CIRCLE, TILE_CORNER, progress)

    /** The lettering waits for the icon to clear it. */
    internal fun letteringAlpha(): Float = if (from == null) 1f else ramp(progress, ICON_CLEAR, 1f)

    private companion object {
        // Shares of the flight. The wordmark's icon is solid before the splash's lets go of it,
        // so the paper never shows through the pair.
        const val WORDMARK_SOLID = 0.45f
        const val SPLASH_ICON_GONE = 0.9f
        const val PAPER_GONE = 0.7f
        const val ICON_CLEAR = 0.85f

        const val CIRCLE = 0.5f

        /** The corner radius of `ic_brand`'s tile. */
        const val TILE_CORNER = 228f / 1024f
    }
}

/** How far a layer resting at one place is moved and scaled, about its center, to show at another. */
internal data class IconFlight(
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
    val alpha: Float,
) {
    companion object {
        val Rest = IconFlight(scale = 1f, translationX = 0f, translationY = 0f, alpha = 1f)

        fun between(
            rest: Rect,
            shown: Rect,
            alpha: Float,
        ): IconFlight =
            if (rest.width <= 0f) {
                Rest
            } else {
                IconFlight(
                    scale = shown.width / rest.width,
                    translationX = shown.center.x - rest.center.x,
                    translationY = shown.center.y - rest.center.y,
                    alpha = alpha,
                )
            }
    }
}

/** 0 until [start], 1 from [end], in between in proportion. */
private fun ramp(
    value: Float,
    start: Float,
    end: Float,
): Float = ((value - start) / (end - start)).coerceIn(0f, 1f)

/** Plays [handoff]'s exit once the system gives the splash up. */
@Composable
internal fun SplashExit(
    handoff: SplashHandoff,
    toWordmark: Boolean,
) {
    val motion = FetchTheme.motion
    val allowed by rememberUpdatedState(toWordmark)
    LaunchedEffect(handoff, handoff.layer) { handoff.run(motion, allowed) }
}

/** The wordmark's icon, where the splash's lands: it reports its place and makes the flight. */
internal fun Modifier.splashLanding(handoff: SplashHandoff?): Modifier {
    if (handoff == null) return this
    return onGloballyPositioned { handoff.wordmarkBounds = Rect(it.positionInWindow(), it.size.toSize()) }
        .graphicsLayer {
            val flight = handoff.wordmarkFlight()
            scaleX = flight.scale
            scaleY = flight.scale
            translationX = flight.translationX
            translationY = flight.translationY
            alpha = flight.alpha
            val corner = handoff.wordmarkCorner()
            clip = corner != null
            if (corner != null) shape = RoundedCornerShape(CornerSize(corner * size.width))
        }
}

/** The wordmark's lettering, which comes in once the icon has passed over it. */
internal fun Modifier.splashFollowing(handoff: SplashHandoff?): Modifier =
    if (handoff == null) this else graphicsLayer { alpha = handoff.letteringAlpha() }
