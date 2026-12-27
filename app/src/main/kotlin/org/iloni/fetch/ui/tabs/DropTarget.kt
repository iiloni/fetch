package org.iloni.fetch.ui.tabs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.boundingRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.icons.FetchIcons
import kotlin.math.roundToInt

/** Where a page that a finger takes up from the bar can go besides the switcher ([SwitcherPull.target]). */
internal enum class DropTarget {
    /** The upper half of a phone's screen, with another tab to be chosen for the lower one. */
    Split,
}

/** Whether anything of a target is to be seen. */
@Composable
internal fun rememberShowsTarget(pull: SwitcherPull): Boolean {
    val shows by remember(pull) { derivedStateOf { pull.nearness > 0f || pull.aim.value > 0f } }
    return shows
}

/** The page in hand gets smaller over a target, and as large as it was off it again. */
@Composable
internal fun FollowAim(pull: SwitcherPull) {
    val motion = FetchTheme.motion
    LaunchedEffect(pull, motion) {
        snapshotFlow { pull.target != null }.collectLatest { aims ->
            pull.aim.animateTo(if (aims) 1f else 0f, motion.quick(FetchMotion.FRACTION_THRESHOLD))
        }
    }
}

/**
 * The half that the page would go to: an outline as the finger nears it, and thick glass once letting go would take the
 * page there. In the shape the page will have. A picture for the eye alone, as is all of a drag.
 */
@Composable
internal fun DropZone(
    transition: TabSwitcherTransition,
    pull: SwitcherPull,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val accent = if (isPrivate) colors.privateAccent else colors.accent
    val wash = if (isPrivate) colors.privateAccentSubtle else colors.accentSubtle
    val shape = FetchTheme.shapes.card
    val corner = FetchTheme.shapes.radii.card
    Box(
        modifier
            .standsAt { transition.picker?.pageAt(1f)?.boundingRect }
            .clearAndSetSemantics { testTag = TAB_DROP_ZONE_TAG },
    ) {
        Box(
            Modifier
                .matchParentSize()
                .fetchGlassFade { pull.aim.value.coerceIn(0f, 1f) }
                .fetchGlassThick(FetchTheme.glass, shape)
                .drawBehind { drawRoundRect(wash, cornerRadius = CornerRadius(corner.toPx())) },
        )
        Box(
            Modifier.matchParentSize().drawBehind {
                val aim = pull.aim.value.coerceIn(0f, 1f)
                val stroke = ZONE_LINE.toPx()
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(corner.toPx() - stroke / 2),
                    alpha = maxOf(pull.nearness * NEARING_ALPHA, aim),
                    style = Stroke(stroke),
                )
            },
        )
    }
}

/** What letting go would do, on a small pill over the page in hand. */
@Composable
internal fun DropName(
    transition: TabSwitcherTransition,
    pull: SwitcherPull,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val bars = WindowInsets.systemBarsIgnoringVisibility
    Box(
        modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val room = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
                val gap = spacing.sm.toPx()
                val top = bars.getTop(this) + gap
                layout(constraints.maxWidth, constraints.maxHeight) {
                    transition.heldBounds(room)?.let { held ->
                        val side = spacing.gutter.toPx()
                        val most = (room.width - placeable.width - side).coerceAtLeast(side)
                        val x = (held.center.x - placeable.width / 2f).coerceIn(side, most)
                        val y = (held.top - gap - placeable.height).coerceAtLeast(top)
                        placeable.place(x.roundToInt(), y.roundToInt())
                    }
                }
            }.clearAndSetSemantics { testTag = TAB_DROP_NAME_TAG },
    ) {
        Box(
            Modifier
                .matchParentSize()
                .fetchGlassFade { pull.aim.value.coerceIn(0f, 1f) }
                .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.pillInner),
        )
        Row(
            Modifier
                .graphicsLayer { alpha = pull.aim.value.coerceIn(0f, 1f) }
                .padding(horizontal = spacing.md, vertical = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Icon(
                FetchIcons.SplitView,
                contentDescription = null,
                tint = colors.content,
                modifier = Modifier.size(18.dp),
            )
            Text(stringResource(R.string.split_menu), style = FetchTheme.typography.label, color = colors.content)
        }
    }
}

private val ZONE_LINE = 2.dp

/** The outline is there in full only once the page would go there. */
private const val NEARING_ALPHA = 0.5f

const val TAB_DROP_ZONE_TAG = "tab_drop_zone"
const val TAB_DROP_NAME_TAG = "tab_drop_name"
