package org.iloni.fetch.core.design

import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback

val LocalFetchColors = staticCompositionLocalOf { LightFetchColors }
val LocalFetchTypography = staticCompositionLocalOf { FetchTypography.Default }
val LocalFetchShapes = staticCompositionLocalOf { FetchShapes() }
val LocalFetchSpacing = staticCompositionLocalOf { FetchSpacing() }
val LocalFetchMotion = staticCompositionLocalOf { FetchMotion() }
val LocalFetchHaptics = staticCompositionLocalOf<FetchHaptics?> { null }

/** Whether glass draws as an opaque surface instead of a translucent one. */
val LocalFetchReducedTransparency = staticCompositionLocalOf { false }

private val LocalFetchGlassStyles = staticCompositionLocalOf { FetchGlassStyles(LightFetchColors) }

/**
 * Fetch's theme. Fetch's own components read [FetchTheme]'s tokens directly; Material 3
 * components get a color scheme, typography and shapes derived from them, so they can be
 * used where they fit without bringing Material's look.
 *
 * [pureBlack] draws the dark theme on true black ([BlackFetchColors]); the light one ignores it.
 * [reducedMotion] defaults to the system's "Remove animations" setting; [reducedTransparency]
 * draws glass as an opaque surface. Glass's backdrop is provided separately, by the screen
 * that owns the page ([LocalFetchGlassState], [LocalFetchGlassBlurEnabled]).
 */
@Composable
fun FetchTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    reducedMotion: Boolean = systemReducedMotion(),
    reducedTransparency: Boolean = false,
    pureBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = fetchColors(darkTheme, pureBlack)
    val glassStyles = remember(colors) { FetchGlassStyles(colors) }
    val motion = remember(reducedMotion) { FetchMotion(reducedMotion = reducedMotion) }
    val hapticFeedback = LocalHapticFeedback.current
    val haptics = remember(hapticFeedback) { FetchHaptics(hapticFeedback) }
    val typography = LocalFetchTypography.current
    val shapes = LocalFetchShapes.current
    val spacing = LocalFetchSpacing.current
    CompositionLocalProvider(
        LocalFetchColors provides colors,
        LocalFetchTypography provides typography,
        LocalFetchShapes provides shapes,
        LocalFetchSpacing provides spacing,
        LocalFetchMotion provides motion,
        LocalFetchHaptics provides haptics,
        LocalFetchReducedTransparency provides reducedTransparency,
        LocalFetchGlassStyles provides glassStyles,
    ) {
        MaterialTheme(
            colorScheme = remember(colors) { colors.toColorScheme() },
            typography = remember(typography) { typography.toMaterialTypography() },
            shapes = remember(shapes) { shapes.toMaterialShapes() },
            content = content,
        )
    }
}

/**
 * [content] on [dark] or light glass whatever the theme is, for what lies under something that has a shade of its own, such
 * as the status bar's icons, which suit the page. Unlike the theme's, the other shade has no wash of the site.
 */
@Composable
fun FetchShade(
    dark: Boolean,
    content: @Composable () -> Unit,
) {
    val current = FetchTheme.colors
    val isOther = current.isDark != dark
    val colors = if (isOther) fetchColors(dark) else current
    CompositionLocalProvider(
        LocalFetchColors provides colors,
        LocalFetchGlassStyles provides
            if (isOther) remember(colors) { FetchGlassStyles(colors) } else LocalFetchGlassStyles.current,
        LocalFetchGlassWash provides if (isOther) null else LocalFetchGlassWash.current,
        content = content,
    )
}

object FetchTheme {
    val colors: FetchColors
        @Composable
        @ReadOnlyComposable
        get() = LocalFetchColors.current

    val typography: FetchTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalFetchTypography.current

    val shapes: FetchShapes
        @Composable
        @ReadOnlyComposable
        get() = LocalFetchShapes.current

    val spacing: FetchSpacing
        @Composable
        @ReadOnlyComposable
        get() = LocalFetchSpacing.current

    val motion: FetchMotion
        @Composable
        @ReadOnlyComposable
        get() = LocalFetchMotion.current

    /** Haptics bound to the current view; outside [FetchTheme], the platform's default feedback. */
    val haptics: FetchHaptics
        @Composable
        @ReadOnlyComposable
        get() = LocalFetchHaptics.current ?: FetchHaptics(LocalHapticFeedback.current)

    /** Glass resolved for this point in the tree: pass it to `fetchGlass` or `fetchGlassThick`. */
    val glass: FetchGlass
        @Composable
        @ReadOnlyComposable
        get() {
            val state = LocalFetchGlassState.current
            return FetchGlass(
                mode =
                    fetchGlassMode(
                        hasBackdrop = state != null,
                        blurEnabled = LocalFetchGlassBlurEnabled.current,
                        reducedTransparency = LocalFetchReducedTransparency.current,
                    ),
                state = state,
                colors = LocalFetchColors.current,
                styles = LocalFetchGlassStyles.current,
                wash = LocalFetchGlassWash.current,
            )
        }
}

/**
 * The system's "Remove animations" accessibility setting, which sets the animator duration
 * scale to zero. Compose already skips animations then; this also lets Fetch drop overshoot
 * from motion it still runs, such as gesture-driven settling. Observed, so toggling the
 * setting while Fetch is open takes effect at once.
 */
@Composable
fun systemReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    var reduced by remember(resolver) { mutableStateOf(resolver.animationsRemoved()) }
    DisposableEffect(resolver) {
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    reduced = resolver.animationsRemoved()
                }
            }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        reduced = resolver.animationsRemoved()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduced
}

private fun ContentResolver.animationsRemoved(): Boolean =
    Settings.Global.getFloat(this, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

private fun FetchColors.toColorScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        inversePrimary = if (isDark) FetchPalette.RoyalIrisMid else FetchPalette.IrisOnDark,
        primaryContainer = accentSubtle.compositeOver(surface),
        onPrimaryContainer = content,
        secondary = accent,
        onSecondary = onAccent,
        secondaryContainer = accentSubtle.compositeOver(surface),
        onSecondaryContainer = content,
        tertiary = privateAccent,
        onTertiary = onPrivateAccent,
        tertiaryContainer = privateSurface,
        onTertiaryContainer = content,
        background = background,
        onBackground = content,
        surface = surface,
        onSurface = content,
        surfaceVariant = secondary,
        onSurfaceVariant = contentMuted,
        surfaceContainerLowest = surface,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceElevated,
        surfaceContainerHighest = secondary,
        // Fetch shows elevation with shadows and glass, not Material's tonal tint.
        surfaceTint = Color.Transparent,
        error = destructive,
        onError = onDestructive,
        errorContainer = destructive.copy(alpha = 0.12f).compositeOver(surface),
        onErrorContainer = content,
        outline = border,
        outlineVariant = border,
    )
}
