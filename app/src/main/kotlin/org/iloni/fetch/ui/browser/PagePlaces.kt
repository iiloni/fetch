package org.iloni.fetch.ui.browser

import android.app.Activity
import android.graphics.Insets
import android.view.WindowInsets.Type
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.flow.filterNotNull
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.design.FetchSpacing
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.PagePlace
import org.iloni.fetch.tier.LayoutTierPolicy
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.bar.barForm
import org.iloni.fetch.ui.bar.barHeight
import org.iloni.fetch.ui.bar.isRoomForTwoRows
import org.iloni.fetch.ui.split.SplitView
import kotlin.math.roundToInt

/**
 * How much of a page's foot the full bar can take, in pixels, above a [navigationBar] this high: with the Back / Forward
 * pill over it, if [navigationFloats].
 */
internal fun Density.barOverPage(
    spacing: FetchSpacing,
    navigationBar: Int,
    barHeight: Dp,
    navigationFloats: Boolean,
): Int {
    val pill = if (navigationFloats) (spacing.touchTarget + spacing.pillMargin).roundToPx() else 0
    return navigationBar + (barHeight + spacing.pillMargin * 2).roundToPx() + pill
}

/**
 * Where a page alone on the screen will be, before there is a screen: a link that starts Fetch opens its page at once. By
 * Android's word for the window, and with the bar as it is until the user changes it, as the settings are still to be read.
 */
internal fun Activity.pagePlaceAtStart(): PagePlace {
    val metrics = windowManager.currentWindowMetrics
    val insets = metrics.windowInsets
    val bars = insets.getInsetsIgnoringVisibility(Type.systemBars())
    val sides = Insets.max(bars, insets.getInsets(Type.displayCutout()))
    val bounds = metrics.bounds
    return with(Density(this)) {
        val window = WindowGeometry(bounds.width() / density, bounds.height() / density)
        val settings = BrowserSettings()
        val form = settings.barForm(LayoutTierPolicy.tier(window), window.isRoomForTwoRows)
        val buttons = settings.barButtons(form)
        val spacing = FetchSpacing()
        PagePlace(
            width = bounds.width() - sides.left - sides.right,
            height = bounds.height() - bars.top,
            toolbar =
                barOverPage(
                    spacing,
                    insets.getInsetsIgnoringVisibility(Type.navigationBars()).bottom,
                    spacing.barHeight(form),
                    navigationFloats = NAVIGATION.any { it !in buttons },
                ),
        )
    }
}

/** Tells [onPlace] where a page alone in [view] will be, now and with every change, while this [isKnown]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FollowPagePlace(
    view: SplitView,
    barHeight: Dp,
    navigationFloats: Boolean,
    isKnown: Boolean,
    onPlace: (PagePlace) -> Unit,
) {
    if (!isKnown) return
    val density = LocalDensity.current
    val spacing = FetchTheme.spacing
    val navigationBar = WindowInsets.navigationBarsIgnoringVisibility
    val currentOnPlace by rememberUpdatedState(onPlace)
    LaunchedEffect(view, density, spacing, navigationBar, barHeight, navigationFloats) {
        snapshotFlow {
            view.area.takeIf { it.width > 0f && it.height > 0f }?.run {
                PagePlace(
                    width = (width - insetLeft - insetRight).roundToInt(),
                    height = (height - insetTop).roundToInt(),
                    toolbar =
                        density.barOverPage(spacing, navigationBar.getBottom(density), barHeight, navigationFloats),
                )
            }
        }.filterNotNull().collect { currentOnPlace(it) }
    }
}
