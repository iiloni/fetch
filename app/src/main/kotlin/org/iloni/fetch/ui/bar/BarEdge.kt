package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.design.FetchGlassEdge
import org.iloni.fetch.core.design.FetchGlassEdgeDefaults
import org.iloni.fetch.core.design.FetchGlassMode
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassEdge

/**
 * The glass the page scrolls under at the bottom of the screen, behind the full bar in either
 * tier: solid along the edge, easing out behind the pill to clear just above it
 * ([fetchGlassEdge]). It is as wide as the window and fades with [visible], which the screen
 * turns off for every other form of the bar and whatever covers the page.
 *
 * It also waits while the tab switcher has the bar's pill ([BarAnchor.lent]), so it fades in once
 * the page is back rather than appearing whole from behind the switcher's last frame.
 *
 * Without transparency there is nothing to feather, so the band ends crisp at the bar's own top
 * margin. Place it over the page and under the bar: both blur the page itself, so the pill's glass
 * never blurs this one. It takes no touches and says nothing to accessibility services.
 */
@Composable
internal fun BarEdge(
    visible: Boolean,
    anchor: BarAnchor,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val glass = FetchTheme.glass
    AnimatedVisibility(
        visible = visible && !anchor.lent,
        modifier = modifier,
        enter = fadeIn(motion.quick()),
        exit = fadeOut(motion.quick()),
    ) {
        // Whatever the system bars do (fullscreen hides them), the band keeps its size as it fades.
        val inset =
            WindowInsets.systemBarsIgnoringVisibility
                .union(WindowInsets.displayCutout)
                .asPaddingValues()
                .calculateBottomPadding()
        val feather = if (glass.mode == FetchGlassMode.Solid) 0.dp else FetchGlassEdgeDefaults.Feather
        Box(
            Modifier
                .fillMaxWidth()
                .height(inset + spacing.pillHeight + spacing.pillMargin * 2 + feather)
                .fetchGlassEdge(glass, FetchGlassEdge.Bottom)
                .testTag(BAR_EDGE_TAG),
        )
    }
}

/**
 * Whether the glass behind the bar shows: only over a page the bar is browsing in full, while
 * nothing takes the bar away or covers the page ([pageInView]).
 */
fun barEdgeVisible(
    mode: BarMode,
    hasPage: Boolean,
    pageInView: Boolean,
): Boolean = mode == BarMode.Browsing && hasPage && pageInView

const val BAR_EDGE_TAG = "bar_edge"
