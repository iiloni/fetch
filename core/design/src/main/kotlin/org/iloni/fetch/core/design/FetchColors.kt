package org.iloni.fetch.core.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Raw color tokens. The neutrals are the warm graphite of Catch, Throw and Bounce
 * (their OKLCH tokens converted to sRGB); the accent is the stable channel's Royal Iris
 * from `branding/stable/fetch-stable-tokens.json`. UI reads [FetchColors], not these.
 */
object FetchPalette {
    val RoyalIrisStart = Color(0xFF5B55E6)
    val RoyalIrisMid = Color(0xFF3E37BD)
    val RoyalIrisEnd = Color(0xFF241F7D)

    /** OKLCH(0.75 0.13 280): Royal Iris lifted for dark surfaces. */
    val IrisOnDark = Color(0xFF9EA4FF)

    val Cream = Color(0xFFFBF8F1)

    val PaperLight = Color(0xFFF6F3ED)
    val SurfaceLight = Color(0xFFFFFFFF)
    val SecondaryLight = Color(0xFFEBE7E1)
    val BorderLight = Color(0xFFDCD9D2)
    val InkLight = Color(0xFF241E17)
    val MutedInkLight = Color(0xFF665F58)

    val PaperDark = Color(0xFF1A1612)
    val SurfaceDark = Color(0xFF27221D)
    val ElevatedDark = Color(0xFF2C2721)
    val SecondaryDark = Color(0xFF322D27)
    val BorderDark = Color(0xFF3C3731)
    val InkDark = Color(0xFFF1EEE9)
    val MutedInkDark = Color(0xFFA7A49E)
}

/** Semantic colors. Every pair used for text clears 4.5:1 (see `FetchColorsTest`). */
@Immutable
data class FetchColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val secondary: Color,
    val border: Color,
    val content: Color,
    val contentMuted: Color,
    val accent: Color,
    val onAccent: Color,
    /** Tint laid over Haze's blur for the floating bar and sheets. */
    val glassTint: Color,
)

val LightFetchColors =
    FetchColors(
        isDark = false,
        background = FetchPalette.PaperLight,
        surface = FetchPalette.SurfaceLight,
        surfaceElevated = FetchPalette.SurfaceLight,
        secondary = FetchPalette.SecondaryLight,
        border = FetchPalette.BorderLight,
        content = FetchPalette.InkLight,
        contentMuted = FetchPalette.MutedInkLight,
        accent = FetchPalette.RoyalIrisMid,
        onAccent = FetchPalette.Cream,
        glassTint = FetchPalette.SurfaceLight.copy(alpha = 0.72f),
    )

val DarkFetchColors =
    FetchColors(
        isDark = true,
        background = FetchPalette.PaperDark,
        surface = FetchPalette.SurfaceDark,
        surfaceElevated = FetchPalette.ElevatedDark,
        secondary = FetchPalette.SecondaryDark,
        border = FetchPalette.BorderDark,
        content = FetchPalette.InkDark,
        contentMuted = FetchPalette.MutedInkDark,
        accent = FetchPalette.IrisOnDark,
        onAccent = FetchPalette.PaperDark,
        glassTint = FetchPalette.SurfaceDark.copy(alpha = 0.72f),
    )
