package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.ui.icons.FetchIcons
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * When a long page offers the way back to its top (spec: Scroll to top): once the user scrolls back up while a few screens
 * down, until they scroll on down, get near the top, use it or leave the page at [rest][rested].
 *
 * It follows every scroll report, as [BarCollapse] does, and only [isOffered] and [isTimed] are snapshot state, so nothing
 * recomposes while the page scrolls. Distances are in the page's own pixels, about a dp each.
 */
@Stable
class ToTopOffer {
    private var scrollY = 0

    /** How far the page went without turning round, below 0 on its way up. */
    private var travel = 0
    private var isReturning by mutableStateOf(false)

    /** Counts the reports, for whoever waits for the page to rest. */
    var moves = 0
        private set

    var isOffered: Boolean by mutableStateOf(false)
        private set

    /** Whether there is something for [rested] to end. */
    val isTimed: Boolean get() = isOffered || isReturning

    /** Another page, or the same one put at [scrollY] rather than scrolled there. */
    fun reset(scrollY: Int) {
        this.scrollY = scrollY
        rested()
    }

    /** The page is at [newScrollY], in a window [screen] high. */
    fun scrolledTo(
        newScrollY: Int,
        screen: Int,
    ) {
        val delta = newScrollY - scrollY
        if (delta == 0) return
        scrollY = newScrollY
        moves++
        // The page jumped, to a link's target for one: that is no scrolling.
        if (abs(delta) >= JUMP) {
            travel = 0
            isOffered = false
            return
        }
        travel = if (delta > 0 == travel > 0) travel + delta else delta
        if (delta > 0) isReturning = false
        isOffered =
            when {
                isReturning -> false
                isOffered -> newScrollY >= screen && travel < HIDE_AFTER
                else -> newScrollY >= screen * SCREENS_DOWN && travel <= -SHOW_AFTER
            }
    }

    /** It was used: the page is on its way up by itself, which offers nothing. */
    fun used() {
        isOffered = false
        isReturning = true
    }

    /** Nothing has moved for a while. */
    fun rested() {
        travel = 0
        isOffered = false
        isReturning = false
    }

    private companion object {
        const val SCREENS_DOWN = 2

        /** More than brings the bar back, so that the two don't come at once with every little correction. */
        const val SHOW_AFTER = 96
        const val HIDE_AFTER = 24

        /** As for the bar ([ScrollCollapsePolicy.jump]). */
        const val JUMP = 2_000
    }
}

/** The button back to the top of a long page. */
@Immutable
data class ToTopChrome(
    val shown: Boolean = false,
    val onClick: () -> Unit = {},
    /** The side of the pane it scrolls, of two beside each other; null for its usual one, across from Back and Forward. */
    val side: ScreenSide? = null,
    /** How far above the window's foot the page it scrolls ends, in pixels, where that is the upper of two panes. */
    val paneFoot: (() -> Float)? = null,
)

/** Where [ToTopPill] stands: at which side, and how far above the foot of what holds it. */
@Immutable
internal data class ToTopPlace(
    val onRight: Boolean,
    val lift: Dp,
    /** Whether other pills move inwards to make its place. */
    val sharesRow: Boolean = false,
)

/**
 * [ToTopChrome] on a round glass button. It rises into its [place] and sinks out of it, or only fades with reduced motion, and
 * takes no taps on its way out. Where it shares the row it is no more in sight than it has [room] for, from 0 to 1. [pulled] is how far a drag has the bar's pill, which it goes along with.
 */
@Composable
internal fun ToTopPill(
    toTop: ToTopChrome,
    place: ToTopPlace,
    room: () -> Float,
    pulled: () -> Float,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    AnimatedVisibility(
        visible = toTop.shown,
        modifier = modifier,
        enter = EnterTransition.None,
        exit = ExitTransition.None,
    ) {
        // Where it was, for its way out: by then the bar may be about another page.
        val last = rememberLast((toTop to place).takeIf { toTop.shown }) ?: return@AnimatedVisibility
        val (chrome, stands) = last
        val away =
            transition.animateFloat({ motion.bar(FetchMotion.FRACTION_THRESHOLD) }, label = "toTop") { state ->
                if (state == EnterExitState.Visible) 0f else 1f
            }
        val lift by animateDpAsState(stands.lift, motion.bar(), label = "toTopLift")
        val shape = FetchTheme.shapes.pill
        val label = stringResource(R.string.bar_to_top)
        Box(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val sunk = if (motion.reducedMotion) 0f else away.value * spacing.touchTarget.toPx() / 2
                    translationY = sunk + if (chrome.paneFoot == null) pulled() else 0f
                }.layout { measurable, constraints ->
                    val pill = measurable.measure(constraints)
                    val foot = chrome.paneFoot?.invoke() ?: 0f
                    val up = maxOf(lift.toPx(), foot).roundToInt().coerceAtLeast(0)
                    layout(pill.width, pill.height + up) { pill.place(0, 0) }
                },
        ) {
            Box(
                Modifier
                    .align(BiasAbsoluteAlignment(if (stands.onRight) 1f else -1f, 1f))
                    .fetchGlassFade { minOf(1f - away.value, if (stands.sharesRow) room() else 1f).coerceIn(0f, 1f) }
                    .fetchGlass(FetchTheme.glass, shape)
                    .clip(shape)
                    .then(
                        if (toTop.shown) {
                            Modifier
                                .clickable(role = Role.Button, onClick = toTop.onClick)
                                .semantics { contentDescription = label }
                                .testTag(TO_TOP_TAG)
                        } else {
                            Modifier.clearAndSetSemantics {}
                        },
                    ).size(spacing.touchTarget),
                contentAlignment = Alignment.Center,
            ) {
                Icon(FetchIcons.ToTop, null, Modifier.size(ICON), tint = FetchTheme.colors.content)
            }
        }
    }
}

private val ICON = 22.dp

const val TO_TOP_TAG = "bar_to_top"
