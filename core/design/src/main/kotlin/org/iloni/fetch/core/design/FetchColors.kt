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

    /** OKLCH(0.83 0.09 287): a paler iris for private mode on dark surfaces. */
    val PaleIrisOnDark = Color(0xFFC4C1FF)

    val Cream = Color(0xFFFBF8F1)

    val PaperLight = Color(0xFFF6F3ED)
    val SurfaceLight = Color(0xFFFFFFFF)
    val SecondaryLight = Color(0xFFEBE7E1)
    val BorderLight = Color(0xFFDCD9D2)
    val InkLight = Color(0xFF241E17)
    val MutedInkLight = Color(0xFF665F58)

    /** A wash that shades white glass, and hardly darkens the glass over a black page, where text has no contrast to spare. */
    val StoneLight = Color(0xFFDAD7D1)

    /** Warm paper pulled toward the iris hue: private mode's background on light. */
    val IrisPaperLight = Color(0xFFECEAF5)

    val PaperDark = Color(0xFF1A1612)
    val SurfaceDark = Color(0xFF27221D)
    val ElevatedDark = Color(0xFF2C2721)
    val SecondaryDark = Color(0xFF322D27)
    val BorderDark = Color(0xFF3C3731)
    val InkDark = Color(0xFFF1EEE9)
    val MutedInkDark = Color(0xFFA7A49E)

    /** Graphite pulled toward the iris hue: private mode's background on dark. */
    val IrisGraphiteDark = Color(0xFF221E2E)

    /**
     * The pure black dark theme. The background is true black, so an OLED screen turns it off;
     * what rises from it keeps the graphite's warmth, only darker.
     */
    val PaperBlack = Color(0xFF000000)
    val SurfaceBlack = Color(0xFF14110E)
    val ElevatedBlack = Color(0xFF1A1713)
    val SecondaryBlack = Color(0xFF211D19)
    val BorderBlack = Color(0xFF2F2A25)

    /** Near black with the iris cast: private mode's background in the pure black theme. */
    val IrisBlack = Color(0xFF0D0A16)

    /** Warm red for destructive actions on light surfaces. */
    val EmberLight = Color(0xFFB42318)

    /** The same red lifted for dark surfaces. */
    val EmberDark = Color(0xFFFFA094)

    /** Tab groups on light surfaces: OKLCH lightness 0.45, one hue each, all dark enough for cream lettering. */
    val GroupBlueLight = Color(0xFF035798)
    val GroupTealLight = Color(0xFF036262)
    val GroupGreenLight = Color(0xFF1E6626)
    val GroupAmberLight = Color(0xFF774A03)
    val GroupRoseLight = Color(0xFF94234A)
    val GroupSlateLight = Color(0xFF5A544E)

    /** The same hues at OKLCH lightness 0.8 for dark surfaces, under graphite lettering. */
    val GroupBlueDark = Color(0xFF8CC3FC)
    val GroupTealDark = Color(0xFF65D2D2)
    val GroupGreenDark = Color(0xFF8BD28D)
    val GroupAmberDark = Color(0xFFEFB062)
    val GroupRoseDark = Color(0xFFFA9FB4)
    val GroupSlateDark = Color(0xFFC3BDB6)

    /** Warm graphite shadow (OKLCH 0.3 0.025 70) for light glass. */
    val ShadowLight = Color(0xFF362C20)

    /** Near-black shadow (OKLCH 0.08 0.01 70) for dark glass. */
    val ShadowDark = Color(0xFF030101)
}

/**
 * The colors tab groups are told apart by, none of them the accent, which marks the active tab. Each
 * fills a group's label under [onGroup] lettering, straight on glass and surfaces, and washes what holds
 * the group together ([tint]).
 */
@Immutable
data class FetchGroupColors(
    val blue: Color,
    val teal: Color,
    val green: Color,
    val amber: Color,
    val rose: Color,
    val slate: Color,
    val onGroup: Color,
) {
    val fills: List<Color> get() = listOf(blue, teal, green, amber, rose, slate)

    /** One of the [fills] as a wash behind a whole group, thin enough for [FetchColors.content] on top. */
    fun tint(fill: Color): Color = fill.copy(alpha = TINT)

    private companion object {
        const val TINT = 0.14f
    }
}

/**
 * Semantic colors. Every pair used for text clears 4.5:1, and primary [content] 7:1, on
 * the surfaces it is drawn on (`FetchColorsTest` holds the full list).
 *
 * Glass comes in three fills. [glassTint] is the thin glass of the floating pill and the tab
 * strip, drawn over a live blur: [content] on it stays legible over any page, and muted or
 * accent text only over Fetch's own background (the new tab page). [glassThickTint] is for
 * menus, popovers and sheets that hold muted or accent text over busy content.
 * [glassFallbackTint] replaces both when there is no live blur (the engine renders to a
 * `SurfaceView`), so every text role stays legible over any page without relying on the blur
 * (ADR 0002).
 */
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
    /** The selected pill segment or the active tab: [accent] washed over the surface below. */
    val accentSubtle: Color,
    val destructive: Color,
    val onDestructive: Color,
    /** Thin glass over a live blur: the floating pill and the tab strip. */
    val glassTint: Color,
    /** Thick glass over a live blur: menus, popovers and sheets. */
    val glassThickTint: Color,
    /** Either glass when nothing is blurred behind it: crisp and nearly opaque. */
    val glassFallbackTint: Color,
    /** The hairline around glass. */
    val glassBorder: Color,
    /** The 1 dp specular line along glass's top inside edge. */
    val glassHighlight: Color,
    /**
     * A field sunk into either glass, told apart by this fill alone, with no line around it. Darker than the glass,
     * which leaves an accent on it its contrast; on pure black, which cannot go darker, a little lighter.
     */
    val glassField: Color,
    /**
     * The one ground under a whole group of rows on thick glass, which leaves the glass to be seen through it. Thinner than
     * [glassField], as muted, accent and red text stands on it, and for the same reason darker than the glass but on pure black.
     */
    val glassGroup: Color,
    /** Over what is being pressed on thick glass or in a [glassGroup], under its text and icon. */
    val glassPress: Color,
    /** Over a pressed button that is filled with [accent], on which [glassPress] would not show. */
    val accentPress: Color,
    /** The soft drop shadow that lifts glass off the page. */
    val glassShadow: Color,
    /** Dims the page under a window that floats over it, which stays recognizable. */
    val scrim: Color,
    /** Private tabs' background, a quiet iris cast on the usual neutrals. */
    val privateSurface: Color,
    val privateAccent: Color,
    val onPrivateAccent: Color,
    /** The active private tab: [privateAccent] washed over the surface below, as [accentSubtle]. */
    val privateAccentSubtle: Color,
    /** The ground behind a site's own icon: light in either theme, as sites draw icons for one. */
    val iconPlate: Color,
    /** Tab groups' labels and marks. */
    val groups: FetchGroupColors,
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
        accentSubtle = FetchPalette.RoyalIrisMid.copy(alpha = 0.10f),
        destructive = FetchPalette.EmberLight,
        onDestructive = FetchPalette.Cream,
        glassTint = FetchPalette.SurfaceLight.copy(alpha = 0.72f),
        glassThickTint = FetchPalette.SurfaceLight.copy(alpha = 0.88f),
        glassFallbackTint = FetchPalette.SurfaceLight.copy(alpha = 0.94f),
        glassBorder = FetchPalette.InkLight.copy(alpha = 0.08f),
        glassHighlight = Color.White.copy(alpha = 0.9f),
        glassField = FetchPalette.InkLight.copy(alpha = 0.08f),
        glassGroup = FetchPalette.StoneLight.copy(alpha = 0.40f),
        glassPress = FetchPalette.InkLight.copy(alpha = 0.06f),
        accentPress = FetchPalette.Cream.copy(alpha = 0.10f),
        glassShadow = FetchPalette.ShadowLight.copy(alpha = 0.18f),
        scrim = FetchPalette.ShadowLight.copy(alpha = 0.42f),
        privateSurface = FetchPalette.IrisPaperLight,
        privateAccent = FetchPalette.RoyalIrisEnd,
        onPrivateAccent = FetchPalette.Cream,
        privateAccentSubtle = FetchPalette.RoyalIrisEnd.copy(alpha = 0.12f),
        iconPlate = FetchPalette.SurfaceLight,
        groups =
            FetchGroupColors(
                blue = FetchPalette.GroupBlueLight,
                teal = FetchPalette.GroupTealLight,
                green = FetchPalette.GroupGreenLight,
                amber = FetchPalette.GroupAmberLight,
                rose = FetchPalette.GroupRoseLight,
                slate = FetchPalette.GroupSlateLight,
                onGroup = FetchPalette.Cream,
            ),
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
        accentSubtle = FetchPalette.IrisOnDark.copy(alpha = 0.14f),
        destructive = FetchPalette.EmberDark,
        onDestructive = FetchPalette.PaperDark,
        glassTint = FetchPalette.SurfaceDark.copy(alpha = 0.78f),
        glassThickTint = FetchPalette.SurfaceDark.copy(alpha = 0.90f),
        glassFallbackTint = FetchPalette.SurfaceDark.copy(alpha = 0.94f),
        glassBorder = FetchPalette.InkDark.copy(alpha = 0.10f),
        glassHighlight = Color.White.copy(alpha = 0.08f),
        glassField = Color.Black.copy(alpha = 0.30f),
        glassGroup = Color.Black.copy(alpha = 0.14f),
        glassPress = FetchPalette.InkDark.copy(alpha = 0.06f),
        accentPress = FetchPalette.PaperDark.copy(alpha = 0.10f),
        glassShadow = FetchPalette.ShadowDark.copy(alpha = 0.55f),
        scrim = FetchPalette.ShadowDark.copy(alpha = 0.6f),
        privateSurface = FetchPalette.IrisGraphiteDark,
        privateAccent = FetchPalette.PaleIrisOnDark,
        onPrivateAccent = FetchPalette.PaperDark,
        privateAccentSubtle = FetchPalette.PaleIrisOnDark.copy(alpha = 0.16f),
        iconPlate = FetchPalette.InkDark,
        groups =
            FetchGroupColors(
                blue = FetchPalette.GroupBlueDark,
                teal = FetchPalette.GroupTealDark,
                green = FetchPalette.GroupGreenDark,
                amber = FetchPalette.GroupAmberDark,
                rose = FetchPalette.GroupRoseDark,
                slate = FetchPalette.GroupSlateDark,
                onGroup = FetchPalette.PaperDark,
            ),
    )

/**
 * [DarkFetchColors] on true black (Settings' Pure black). Text and accents stay the same, and gain
 * contrast. A shadow does not show on black, so glass is the elevated shade with a stronger
 * hairline and highlight to lift it off the page instead.
 */
val BlackFetchColors =
    DarkFetchColors.copy(
        background = FetchPalette.PaperBlack,
        surface = FetchPalette.SurfaceBlack,
        surfaceElevated = FetchPalette.ElevatedBlack,
        secondary = FetchPalette.SecondaryBlack,
        border = FetchPalette.BorderBlack,
        glassTint = FetchPalette.ElevatedBlack.copy(alpha = 0.78f),
        glassThickTint = FetchPalette.ElevatedBlack.copy(alpha = 0.90f),
        glassFallbackTint = FetchPalette.ElevatedBlack.copy(alpha = 0.94f),
        glassBorder = FetchPalette.InkDark.copy(alpha = 0.14f),
        glassHighlight = Color.White.copy(alpha = 0.10f),
        glassField = FetchPalette.InkDark.copy(alpha = 0.09f),
        glassGroup = FetchPalette.InkDark.copy(alpha = 0.04f),
        privateSurface = FetchPalette.IrisBlack,
    )

/** The theme's colors: [pureBlack] only changes the dark ones. */
fun fetchColors(
    dark: Boolean,
    pureBlack: Boolean = false,
): FetchColors =
    when {
        !dark -> LightFetchColors
        pureBlack -> BlackFetchColors
        else -> DarkFetchColors
    }
