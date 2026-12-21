package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * Back and Forward on a small glass pill of their own, floating above the start of the
 * Compact pill while it is browsing a page (spec: The bar), so the page's history is a thumb
 * away rather than in the menu. Each button dims while there is nowhere to go that way.
 *
 * It grows in from its bottom corner, next to the pill, on the bar spring, and shrinks back
 * there when [visible] turns off.
 */
@Composable
fun NavigationPill(
    visible: Boolean,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // The corner nearest the pill's start, whichever side that is.
    val origin = TransformOrigin(if (rtl) 1f else 0f, 1f)
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(motion.quick()) + scaleIn(motion.bar(), initialScale = HIDDEN_SCALE, transformOrigin = origin),
        exit = fadeOut(motion.quick()) + scaleOut(motion.bar(), targetScale = HIDDEN_SCALE, transformOrigin = origin),
    ) {
        val shape = FetchTheme.shapes.pill
        Row(
            modifier =
                Modifier
                    .fetchGlass(FetchTheme.glass, shape)
                    .height(FetchTheme.spacing.touchTarget)
                    .testTag(NAV_PILL_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Flush with the pill's edges, so the buttons take its own radius.
            PillIconButton(
                icon = FetchIcons.ArrowBack,
                label = stringResource(R.string.bar_back),
                onClick = onBack,
                enabled = canGoBack,
                shape = shape,
                // Arrows point the way the reading direction goes back and forward.
                mirrored = rtl,
                modifier = Modifier.testTag(NAV_BACK_TAG),
            )
            PillIconButton(
                icon = FetchIcons.ArrowForward,
                label = stringResource(R.string.bar_forward),
                onClick = onForward,
                enabled = canGoForward,
                shape = shape,
                mirrored = rtl,
                modifier = Modifier.testTag(NAV_FORWARD_TAG),
            )
        }
    }
}

/** Whether the Back / Forward pill shows: only over a page the Compact pill is browsing. */
fun navigationPillVisible(
    compact: Boolean,
    mode: BarMode,
    hasPage: Boolean,
    chromeAtRest: Boolean,
): Boolean = compact && mode == BarMode.Browsing && hasPage && chromeAtRest

private const val HIDDEN_SCALE = 0.6f

const val NAV_PILL_TAG = "bar_nav"
const val NAV_BACK_TAG = "bar_nav_back"
const val NAV_FORWARD_TAG = "bar_nav_forward"
