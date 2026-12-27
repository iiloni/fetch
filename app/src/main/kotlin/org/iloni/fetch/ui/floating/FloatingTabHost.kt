package org.iloni.fetch.ui.floating

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.HoldTooltipState
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.bar.TabIcon
import org.iloni.fetch.ui.bar.TabStripItem
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.split.PANE_RING
import org.iloni.fetch.ui.window.EdgeWindow
import org.iloni.fetch.ui.window.EdgeWindowSizing
import org.iloni.fetch.ui.window.EdgeWindowState
import org.iloni.fetch.ui.window.draggedBy

/** What the window of a floating tab says of its page. */
internal data class FloatingTabFace(
    val tab: TabStripItem,
    val isPrivate: Boolean,
    /** The bar and Back act on its page. */
    val hasFocus: Boolean,
    /** Whether the page came over an open connection. */
    val isInsecure: Boolean = false,
)

internal class FloatingTabActions(
    val onFocus: () -> Unit,
    val onClose: () -> Unit,
    val onExpand: () -> Unit,
    /** Null where two panes have no room. */
    val onSplit: (() -> Unit)?,
    val onFlip: () -> Unit,
    /** The tab is one among the others again, still open. */
    val onPutBack: () -> Unit,
)

/**
 * The chrome of a floating tab's [window], over its page: the row of controls at its foot, the ring while it has the
 * focus, and the handle while it is parked, [handleShift] from the middle of its edge for that of [beside] or another
 * there. [face] is null without a floating tab; the last one is then on its way out.
 */
@Composable
internal fun FloatingTabHost(
    window: FloatingTabWindow,
    face: FloatingTabFace?,
    actions: FloatingTabActions,
    sizing: EdgeWindowSizing,
    barRoom: Dp,
    overKeyboard: Dp,
    tooltips: HoldTooltipState,
    handleShown: Boolean,
    modifier: Modifier = Modifier,
    handleShift: Dp = 0.dp,
    beside: EdgeWindowState? = null,
) {
    val last = remember(window) { LastFace() }
    if (face != null) last.face = face
    val haptics = FetchTheme.haptics
    val isOut = face != null && !window.edge.park.parked
    LaunchedEffect(face?.tab?.id) { if (isOut) haptics.sheetOpen() }
    BackPreviewSurface(window.back, open = isOut)
    val shown = last.face ?: return
    val name = shown.tab.title.ifEmpty { shown.tab.host }
    EdgeWindow(
        state = window.edge,
        title = stringResource(R.string.floating_tab, name),
        sizing = sizing,
        barRoom = barRoom,
        onClose = actions.onPutBack,
        modifier = modifier,
        handleShown = handleShown,
        handleShift = handleShift,
        beside = beside,
        overKeyboard = overKeyboard,
        foot = FLOATING_ROW,
        pullLabel = stringResource(R.string.floating_bring_back),
        closeLabel = stringResource(R.string.floating_put_back),
        handle = { TabIcon(shown.tab.copy(isActive = false), shown.isPrivate) },
    ) {
        Column(Modifier.fillMaxSize().windowOutline(shown, window.edge)) {
            // The page, which is under this, has its touches.
            Spacer(Modifier.weight(1f))
            if (window.rowHeight > 0f) {
                FloatingTabRow(window, shown, actions, tooltips, Modifier.fillMaxWidth().height(FLOATING_ROW))
            }
        }
    }
}

private class LastFace(
    var face: FloatingTabFace? = null,
)

@Composable
private fun FloatingTabRow(
    window: FloatingTabWindow,
    face: FloatingTabFace,
    actions: FloatingTabActions,
    tooltips: HoldTooltipState,
    modifier: Modifier = Modifier,
) {
    val edge = window.edge
    val isSide = edge.edge.isSide
    val haptics = FetchTheme.haptics
    val round = FetchTheme.shapes.radii.dockedSheet
    val shape = remember(round) { RoundedCornerShape(bottomStart = round, bottomEnd = round) }
    val isShelf by remember(edge) { derivedStateOf { edge.morph > 0f } }
    val outward by animateFloatAsState(edge.edge.outward, FetchTheme.motion.pane(), label = "parkArrow")
    Box(modifier) {
        // On its way to the status bar, the glass is the ParkShelf's and leaves the controls behind. Under the row, not on it:
        // the finger that takes it there keeps what it has hold of.
        if (!isShelf) {
            Spacer(Modifier.fillMaxSize().fetchGlassThick(FetchTheme.glass, shape, castsShadow = false))
        }
        Row(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = (1f - edge.morph * CONTROLS_SOONER).coerceIn(0f, 1f) }
                // At the top all of it is what the window's foot is dragged by; at a side it pushes the window out.
                .draggedBy(if (isSide) edge.park else edge.resizing)
                .consumeTaps()
                .padding(horizontal = FetchTheme.spacing.xs)
                .testTag(FLOATING_ROW_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PillIconButton(
                FetchIcons.Close,
                stringResource(R.string.floating_close),
                actions.onClose,
                Modifier.testTag(FLOATING_CLOSE_TAG),
                shape = CircleShape,
                tooltips = tooltips,
            )
            PillIconButton(
                FetchIcons.ChevronUp,
                stringResource(R.string.floating_park),
                {
                    haptics.pillSnap()
                    edge.park.onPark(true)
                },
                Modifier.rotate(if (isSide) QUARTER * outward else 0f).testTag(FLOATING_PARK_TAG),
                shape = CircleShape,
                tooltips = tooltips,
            )
            FloatingSite(edge, face, actions.onFocus, Modifier.weight(1f).fillMaxHeight())
            if (isSide) {
                PillIconButton(
                    FetchIcons.Swap,
                    stringResource(R.string.floating_other_side),
                    actions.onFlip,
                    Modifier.testTag(FLOATING_FLIP_TAG),
                    shape = CircleShape,
                    tooltips = tooltips,
                )
            }
            PillIconButton(
                FetchIcons.SplitView,
                stringResource(R.string.floating_split),
                {
                    haptics.confirm()
                    actions.onSplit?.invoke()
                },
                Modifier.testTag(FLOATING_SPLIT_TAG),
                enabled = actions.onSplit != null,
                shape = CircleShape,
                tooltips = tooltips,
            )
            PillIconButton(
                FetchIcons.Expand,
                stringResource(R.string.floating_expand),
                {
                    haptics.confirm()
                    actions.onExpand()
                },
                Modifier.testTag(FLOATING_EXPAND_TAG),
                shape = CircleShape,
                tooltips = tooltips,
            )
        }
    }
}

/** Whose page it is, over what the window is resized by at the top. */
@Composable
private fun FloatingSite(
    edge: EdgeWindowState,
    face: FloatingTabFace,
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val isSide = edge.edge.isSide
    val larger = stringResource(if (isSide) R.string.window_wider else R.string.window_taller)
    val smaller = stringResource(if (isSide) R.string.window_narrower else R.string.window_shorter)
    Column(
        modifier
            .clickable(interactionSource = null, indication = null, onClick = onFocus)
            .semantics {
                customActions =
                    listOf(larger to STEP, smaller to -STEP).map { (name, step) ->
                        CustomAccessibilityAction(name) {
                            edge.resizeBy(step)
                            true
                        }
                    }
            }.testTag(FLOATING_SITE_TAG),
        verticalArrangement = Arrangement.spacedBy(spacing.xs, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            TabIcon(face.tab.copy(isActive = face.hasFocus), face.isPrivate)
            if (face.isInsecure) {
                Icon(
                    FetchIcons.LockOpen,
                    contentDescription = stringResource(R.string.bar_not_secure),
                    tint = colors.content,
                    modifier = Modifier.size(MARK),
                )
            }
            Text(
                text = face.tab.host.ifEmpty { face.tab.title },
                style = FetchTheme.typography.label,
                color = colors.content,
                maxLines = 1,
                // The end of a host says whose it is.
                overflow = TextOverflow.StartEllipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (!isSide) {
            Box(
                Modifier
                    .size(GRAB_LENGTH, GRAB_DEPTH)
                    .background(colors.contentMuted.copy(alpha = GRAB_ALPHA), CircleShape),
            )
        }
    }
}

/** The edge around page and row, and over it the ring while the window has the focus, for as long as it has that shape. */
@Composable
private fun Modifier.windowOutline(
    face: FloatingTabFace,
    edge: EdgeWindowState,
): Modifier {
    val colors = FetchTheme.colors
    val round = FetchTheme.shapes.radii.dockedSheet
    val ringColor = if (face.isPrivate) colors.privateAccent else colors.accent
    val ring = animateFloatAsState(if (face.hasFocus) 1f else 0f, FetchTheme.motion.quick(), label = "floatingRing")
    return drawWithContent {
        drawContent()

        fun outline(
            width: Float,
            color: Color,
            alpha: Float,
        ) = drawRoundRect(
            color = color,
            topLeft = Offset(width / 2, width / 2),
            size = Size(size.width - width, size.height - width),
            cornerRadius = CornerRadius(round.toPx() - width / 2),
            alpha = alpha,
            style = Stroke(width),
        )
        val whole = (1f - edge.morph * OUTLINE_SOONER).coerceIn(0f, 1f)
        outline(1.dp.toPx(), colors.border, whole)
        if (ring.value > 0f) outline(PANE_RING.toPx(), ringColor, ring.value.coerceIn(0f, 1f) * whole)
    }
}

private val GRAB_LENGTH = 36.dp
private val GRAB_DEPTH = 4.dp
private const val GRAB_ALPHA = 0.5f
private val MARK = 16.dp
private const val QUARTER = 90f

/** How much sooner than the row is the status bar's glass its controls, and the outline of the window, have faded. */
private const val CONTROLS_SOONER = 2f
private const val OUTLINE_SOONER = 4f

/** What one step of assistive technology makes of its size, of the room there is. */
private const val STEP = 0.15f

const val FLOATING_ROW_TAG = "floating_row"
const val FLOATING_SITE_TAG = "floating_site"
const val FLOATING_CLOSE_TAG = "floating_close"
const val FLOATING_PARK_TAG = "floating_park"
const val FLOATING_FLIP_TAG = "floating_flip"
const val FLOATING_SPLIT_TAG = "floating_split"
const val FLOATING_EXPAND_TAG = "floating_expand"
