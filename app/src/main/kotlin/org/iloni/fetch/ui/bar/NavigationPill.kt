package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.ui.icons.FetchIcons

/**
 * Back and Forward on a small glass pill of their own, which [BrowserBar] floats by the thumb
 * (spec: The bar), so the page's history is a thumb away rather than in the menu. Each button
 * dims while there is nowhere to go that way, and is left out (null) once it is a button on the bar.
 *
 * Holding either does [holdBack] or [holdForward], while there is one.
 *
 * It flies in from the screen edge on [towardLeft]'s side on the bar spring, and flies back out
 * past that edge when [visible] turns off, rather than shrinking with the pill as it collapses.
 *
 * [behindSwitcher] it stays where it is, up to date but unseen and out of reach, and the tab switcher
 * shows it instead, flying it out the same way and back as it comes and goes: the [anchor] has all it
 * takes for that. One that comes or goes meanwhile, for another page, does so while it is off the screen.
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
    holdBack: GestureAction? = null,
    holdForward: GestureAction? = null,
    anchor: BarAnchor? = null,
    behindSwitcher: Boolean = false,
) {
    val motion = FetchTheme.motion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val offScreen by remember(anchor) { derivedStateOf { anchor?.navigationHeld() == 1f } }
    // One that was not there as the switcher opened would come in only to go again: it waits till that is over.
    val wasShown = remember { booleanArrayOf(false) }
    val shown = visible && (!behindSwitcher || wasShown[0] || offScreen)
    SideEffect { wasShown[0] = shown }
    // What it last had, for its way out.
    val (back, forward) = rememberLast((canGoBack to canGoForward).takeIf { shown }) ?: (canGoBack to canGoForward)
    // How far it flies to clear the screen entirely, its shadow too.
    var reach by remember { mutableFloatStateOf(0f) }
    val shadow = with(LocalDensity.current) { SHADOW.toPx() }
    val face = rememberGraphicsLayer()
    val unseen = rememberGraphicsLayer()
    val lending = anchor?.let { Modifier.lentWhile(unseen) { it.navigationHeld() != null } } ?: Modifier
    AnimatedVisibility(
        visible = shown,
        modifier = modifier,
        enter = EnterTransition.None,
        exit = ExitTransition.None,
    ) {
        // 0 at rest, 1 off screen; the visibility waits for it before the pill goes.
        val away =
            transition.animateFloat(
                // Nobody sees it, and the switcher may be about to bring it back.
                { if (offScreen) snap() else motion.bar(FetchMotion.FRACTION_THRESHOLD) },
                label = "navFlight",
            ) { state ->
                if (state == EnterExitState.Visible) 0f else 1f
            }
        val shape = FetchTheme.shapes.pill
        if (anchor != null) {
            SideEffect { anchor.navigationFace = face }
            DisposableEffect(anchor, away) {
                anchor.navigationAway = away
                onDispose {
                    anchor.navigationAway = null
                    anchor.navigationBounds = Rect.Zero
                }
            }
        }
        Row(
            modifier =
                Modifier
                    // Measured before the flight's translation, where the pill rests.
                    .onGloballyPositioned { coordinates ->
                        val bounds = coordinates.boundsInRoot()
                        val rootWidth = coordinates.findRootCoordinates().size.width
                        reach = if (towardLeft) -(bounds.right + shadow) else rootWidth - bounds.left + shadow
                        anchor?.navigationBounds = bounds
                        anchor?.navigationReach = reach
                        anchor?.floatingNavigation =
                            listOfNotNull(
                                BarAction.Back.takeIf { back != null },
                                BarAction.Forward.takeIf { forward != null },
                            ).sharing(bounds, rtl)
                    }.graphicsLayer { translationX = away.value * reach }
                    .then(lending)
                    // The switcher over it takes the taps; this keeps the keyboard and TalkBack out too.
                    .focusProperties { canFocus = !behindSwitcher }
                    .semantics { if (behindSwitcher) hideFromAccessibility() }
                    .fetchGlass(FetchTheme.glass, shape)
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
                    hold = holdBack,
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
                    hold = holdForward,
                    shape = shape,
                    mirrored = rtl,
                    modifier = Modifier.testTag(NAV_FORWARD_TAG),
                )
            }
        }
    }
}

/** Where each of these buttons is on a pill at [bounds], which they share evenly. */
private fun List<BarAction>.sharing(
    bounds: Rect,
    rtl: Boolean,
): Map<BarAction, Rect> {
    val width = bounds.width / size.coerceAtLeast(1)
    return (if (rtl) reversed() else this)
        .mapIndexed { i, button ->
            button to Rect(bounds.left + width * i, bounds.top, bounds.left + width * (i + 1), bounds.bottom)
        }.toMap()
}

/** Whether the Back / Forward pill shows: only over a page the pill is browsing. */
fun navigationPillVisible(
    mode: BarMode,
    hasPage: Boolean,
    chromeAtRest: Boolean,
): Boolean = mode == BarMode.Browsing && hasPage && chromeAtRest

/** How far the glass's shadow reaches out of the pill. */
private val SHADOW = 24.dp

const val NAV_PILL_TAG = "bar_nav"
const val NAV_BACK_TAG = "bar_nav_back"
const val NAV_FORWARD_TAG = "bar_nav_forward"
