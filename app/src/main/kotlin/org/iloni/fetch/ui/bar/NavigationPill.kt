package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * Back and Forward on a small glass pill of their own, which [BrowserBar] floats by the thumb
 * (spec: The bar), so the page's history is a thumb away rather than in the menu. Each button
 * dims while there is nowhere to go that way, and is left out (null) once it is a button on the bar.
 *
 * It flies in from the screen edge on [towardLeft]'s side on the bar spring, and flies back out
 * past that edge when [visible] turns off, rather than shrinking with the pill as it collapses. The
 * [anchor] has what it shows and where, for the tab switcher to fade out as a finger pulls the page in.
 */
@Composable
internal fun NavigationPill(
    visible: Boolean,
    towardLeft: Boolean,
    canGoBack: Boolean?,
    canGoForward: Boolean?,
    onBack: () -> Unit,
    onForward: () -> Unit,
    modifier: Modifier = Modifier,
    anchor: BarAnchor? = null,
) {
    val motion = FetchTheme.motion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // What it last had, for its way out.
    val (back, forward) = rememberLast((canGoBack to canGoForward).takeIf { visible }) ?: (canGoBack to canGoForward)
    // How far the pill rests from the edge it flies to, so it clears the screen entirely.
    var edgeGap by remember { mutableFloatStateOf(0f) }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = EnterTransition.None,
        exit = ExitTransition.None,
    ) {
        // 0 at rest, 1 off screen; the visibility waits for it before the pill goes.
        val away by transition.animateFloat(
            { motion.bar(FetchMotion.FRACTION_THRESHOLD) },
            label = "navFlight",
        ) { state ->
            if (state == EnterExitState.Visible) 0f else 1f
        }
        val shape = FetchTheme.shapes.pill
        val face = rememberGraphicsLayer()
        val resting = transition.targetState == EnterExitState.Visible
        if (anchor != null) {
            SideEffect { anchor.navigationFace = face }
            DisposableEffect(anchor) { onDispose { anchor.navigationBounds = Rect.Zero } }
        }
        Row(
            modifier =
                Modifier
                    // Measured before the flight's translation, where the pill rests.
                    .onGloballyPositioned { coordinates ->
                        val bounds = coordinates.boundsInRoot()
                        val rootWidth = coordinates.findRootCoordinates().size.width
                        edgeGap = if (towardLeft) bounds.left else rootWidth - bounds.right
                        anchor?.navigationBounds = if (resting) bounds else Rect.Zero
                    }.graphicsLayer {
                        val distance = size.width + edgeGap
                        translationX = away * if (towardLeft) -distance else distance
                    }.fetchGlass(FetchTheme.glass, shape)
                    .then(if (anchor != null) Modifier.recordingInto(face) else Modifier)
                    .height(FetchTheme.spacing.touchTarget)
                    .testTag(NAV_PILL_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Flush with the pill's edges, so the buttons take its own radius.
            if (back != null) {
                PillIconButton(
                    icon = FetchIcons.ArrowBack,
                    label = stringResource(R.string.bar_back),
                    onClick = onBack,
                    enabled = back,
                    shape = shape,
                    // Arrows point the way the reading direction goes back and forward.
                    mirrored = rtl,
                    modifier = Modifier.testTag(NAV_BACK_TAG),
                )
            }
            if (forward != null) {
                PillIconButton(
                    icon = FetchIcons.ArrowForward,
                    label = stringResource(R.string.bar_forward),
                    onClick = onForward,
                    enabled = forward,
                    shape = shape,
                    mirrored = rtl,
                    modifier = Modifier.testTag(NAV_FORWARD_TAG),
                )
            }
        }
    }
}

/** Whether the Back / Forward pill shows: only over a page the pill is browsing. */
fun navigationPillVisible(
    mode: BarMode,
    hasPage: Boolean,
    chromeAtRest: Boolean,
): Boolean = mode == BarMode.Browsing && hasPage && chromeAtRest

const val NAV_PILL_TAG = "bar_nav"
const val NAV_BACK_TAG = "bar_nav_back"
const val NAV_FORWARD_TAG = "bar_nav_forward"
