package org.iloni.fetch.ui.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.boundingRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.split.FloatTarget
import org.iloni.fetch.ui.split.PaneArea
import kotlin.math.roundToInt

/** Where a page that a finger takes up from the bar can go besides the switcher ([SwitcherPull.target]). */
internal enum class DropTarget(
    val place: TabPickPlace,
    /** The side of a large screen that it is at, where the tab shown last comes up beside or behind the page by itself. */
    val side: ScreenSide? = null,
) {
    /** The upper half of a phone's screen, with another tab to be chosen for the lower one. */
    Split(TabPickPlace.Pane),

    /** Its top, further up and in the middle: a window over another tab. */
    Float(TabPickPlace.Behind),

    SplitLeft(TabPickPlace.Pane, ScreenSide.Left),
    SplitRight(TabPickPlace.Pane, ScreenSide.Right),
    FloatLeft(TabPickPlace.Behind, ScreenSide.Left),
    FloatRight(TabPickPlace.Behind, ScreenSide.Right),
    ;

    val floats: Boolean get() = place == TabPickPlace.Behind

    companion object {
        fun of(
            place: TabPickPlace,
            side: ScreenSide,
        ): DropTarget = entries.first { it.place == place && it.side == side }
    }
}

/** What the sides of a large screen or a phone on its side, the page [area], can take. */
@Immutable
internal data class SideTargets(
    val area: PaneArea,
    val splits: Boolean,
    val floats: Boolean,
    /** A side is only meant once the finger has gone toward it: where the bar is as wide as a phone's, it begins over one. */
    val needsWayAcross: Boolean = false,
)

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
    LaunchedEffect(pull) {
        snapshotFlow { pull.target?.side != null }.collectLatest { atSide -> if (atSide) pull.takeStills() }
    }
    LaunchedEffect(pull, motion) {
        snapshotFlow { pull.lastTarget }.collectLatest { last ->
            val floats = if (last.floats) 1f else 0f
            // Nothing shows of the last one any more.
            if (pull.aim.value == 0f) {
                pull.floatAim.snapTo(floats)
            } else {
                pull.floatAim.animateTo(floats, motion.quick(FetchMotion.FRACTION_THRESHOLD))
            }
        }
    }
}

/**
 * The places that the page would go to: the outline of the upper half as the finger nears it and, once over that, a small
 * one inside it to float at. The one that letting go would take the page to is thick glass, in the shape the page will have,
 * and the other steps back. A picture for the eye alone, as is all of a drag.
 */
@Composable
internal fun DropZones(
    transition: TabSwitcherTransition,
    pull: SwitcherPull,
    isPrivate: Boolean,
) {
    fun aim() = pull.aim.value.coerceIn(0f, 1f)

    fun floats() = pull.floatAim.value.coerceIn(0f, 1f)

    fun placeFor(target: DropTarget) = transition.placeFor(target)
    pull.sides?.let {
        SideZones(transition, pull, it, isPrivate)
        return
    }
    Box(Modifier.fillMaxSize()) {
        DropZone(
            isPrivate = isPrivate,
            corner = FetchTheme.shapes.radii.card,
            glass = { aim() * (1f - floats()) },
            line = { maxOf(pull.nearness * NEARING_ALPHA, aim()) * (1f - floats() * aim() * (1f - OTHER_ALPHA)) },
            modifier =
                Modifier
                    .standsAt { placeFor(DropTarget.Split) }
                    .clearAndSetSemantics { testTag = TAB_DROP_ZONE_TAG },
        )
        if (pull.floatWidth <= 0f) return@Box
        val (gap, height) = with(LocalDensity.current) { FetchTheme.spacing.lg.toPx() to FLOAT_ZONE_HEIGHT.toPx() }
        DropZone(
            isPrivate = isPrivate,
            corner = FetchTheme.shapes.radii.dockedSheet,
            glass = { aim() * floats() },
            line = { aim() * (OTHER_ALPHA + (1f - OTHER_ALPHA) * floats()) },
            modifier =
                Modifier
                    .standsAt {
                        placeFor(DropTarget.Float)?.let { window ->
                            val width = pull.floatWidth * FLOAT_ZONE_WIDTH
                            val at = Offset(window.center.x - width / 2, window.top + gap)
                            lerp(Rect(at, Size(width, height)), window, floats())
                        }
                    }.clearAndSetSemantics { testTag = TAB_DROP_FLOAT_TAG },
        )
    }
}

private fun TabSwitcherTransition.placeFor(target: DropTarget): Rect? =
    picker?.pageFor?.invoke(target.place, target.side ?: ScreenSide.Left, 1f)?.boundingRect

/** Those at the sides: all of them show as the finger comes up, and the others step back for the one it is over. */
@Composable
private fun SideZones(
    transition: TabSwitcherTransition,
    pull: SwitcherPull,
    sides: SideTargets,
    isPrivate: Boolean,
) {
    Box(Modifier.fillMaxSize()) {
        for (target in DropTarget.entries) {
            if (target.side == null || !(if (target.floats) sides.floats else sides.splits)) continue
            key(target) { SideZone(transition, pull, sides.area, target, target.side, isPrivate) }
        }
    }
}

@Composable
private fun SideZone(
    transition: TabSwitcherTransition,
    pull: SwitcherPull,
    area: PaneArea,
    target: DropTarget,
    side: ScreenSide,
    isPrivate: Boolean,
) {
    val motion = FetchTheme.motion
    val armed = remember { Animatable(0f) }
    val back = remember { Animatable(0f) }
    LaunchedEffect(pull, motion) {
        // Let go of, they fade as they are.
        snapshotFlow { pull.target to pull.isHeld }.filter { it.second }.collectLatest { (now, _) ->
            launch {
                armed.animateTo(if (now == target) 1f else 0f, motion.bar(FetchMotion.FRACTION_THRESHOLD))
            }
            launch {
                val stepsBack = now != null && now != target
                back.animateTo(if (stepsBack) 1f else 0f, motion.quick(FetchMotion.FRACTION_THRESHOLD))
            }
        }
    }

    fun shown() = maxOf(pull.nearness, pull.aim.value.coerceIn(0f, 1f)) * (1f - back.value * (1f - OTHER_ALPHA))
    if (target.floats) {
        FloatTarget(
            side = side,
            area = area,
            window = { transition.placeFor(target) ?: Rect.Zero },
            isPrivate = isPrivate,
            tag = sideTargetTag(target),
            shown = ::shown,
            grown = armed::value,
        )
    } else {
        DropZone(
            isPrivate = isPrivate,
            corner = FetchTheme.shapes.radii.card,
            glass = { shown() * armed.value.coerceIn(0f, 1f) },
            line = { shown() * (NEARING_ALPHA + (1f - NEARING_ALPHA) * armed.value) },
            modifier =
                Modifier
                    .standsAt { transition.placeFor(target) }
                    .clearAndSetSemantics { testTag = sideTargetTag(target) },
        )
    }
}

internal fun sideTargetTag(target: DropTarget) = "tab_drop_${target.name}"

/** One of them: how much there is of its [glass] and of its [line] is read while drawing. */
@Composable
private fun DropZone(
    isPrivate: Boolean,
    corner: Dp,
    glass: () -> Float,
    line: () -> Float,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val accent = if (isPrivate) colors.privateAccent else colors.accent
    val wash = if (isPrivate) colors.privateAccentSubtle else colors.accentSubtle
    val shape = remember(corner) { RoundedCornerShape(corner) }
    Box(modifier) {
        Box(
            Modifier
                .matchParentSize()
                .fetchGlassFade(glass)
                .fetchGlassThick(FetchTheme.glass, shape)
                .drawBehind { drawRoundRect(wash, cornerRadius = CornerRadius(corner.toPx())) },
        )
        Box(
            Modifier.matchParentSize().drawBehind {
                val stroke = ZONE_LINE.toPx()
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(corner.toPx() - stroke / 2),
                    alpha = line().coerceIn(0f, 1f),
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
            val floats = pull.lastTarget.floats
            Icon(
                if (floats) FetchIcons.FloatingWindow else FetchIcons.SplitView,
                contentDescription = null,
                tint = colors.content,
                modifier = Modifier.size(18.dp),
            )
            Text(
                stringResource(if (floats) R.string.floating_window else R.string.split_menu),
                style = FetchTheme.typography.label,
                color = colors.content,
            )
        }
    }
}

private val ZONE_LINE = 2.dp

/** The outline is there in full only once the page would go there. */
private const val NEARING_ALPHA = 0.5f

/** How much is left of a target while the finger is over the other one. */
private const val OTHER_ALPHA = 0.3f

/** The one to float at, until the finger is over it: a share of the screen's width, and how high. */
private const val FLOAT_ZONE_WIDTH = 0.56f
private val FLOAT_ZONE_HEIGHT = 96.dp

const val TAB_DROP_ZONE_TAG = "tab_drop_zone"
const val TAB_DROP_FLOAT_TAG = "tab_drop_float"
const val TAB_DROP_NAME_TAG = "tab_drop_name"
