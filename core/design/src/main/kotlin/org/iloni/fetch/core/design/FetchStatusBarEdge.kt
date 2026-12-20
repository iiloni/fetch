package org.iloni.fetch.core.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Keeps [content] (the page) clear of the status bar, so the top of the page is always in full
 * view. [FetchStatusBarEdge] fills the status bar above it.
 *
 * While [enabled] is false, as in fullscreen and picture-in-picture, the content takes the whole
 * area. The top comes from [insets] ignoring their visibility, so the page keeps its size while
 * the system bars animate in and out. The default, the system bars, covers a desktop window's
 * caption bar as well as the status bar.
 */
@Composable
fun FetchTopSafeArea(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    insets: WindowInsets = WindowInsets.systemBarsIgnoringVisibility,
    content: @Composable () -> Unit,
) {
    val top = if (enabled) insets.topDp() else 0.dp
    Box(modifier.padding(top = top)) {
        content()
    }
}

/**
 * Fills the status bar above a page kept clear of it ([FetchTopSafeArea]) with [pageColor], the
 * page's background color along its top, so the page appears to run up under the status bar
 * without anything on it being drawn there. A change of color fades across.
 *
 * Until the page's color is known, the status bar is flat glass: [FetchColors.glassFallbackTint],
 * or [FetchColors.surfaceElevated] with reduced transparency. It takes no touches and says
 * nothing to accessibility services. It draws nothing while [insets] have no top.
 *
 * Place it over the page, at the top, and under anything that should stay crisp.
 */
@Composable
fun FetchStatusBarEdge(
    visible: Boolean,
    modifier: Modifier = Modifier,
    pageColor: Color? = null,
    insets: WindowInsets = WindowInsets.systemBarsIgnoringVisibility,
) {
    val motion = FetchTheme.motion
    val glass = FetchTheme.glass
    val fill =
        animateColorAsState(
            targetValue = pageColor ?: glass.flatFill(),
            animationSpec = motion.quick(),
            label = "statusBarEdge",
        )
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(motion.quick()),
        exit = fadeOut(motion.quick()),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(insets.topDp())
                // Read while drawing, so a fading color only redraws the strip.
                .drawBehind { drawRect(fill.value) },
        )
    }
}

/** Glass with nothing behind it to blur: the crisp tint, or the solid surface. */
private fun FetchGlass.flatFill(): Color =
    if (mode == FetchGlassMode.Solid) colors.surfaceElevated else colors.glassFallbackTint

@Composable
private fun WindowInsets.topDp(): Dp = with(LocalDensity.current) { getTop(this).toDp() }
