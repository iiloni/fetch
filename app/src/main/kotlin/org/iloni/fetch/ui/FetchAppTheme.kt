package org.iloni.fetch.ui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.toArgb
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.design.FetchColors
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchColors

/** What the app is drawn in: the Theme setting, and whether its dark side is [pureBlack]. */
data class ThemeChoice(
    val mode: ThemeMode = ThemeMode.System,
    val pureBlack: Boolean = false,
)

/** Whether this mode draws dark, given whether the device is in dark mode now. */
internal fun ThemeMode.isDark(systemDark: Boolean): Boolean =
    when (this) {
        ThemeMode.System -> systemDark
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }

/** The window's background in a theme: the theme's own [FetchColors.background]. */
internal fun windowBackground(
    dark: Boolean,
    pureBlack: Boolean = false,
) = fetchColors(dark, pureBlack).background

/**
 * [FetchTheme] in the Theme setting's [mode] (spec: Settings), on true black while dark if
 * [pureBlack], with the system bars' icons to match. The activity handles color mode changes
 * itself, so [ThemeMode.System] follows the device's dark mode live, through the configuration.
 *
 * The bars are styled here, before [content], so a screen that styles the status bar's icons
 * for what it shows (the browser, over a page's own color) applies its choice after this one.
 */
@Composable
internal fun FetchAppTheme(
    mode: ThemeMode,
    pureBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = mode.isDark(isSystemInDarkTheme())
    val activity = LocalActivity.current as? ComponentActivity
    DisposableEffect(activity, dark) {
        // Transparent bars: on Android 10 and later the system keeps 3-button navigation
        // legible itself, so neither scrim is ever drawn (minSdk is 31).
        val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
        activity?.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        onDispose {}
    }
    DisposableEffect(activity, dark, pureBlack) {
        // The window shows wherever nothing is drawn yet (a resize, the keyboard's animation):
        // in the theme's background rather than the device's mode, which the manifest's follows.
        activity?.window?.setBackgroundDrawable(ColorDrawable(windowBackground(dark, pureBlack).toArgb()))
        onDispose {}
    }
    FetchTheme(darkTheme = dark, pureBlack = pureBlack, content = content)
}
