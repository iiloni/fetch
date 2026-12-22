package org.iloni.fetch.core.design

import androidx.compose.animation.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.compositeOver
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The open site's color, washed over every glass surface below it in the tree, or null (the
 * default) for plain glass. The browser screen provides it from [rememberFetchSiteWash].
 *
 * Glass reads it while drawing, on top of its own fill, so a wash that changes or animates only
 * redraws the glass: nothing recomposes, and the Haze styles, which Haze compares by identity,
 * stay the ones of the color scheme.
 */
val LocalFetchGlassWash = staticCompositionLocalOf<State<Color>?> { null }

/**
 * The wash a page of [pageColor] gives glass in [colors], or [Color.Transparent] for a page
 * without a color of its own (white, black, grey).
 *
 * Only the page's hue comes through. The wash is as light as the glass it covers and never more
 * than faintly saturated, whatever the page's color is, so every text role keeps its contrast
 * over any hue (`FetchSiteWashTest`); a paler page color only gives less of it.
 */
fun fetchSiteWash(
    pageColor: Color,
    colors: FetchColors,
): Color {
    val page = pageColor.convert(ColorSpaces.Oklab)
    val chroma = hypot(page.green, page.blue)
    val strength = ((chroma - NEUTRAL_CHROMA) / (FULL_CHROMA - NEUTRAL_CHROMA)).coerceIn(0f, 1f)
    if (strength == 0f) return Color.Transparent
    val lightness =
        if (colors.isDark) {
            colors.glassTint
                .copy(alpha = 1f)
                .convert(ColorSpaces.Oklab)
                .red + DARK_LIFT
        } else {
            LIGHT_LIGHTNESS
        }
    val scale = WASH_CHROMA / chroma
    return Color(lightness, page.green * scale, page.blue * scale, 1f, ColorSpaces.Oklab)
        .convert(ColorSpaces.Srgb)
        .copy(alpha = WASH_ALPHA * strength)
}

/**
 * [fetchSiteWash] of the page showing, for [LocalFetchGlassWash]: it fades in, out (null) and from
 * one page's color to the next. A color that would look the same as the one there is ignored, so
 * a page read again as it scrolls does not keep the glass redrawing.
 */
@Composable
fun rememberFetchSiteWash(pageColor: Color?): State<Color> {
    val colors = FetchTheme.colors
    val motion = FetchTheme.motion
    val target by rememberUpdatedState(
        remember(pageColor, colors) { pageColor?.let { fetchSiteWash(it, colors) } ?: Color.Transparent },
    )
    // Another theme starts from its own wash: the last one's would darken or lighten its glass.
    val wash = remember(colors) { Animatable(target) }
    LaunchedEffect(wash, motion) {
        snapshotFlow { target }
            .distinctUntilChanged { old, new -> looksLike(old, new, colors) }
            .collectLatest { next ->
                if (next.alpha == 0f) {
                    // Out in its own color, rather than through transparent black.
                    wash.animateTo(wash.value.copy(alpha = 0f), motion.quick())
                } else {
                    if (wash.value.alpha == 0f) wash.snapTo(next.copy(alpha = 0f))
                    wash.animateTo(next, motion.quick())
                }
            }
    }
    return wash.asState()
}

/** Whether two washes are the same on glass, but for a difference nobody would see. */
private fun looksLike(
    old: Color,
    new: Color,
    colors: FetchColors,
): Boolean {
    if ((old.alpha == 0f) != (new.alpha == 0f)) return false
    val a = old.compositeOver(colors.surface)
    val b = new.compositeOver(colors.surface)
    return maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) < SAME_WASH
}

/** Oklab chroma up to which a page's color is a neutral, and from which it gives the whole wash. */
private const val NEUTRAL_CHROMA = 0.015f
private const val FULL_CHROMA = 0.07f

/** The wash's own chroma, however vivid the page, and how much of it covers the glass at most. */
private const val WASH_CHROMA = 0.07f
private const val WASH_ALPHA = 0.4f

/** Its Oklab lightness on light glass, and how much lighter than the glass it is on dark. */
private const val LIGHT_LIGHTNESS = 0.9f
private const val DARK_LIFT = 0.02f

/** Under about three steps of 255 in any channel. */
private const val SAME_WASH = 0.012f
