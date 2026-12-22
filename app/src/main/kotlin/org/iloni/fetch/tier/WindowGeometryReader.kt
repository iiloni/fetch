package org.iloni.fetch.tier

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import androidx.window.layout.WindowMetricsCalculator

/**
 * The current window's geometry: its size from `WindowMetrics`, read again on every
 * configuration change (the activity handles size changes itself, ADR 0003), and the folds
 * Jetpack WindowManager reports for it as the device opens and closes.
 */
@Composable
fun rememberWindowGeometry(): WindowGeometry {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val configuration = LocalConfiguration.current
    val metrics =
        remember(activity, configuration) {
            activity?.let { WindowMetricsCalculator.getOrCreate().computeCurrentWindowMetrics(it) }
        }
    val folds by produceState(emptyList(), activity) {
        if (activity != null) {
            WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect { value = it.folds() }
        }
    }
    val widthDp = metrics?.widthDp ?: configuration.screenWidthDp.toFloat()
    val heightDp = metrics?.heightDp ?: configuration.screenHeightDp.toFloat()
    return remember(widthDp, heightDp, folds) { WindowGeometry(widthDp, heightDp, folds) }
}

/** Whether folding this device changes its tier ([LayoutTierPolicy.foldsBetweenTiers]), for a [window] on it. */
@Composable
fun rememberFoldsBetweenTiers(window: WindowGeometry): Boolean {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val hasHinge =
        remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE) }
    return remember(activity, window, hasHinge) {
        // The whole screen, as a split-screen window is no measure of the device.
        val screen = activity?.let { WindowMetricsCalculator.getOrCreate().computeMaximumWindowMetrics(it) }
        LayoutTierPolicy.foldsBetweenTiers(
            screen?.let { WindowGeometry(it.widthDp, it.heightDp, window.folds) } ?: window,
            hasHinge,
        )
    }
}

private fun WindowLayoutInfo.folds(): List<Fold> =
    displayFeatures.filterIsInstance<FoldingFeature>().map { feature ->
        Fold(
            orientation =
                if (feature.orientation == FoldingFeature.Orientation.VERTICAL) {
                    FoldOrientation.Vertical
                } else {
                    FoldOrientation.Horizontal
                },
            state = if (feature.state == FoldingFeature.State.HALF_OPENED) FoldState.HalfOpened else FoldState.Flat,
            isSeparating = feature.isSeparating,
        )
    }

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
