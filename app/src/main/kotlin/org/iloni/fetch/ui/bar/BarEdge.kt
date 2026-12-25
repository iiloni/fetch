package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchPageBottomEdge

/**
 * The glass the page scrolls under at the bottom of the screen, behind the full bar in either
 * tier: solid along the edge, easing out to clear halfway up the bar, so none of the page above
 * the bar is under it, in the page's own colors ([fetchPageBottomEdge], where [pageColor] is the
 * color at the bottom of the page once known). [barHeight] is the full bar's, one row or two. It is as wide as the window and fades with [visible],
 * which the screen turns off for every other form of the bar and whatever covers the page.
 *
 * It also waits while the tab switcher has the bar's pill ([BarAnchor.lent]), so it fades in once
 * the page is back rather than appearing whole from behind the switcher's last frame.
 *
 * Place it over the page and under the bar: both blur the page itself, so the pill's glass
 * never blurs this one. It takes no touches and says nothing to accessibility services.
 */
@Composable
internal fun BarEdge(
    visible: Boolean,
    anchor: BarAnchor,
    barHeight: () -> Dp,
    modifier: Modifier = Modifier,
    pageColor: Color? = null,
) {
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    // A color no longer known (a new page) fades away from what it was.
    var lastColor by remember { mutableStateOf(Color.Transparent) }
    LaunchedEffect(pageColor) { pageColor?.let { lastColor = it } }
    val color = animateColorAsState(pageColor ?: lastColor.copy(alpha = 0f), motion.quick(), label = "barEdgeColor")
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
        Box(
            Modifier
                .fillMaxWidth()
                .height(inset + spacing.pillMargin + barHeight() / 2)
                .fetchPageBottomEdge(FetchTheme.glass) { color.value }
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
