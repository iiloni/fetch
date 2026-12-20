package org.iloni.fetch.core.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

val LocalFetchColors = staticCompositionLocalOf { LightFetchColors }
val LocalFetchMotion = staticCompositionLocalOf { FetchMotion() }

/**
 * Fetch's theme. Material 3 components get a color scheme derived from [FetchColors];
 * Fetch's own components read [FetchTheme.colors] and [FetchTheme.motion] directly.
 * Typography uses the platform font until Figtree and Bricolage Grotesque are bundled
 * (ADR 0002).
 */
@Composable
fun FetchTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkFetchColors else LightFetchColors
    CompositionLocalProvider(
        LocalFetchColors provides colors,
        LocalFetchMotion provides FetchMotion(),
    ) {
        MaterialTheme(colorScheme = colors.toColorScheme(), content = content)
    }
}

object FetchTheme {
    val colors: FetchColors
        @Composable
        @ReadOnlyComposable
        get() = LocalFetchColors.current

    val motion: FetchMotion
        @Composable
        @ReadOnlyComposable
        get() = LocalFetchMotion.current
}

private fun FetchColors.toColorScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        secondary = accent,
        onSecondary = onAccent,
        background = background,
        onBackground = content,
        surface = surface,
        onSurface = content,
        surfaceVariant = secondary,
        onSurfaceVariant = contentMuted,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceElevated,
        outline = border,
        outlineVariant = border,
    )
}
