package org.iloni.fetch.core.design

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** The bundled typefaces (ADR 0002). Both are OFL; see `THIRD_PARTY_LICENSES/`. */
object FetchFonts {
    /** Interface text: the bar, tabs, menus, sheets and settings. */
    val Figtree =
        FontFamily(
            Font(R.font.figtree_regular, FontWeight.Normal),
            Font(R.font.figtree_medium, FontWeight.Medium),
            Font(R.font.figtree_semibold, FontWeight.SemiBold),
            Font(R.font.figtree_bold, FontWeight.Bold),
        )

    /** Display text: the new tab page, empty states and sheet titles. */
    val BricolageGrotesque =
        FontFamily(
            Font(R.font.bricolage_grotesque_semibold, FontWeight.SemiBold),
            Font(R.font.bricolage_grotesque_bold, FontWeight.Bold),
            Font(R.font.bricolage_grotesque_extrabold, FontWeight.ExtraBold),
        )
}

/**
 * Fetch's text styles, named for where they are used. Sizes are in `sp` so they follow the
 * system font scale; line heights are set in `sp` too, and centered without extra padding,
 * so a single line sits optically centered in the pill and in tab cards. Display styles are
 * tracked in slightly, interface styles left at the typeface's own spacing except the small
 * ones, which open up a little to stay crisp on low-density screens.
 */
@Immutable
data class FetchTypography(
    /** The new tab page's greeting and large empty states. */
    val displayLarge: TextStyle,
    /** Smaller display text: section heroes, the tab switcher's empty state. */
    val display: TextStyle,
    /** Sheet and dialog titles. */
    val title: TextStyle,
    /** The host shown in the pill while browsing. */
    val address: TextStyle,
    /** The address field while editing, and suggestion rows. */
    val addressInput: TextStyle,
    /** Titles on tab cards and in the tab strip. */
    val tabTitle: TextStyle,
    /** Running text: sheets, settings descriptions, dialogs. */
    val body: TextStyle,
    /** Secondary running text: URLs under titles, settings summaries. */
    val bodySmall: TextStyle,
    /** Buttons, menu items and toggles. */
    val label: TextStyle,
    /** Badges, counts and timestamps. */
    val caption: TextStyle,
    /** Code, and what pages and servers say, in the dev console: the device's own monospace. */
    val code: TextStyle,
) {
    /** The same scale mapped onto Material 3's roles, for Material components. */
    fun toMaterialTypography(): Typography =
        Typography(
            displayLarge = displayLarge,
            displayMedium = displayLarge,
            displaySmall = display,
            headlineLarge = display,
            headlineMedium = title.copy(fontSize = 24.sp, lineHeight = 30.sp),
            headlineSmall = title,
            titleLarge = title,
            titleMedium = address.copy(fontWeight = FontWeight.SemiBold),
            titleSmall = tabTitle,
            bodyLarge = body,
            bodyMedium = bodySmall,
            bodySmall = caption.copy(fontWeight = FontWeight.Normal),
            labelLarge = label,
            labelMedium = caption.copy(fontWeight = FontWeight.SemiBold),
            labelSmall = caption,
        )

    companion object {
        private val centered =
            LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.None,
            )

        private fun figtree(
            weight: FontWeight,
            size: Int,
            lineHeight: Int,
            letterSpacing: Float = 0f,
        ) = TextStyle(
            fontFamily = FetchFonts.Figtree,
            fontWeight = weight,
            fontSize = size.sp,
            lineHeight = lineHeight.sp,
            letterSpacing = letterSpacing.em,
            lineHeightStyle = centered,
        )

        private fun bricolage(
            weight: FontWeight,
            size: Int,
            lineHeight: Int,
            letterSpacing: Float,
        ) = TextStyle(
            fontFamily = FetchFonts.BricolageGrotesque,
            fontWeight = weight,
            fontSize = size.sp,
            lineHeight = lineHeight.sp,
            letterSpacing = letterSpacing.em,
            lineHeightStyle = centered,
        )

        val Default =
            FetchTypography(
                displayLarge = bricolage(FontWeight.ExtraBold, size = 40, lineHeight = 44, letterSpacing = -0.02f),
                display = bricolage(FontWeight.Bold, size = 30, lineHeight = 36, letterSpacing = -0.015f),
                title = bricolage(FontWeight.SemiBold, size = 22, lineHeight = 28, letterSpacing = -0.01f),
                address = figtree(FontWeight.Medium, size = 16, lineHeight = 20),
                addressInput = figtree(FontWeight.Normal, size = 16, lineHeight = 22),
                tabTitle = figtree(FontWeight.SemiBold, size = 14, lineHeight = 18),
                body = figtree(FontWeight.Normal, size = 16, lineHeight = 24),
                bodySmall = figtree(FontWeight.Normal, size = 14, lineHeight = 20, letterSpacing = 0.005f),
                label = figtree(FontWeight.SemiBold, size = 14, lineHeight = 20, letterSpacing = 0.005f),
                caption = figtree(FontWeight.Medium, size = 12, lineHeight = 16, letterSpacing = 0.02f),
                code =
                    TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Normal,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        lineHeightStyle = centered,
                    ),
            )
    }
}
