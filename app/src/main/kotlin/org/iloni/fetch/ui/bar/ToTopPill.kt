package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.GraphicsLayerScope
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
import kotlin.math.roundToInt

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
    /** Whether whoever places it takes it down beside a small bar, and up again: then it stands at no [lift] of its own. */
    val goesBesideMini: Boolean = false,
    /** It is there now, as high as that. */
    val isMini: Boolean = false,
    /** At which end of what can be touched the glass is, where that is the larger. */
    val glassAtRight: Boolean = false,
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
        val size by animateDpAsState(
            if (stands.isMini) MINI_PILL_HEIGHT else spacing.touchTarget,
            motion.quick(),
            label = "toTopSize",
        )
        val press = remember { MutableInteractionSource() }

        fun GraphicsLayerScope.sink() {
            translationY = if (motion.reducedMotion) 0f else away.value * spacing.touchTarget.toPx() / 2
        }
        val button =
            @Composable { at: Modifier ->
                Box(
                    at
                        .then(
                            if (toTop.shown) {
                                Modifier
                                    .clickable(press, indication = null, role = Role.Button, onClick = toTop.onClick)
                                    .semantics { contentDescription = label }
                                    .testTag(TO_TOP_TAG)
                            } else {
                                Modifier.clearAndSetSemantics {}
                            },
                        ).size(spacing.touchTarget),
                    contentAlignment =
                        if (stands.glassAtRight) AbsoluteAlignment.BottomRight else AbsoluteAlignment.BottomLeft,
                ) {
                    Box(
                        Modifier
                            .fetchGlassFade {
                                minOf(1f - away.value, if (stands.sharesRow) room() else 1f).coerceIn(0f, 1f)
                            }.fetchGlass(FetchTheme.glass, shape)
                            .clip(shape)
                            .indication(press, LocalIndication.current)
                            .size(size),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(FetchIcons.ToTop, null, Modifier.size(ICON), tint = FetchTheme.colors.content)
                    }
                }
            }
        if (stands.goesBesideMini) {
            button(Modifier.graphicsLayer { sink() })
            return@AnimatedVisibility
        }
        Box(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    sink()
                    if (chrome.paneFoot == null) translationY += pulled()
                }.layout { measurable, constraints ->
                    val pill = measurable.measure(constraints)
                    val foot = chrome.paneFoot?.invoke() ?: 0f
                    val up = maxOf(lift.toPx(), foot).roundToInt().coerceAtLeast(0)
                    layout(pill.width, pill.height + up) { pill.place(0, 0) }
                },
        ) {
            button(Modifier.align(BiasAbsoluteAlignment(if (stands.onRight) 1f else -1f, 1f)))
        }
    }
}

private val ICON = 22.dp

const val TO_TOP_TAG = "bar_to_top"
