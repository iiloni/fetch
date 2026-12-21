package org.iloni.fetch.ui.splash

import android.view.Window
import android.view.WindowInsetsController
import android.window.SplashScreenView
import androidx.compose.ui.geometry.Rect
import kotlin.math.roundToInt

/** Android's own splash, copied into [window] for its exit. */
internal class AndroidSplashLayer(
    private val splash: SplashScreenView,
    private val window: Window,
) : SplashLayer {
    private val icon = splash.iconView
    private var removed = false

    // Its resting place, read before anything moves it.
    override val iconBounds: Rect? =
        icon?.takeIf { it.width > 0 && it.height > 0 }?.let { view ->
            val at = IntArray(2).also(view::getLocationInWindow)
            Rect(
                left = at[0].toFloat(),
                top = at[1].toFloat(),
                right = (at[0] + view.width).toFloat(),
                bottom = (at[1] + view.height).toFloat(),
            )
        }

    override fun fadeBackground(alpha: Float) {
        splash.background?.mutate()?.alpha = (alpha * OPAQUE).roundToInt()
    }

    override fun placeIcon(
        bounds: Rect,
        alpha: Float,
    ) {
        val rest = iconBounds ?: return
        val flight = IconFlight.between(rest, bounds, alpha)
        icon?.apply {
            scaleX = flight.scale
            scaleY = flight.scale
            translationX = flight.translationX
            translationY = flight.translationY
            this.alpha = flight.alpha
        }
    }

    override fun fade(alpha: Float) {
        splash.alpha = alpha
    }

    override fun remove() {
        if (removed) return
        removed = true
        // Some versions put the system bars back as they were when the splash came up, undoing
        // what the first screen has asked for since.
        val bars = window.insetsController
        val appearance = bars?.systemBarsAppearance
        splash.remove()
        if (appearance != null) bars.setSystemBarsAppearance(appearance, LIGHT_BARS)
    }

    private companion object {
        const val OPAQUE = 255
        const val LIGHT_BARS =
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    }
}
