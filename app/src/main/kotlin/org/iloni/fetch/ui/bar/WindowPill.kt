package org.iloni.fetch.ui.bar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.ui.icons.FetchIcons

/** A window at the top of the screen, open or parked there, for a thumb to bring down and put away from beside the bar. */
@Immutable
data class WindowChrome(
    /** The floating tab in it; null for the dev console's. */
    val tab: TabStripItem? = null,
    val isPrivate: Boolean = false,
    val isParked: Boolean = false,
    /** False while something else is over the page: the pill makes way, and is back after it. */
    val shown: Boolean = true,
    /** Brings it down if it is parked, and parks it if not. */
    val onToggle: () -> Unit = {},
)

/** Where [WindowPill] is and how much room it has. */
@Immutable
internal data class WindowPlace(
    /** Beside the mini-pill, as high as that. */
    val isMini: Boolean,
    /** There, only whose window it is: there is no room for the arrow. */
    val iconOnly: Boolean,
    /** At which end of what can be touched the glass is, where that is the larger: the mini-pill's. */
    val glassAtRight: Boolean,
) {
    val width: Dp get() = windowPillWidth(isMini, iconOnly)
}

/**
 * [WindowChrome] on a glass pill at the end of the row over the bar (spec: Floating tabs): whose window it is, and an arrow
 * the way a tap has it go. It rises out of the bar and sinks back into it, no more in sight than it has [room] for, from
 * 0 to 1, while something beside it moves over.
 */
@Composable
internal fun WindowPill(
    window: WindowChrome?,
    place: WindowPlace,
    room: () -> Float,
    modifier: Modifier = Modifier,
) {
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    AnimatedVisibility(
        visible = window?.shown == true,
        modifier = modifier,
        enter = EnterTransition.None,
        exit = ExitTransition.None,
    ) {
        // What it was, for its way out.
        val last = rememberLast(window) ?: return@AnimatedVisibility
        val away =
            transition.animateFloat({ motion.bar(FetchMotion.FRACTION_THRESHOLD) }, label = "windowPill") { state ->
                if (state == EnterExitState.Visible) 0f else 1f
            }
        val press = remember { MutableInteractionSource() }
        val title =
            last.tab?.let { stringResource(R.string.floating_tab, it.title.ifEmpty { it.host }) }
                ?: stringResource(R.string.devconsole_title)
        // Not the handle's name for it: that is there too, and a screen reader is to tell the two apart.
        val state = stringResource(if (last.isParked) R.string.floating_state_parked else R.string.floating_state_open)
        val does = stringResource(if (last.isParked) R.string.floating_bring_back else R.string.floating_park)
        val height by animateDpAsState(
            if (place.isMini) MINI_PILL_HEIGHT else spacing.touchTarget,
            motion.quick(),
            "windowPillHeight",
        )
        val width by animateDpAsState(place.width, motion.quick(), "windowPillWidth")
        val shape = FetchTheme.shapes.pill
        Box(
            Modifier
                .graphicsLayer {
                    translationY = if (motion.reducedMotion) 0f else away.value * spacing.touchTarget.toPx()
                }.then(
                    if (window?.shown == true) {
                        Modifier
                            .clickable(press, indication = null, onClickLabel = does, role = Role.Button) {
                                window.onToggle()
                            }.semantics(mergeDescendants = true) {
                                contentDescription = title
                                stateDescription = state
                            }.testTag(WINDOW_PILL_TAG)
                    } else {
                        Modifier.clearAndSetSemantics {}
                    },
                ).height(spacing.touchTarget)
                .widthIn(min = spacing.touchTarget),
            contentAlignment = if (place.glassAtRight) AbsoluteAlignment.BottomRight else AbsoluteAlignment.BottomLeft,
        ) {
            Row(
                Modifier
                    .fetchGlassFade { minOf(1f - away.value, room()).coerceIn(0f, 1f) }
                    .fetchGlass(FetchTheme.glass, shape)
                    .clip(shape)
                    .indication(press, LocalIndication.current)
                    .height(height)
                    .width(width),
                horizontalArrangement = Arrangement.spacedBy(PARTS_APART, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Crossfade(last.tab, animationSpec = motion.quick(), label = "windowPillIcon") { tab ->
                    if (tab == null) {
                        Icon(FetchIcons.Terminal, null, Modifier.size(ICON), tint = FetchTheme.colors.content)
                    } else {
                        TabIcon(tab.copy(isActive = false), last.isPrivate)
                    }
                }
                if (!(place.isMini && place.iconOnly)) {
                    // Down to bring it down, and up to put it away: the same way the window goes.
                    val turn by animateFloatAsState(
                        if (last.isParked) 0f else HALF_TURN,
                        motion.quick(),
                        label = "windowPillArrow",
                    )
                    Icon(
                        FetchIcons.ChevronDown,
                        contentDescription = null,
                        Modifier.size(ARROW).rotate(turn),
                        tint = FetchTheme.colors.content,
                    )
                }
            }
        }
    }
}

/** How wide the pill's glass is. */
internal fun windowPillWidth(
    isMini: Boolean,
    iconOnly: Boolean,
): Dp =
    when {
        !isMini -> FULL_WIDTH
        iconOnly -> MINI_PILL_HEIGHT
        else -> MINI_WIDTH
    }

private val FULL_WIDTH = 68.dp
private val MINI_WIDTH = 56.dp
private val ICON = 24.dp
private val ARROW = 18.dp
private val PARTS_APART = 2.dp
private const val HALF_TURN = 180f

const val WINDOW_PILL_TAG = "bar_window"
