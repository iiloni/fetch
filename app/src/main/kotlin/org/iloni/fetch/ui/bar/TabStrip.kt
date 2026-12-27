package org.iloni.fetch.ui.bar

import android.graphics.BlurMaskFilter
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.offset
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.browser.ScreenSide
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchGlassMode
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.ui.FaviconPlate
import org.iloni.fetch.ui.floating.floatingBadge
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.rememberFavicon
import org.iloni.fetch.ui.tabs.GROUP_TAG_PADDING
import org.iloni.fetch.ui.tabs.GroupTag
import org.iloni.fetch.ui.tabs.fill
import org.iloni.fetch.ui.tabs.groupTitle
import kotlin.math.abs

/** A tab as the Expanded tier's strip shows it. */
@Immutable
data class TabStripItem(
    val id: String,
    /** The page's title or host; empty for a new tab. */
    val title: String,
    val isActive: Boolean,
    /** The page's host, for the chip's monogram; empty when the page has none. */
    val host: String = "",
    /** The page's address, for its site's icon. */
    val url: String = "",
    /** False for the stand-in the bar shows before the tabs are back, which has nothing to close. */
    val closable: Boolean = true,
    /** Whether its page is on screen in one of the split view's panes. */
    val inSplit: Boolean = false,
    /** Whether its page has a window of its own, which may be parked. */
    val isFloating: Boolean = false,
    /** Whether its page is what a floating tab's window stands over, though that has the focus. */
    val isOnStage: Boolean = false,
    /** The group it is in, if any. */
    val group: TabStripGroup? = null,
    /** Before all others of its set, and not closed along with them. */
    val isPinned: Boolean = false,
    /** Shows only its site's icon, as pinned tabs do unless the user wants their titles. */
    val asIcon: Boolean = false,
)

/** A tab group as the strip labels it. */
@Immutable
data class TabStripGroup(
    val id: String,
    /** Empty for a group without a name. */
    val name: String,
    val color: TabGroupColor,
    val isCollapsed: Boolean,
    /** How many tabs it has, those folded away too. */
    val count: Int,
)

/** Whether it stays in sight in a group that is folded away. */
private val TabStripItem.staysInSight: Boolean get() = isActive || inSplit || isFloating || isOnStage

/** What the strip lists, in order. */
internal sealed interface StripEntry {
    /** The tab's own id for a chip; a label's matches no tab, so holding one lifts none out. */
    val key: String

    /** The group it belongs to, if any. */
    val group: TabStripGroup?

    data class Label(
        override val group: TabStripGroup,
    ) : StripEntry {
        override val key: String get() = "group:${group.id}"
    }

    data class Chip(
        val tab: TabStripItem,
    ) : StripEntry {
        override val key: String get() = tab.id
        override val group: TabStripGroup? get() = tab.group
    }
}

/** [tabs] after the labels of their groups. A collapsed group shows only its tabs on screen, and one parked in a window. */
internal fun stripEntries(tabs: List<TabStripItem>): List<StripEntry> =
    buildList {
        var current: String? = null
        for (tab in tabs) {
            val group = tab.group
            if (group != null && group.id != current) add(StripEntry.Label(group))
            current = group?.id
            if (group?.isCollapsed != true || tab.staysInSight) add(StripEntry.Chip(tab))
        }
    }

/**
 * How wide each chip in the strip is: the strip's [viewport] shared out between [count]
 * chips [gap] apart, within [min] and [max]. A few tabs get roomy chips; past the point where
 * they would be narrower than [min], the strip scrolls. A chip is never wider than the strip,
 * so the active one's close control stays in view. The groups' labels and the tabs shown as icons have
 * [taken] some of the strip.
 */
internal fun tabChipWidth(
    viewport: Dp,
    count: Int,
    gap: Dp,
    min: Dp = TAB_CHIP_MIN,
    max: Dp = TAB_CHIP_MAX,
    taken: Dp = 0.dp,
): Dp {
    if (count <= 0) return max
    val share = (viewport - taken - gap * (count - 1)) / count
    val width = share.coerceIn(min, max)
    return if (viewport > 0.dp) width.coerceAtMost(viewport) else width
}

/** How wide the chip of a pinned tab shown [asIcon][TabStripItem.asIcon] is: a touch target, and one more for the way out of split view. */
internal fun iconChipWidth(
    tab: TabStripItem,
    touchTarget: Dp,
): Dp = if (chipShowsEnd(tab, touchTarget)) ICON_CHIP_START + MONOGRAM_SIZE + touchTarget else touchTarget

/**
 * The narrowest the strip should be: its New tab control, [control] wide, the feather the chips
 * slip under it through, and one chip at its minimum, inside its [inset]. The URL pill gives
 * way to keep it in a narrow row.
 */
internal fun tabStripMinWidth(
    inset: Dp,
    control: Dp,
): Dp = inset * 2 + control + NEW_TAB_FEATHER + TAB_CHIP_MIN

/**
 * The scroll position, in pixels from the strip's start, that shows the chip [startPx] from there and
 * [chipPx] wide whole, with up to [peekPx] of its neighbors beside it so the strip reads as scrollable;
 * [currentPx] when the chip is in view already in the strip, [viewportPx] wide. The list clamps a
 * position past its end.
 */
internal fun stripScrollTarget(
    startPx: Int,
    chipPx: Int,
    viewportPx: Int,
    currentPx: Int,
    peekPx: Int,
): Int {
    val end = startPx + chipPx
    // A peek never pushes the chip itself out of a narrow strip.
    val peek = peekPx.coerceAtMost(((viewportPx - chipPx) / 2).coerceAtLeast(0))
    return when {
        chipPx >= viewportPx -> startPx
        startPx - peek < currentPx -> (startPx - peek).coerceAtLeast(0)
        end + peek > currentPx + viewportPx -> end + peek - viewportPx
        else -> currentPx
    }
}

/** What the strip asks of the browser. */
@Immutable
internal data class TabStripActions(
    val onSelect: (String) -> Unit,
    val onClose: (String) -> Unit,
    val onNewTab: () -> Unit,
    /** A swipe up anywhere on the strip; null while that is off. */
    val onSwipeUp: (() -> Unit)?,
    /** The same swipe with the finger kept there; null while that is off. */
    val onSwipeUpHold: (() -> Unit)? = null,
    /** A swipe down anywhere on the strip; null while that is off. */
    val onSwipeDown: (() -> Unit)? = null,
    /** Goes with a swipe up instead, whenever it can. */
    val upFollower: SwipeUpFollower? = null,
    /** Ends the split view on screen; both of its tabs stay open. */
    val onExitSplit: () -> Unit = {},
    /** Has a tab's page stand in a window at that side; null where there is no room for one. */
    val onFloat: ((tabId: String, side: ScreenSide) -> Unit)? = null,
    /** Folds a group away, or unfolds it. */
    val onToggleGroup: (groupId: String) -> Unit = {},
    /** Opens a group's name and color. */
    val onEditGroup: (groupId: String) -> Unit = {},
    /** Pins a tab, or has a pinned one be an ordinary one again. */
    val onPin: (tabId: String, pin: Boolean) -> Unit = { _, _ -> },
)

/**
 * The Expanded tier's tab strip (spec: Responsive tiers): thin glass beside the URL pill with
 * the open tabs of the set showing and the new tab control. Regular and private tabs switch
 * in the tab switcher; the private set shows here in the private accent.
 * Chips share the strip's width until they reach their minimum, then the strip scrolls; it
 * keeps the active tab in view as tabs switch, open and close. Each chip carries its site's
 * icon, or its host's monogram without one, raised in the accent for the active tab. Chips have a close control while they
 * are wide enough, and the active one always does; assistive technology can close any of them. The two
 * tabs of a split view have a control that ends it in that place instead, which marks them as a pair.
 * The new tab control is a bare plus over the strip's end, and chips scrolling toward it
 * slip under it through a feathered blur rather than being cut off at a hard edge.
 *
 * A tab group's chips stand after its label, on one tint of its color. A tap on the label folds them away,
 * all but the tabs on screen, and holding it opens the group's name and color.
 *
 * Pinned tabs stand first. They have only their site's icon, unless the user wants their titles there too, which a pin
 * then goes before. They scroll along with the rest, so many of them never fill a narrow strip for good.
 *
 * A swipe up anywhere on the strip opens the tab switcher, or what the user chose, as on the URL pill, and so does one that is held: the strip
 * follows the finger with resistance and ticks where releasing commits. A drag that starts
 * sideways stays the list's scroll, and one that goes up never scrolls it or taps a chip.
 * A swipe down is taken the same way while the user has a use for it.
 *
 * Press and hold lifts a tab out of the strip, to be dragged to a side of the screen ([lift]); its chip
 * leaves an empty place until it is let go over a side, or is back. Let go where it was held, its menu opens
 * ([StripTabMenu]).
 *
 * [list] is hoisted so the strip keeps its place while it steps aside (editing, collapsing)
 * and across tier changes. [face], when given, records what is on the strip's glass, for the
 * tab switcher to show while the bar lends it the strip. [onCard] lays it on the bar's card of two rows,
 * whose glass and swipe up it shares, rather than on glass of its own. [swipeable] is false while it leaves, so a swipe on the way out
 * cannot open the switcher over whatever replaced it.
 */
@Composable
internal fun TabStrip(
    tabs: List<TabStripItem>,
    isPrivate: Boolean,
    actions: TabStripActions,
    list: LazyListState,
    modifier: Modifier = Modifier,
    swipeable: Boolean = true,
    face: GraphicsLayer? = null,
    lift: TabLift? = null,
    onCard: Boolean = false,
) {
    val spacing = FetchTheme.spacing
    val swipes =
        rememberPillSwipeState(
            sideways = PillDragUse.Left,
            upward =
                if (actions.onSwipeUp != null ||
                    actions.onSwipeUpHold != null
                ) {
                    PillDragUse.Swipes
                } else {
                    PillDragUse.Left
                },
            downward = if (actions.onSwipeDown != null) PillDragUse.Swipes else PillDragUse.Left,
            hasUp = actions.onSwipeUp != null,
            hasUpHold = actions.onSwipeUpHold != null,
            upFollower = actions.upFollower,
        ) { swipe ->
            when (swipe) {
                PillSwipe.Up -> actions.onSwipeUp?.invoke()
                PillSwipe.UpHold -> actions.onSwipeUpHold?.invoke()
                PillSwipe.Down -> actions.onSwipeDown?.invoke()
                else -> Unit
            }
        }
    val endZone = spacing.touchTarget + NEW_TAB_FEATHER
    // In line with the address's field under it, on a card.
    val side = if (onCard) spacing.barInset(BarForm.TwoRows) else spacing.pillInset
    Box(
        modifier =
            modifier
                // First of all: once a tab is lifted, nothing else in the strip follows the finger.
                .tabLifting(lift, list, tabs, side, spacing.pillInset, endZone, spacing.xs, enabled = swipeable)
                // Ahead of the list, which would otherwise scroll on a drag that drifts sideways.
                .pillSwipes(swipes, enabled = swipeable && !onCard, pass = PointerEventPass.Initial)
                .graphicsLayer { translationY = swipes.offsetY }
                .height(spacing.pillHeight)
                .then(if (onCard) Modifier else Modifier.fetchGlass(FetchTheme.glass, FetchTheme.shapes.pill))
                .then(if (face != null) Modifier.recordingInto(face) else Modifier)
                .testTag(TAB_STRIP_TAG),
    ) {
        val chips = rememberGraphicsLayer()
        val tints = rememberGraphicsLayer()
        val hasGroups = tabs.any { it.group != null }
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = side, vertical = spacing.pillInset)) {
            val gap = spacing.xs
            // The list runs under the new tab button to the strip's end; chips are sized for,
            // and kept in view within, the part of it clear of the button and its feather.
            val viewport = (maxWidth - endZone).coerceAtLeast(0.dp)
            val entries = remember(tabs) { stripEntries(tabs) }
            val labels = groupLabelWidths(entries)
            // Those as wide as what they show; the other chips share what they leave.
            val fixed =
                remember(entries, labels, spacing) {
                    labels +
                        entries.filterIsInstance<StripEntry.Chip>().filter { it.tab.asIcon }.associate {
                            it.key to iconChipWidth(it.tab, spacing.touchTarget)
                        }
                }
            val chipWidth =
                tabChipWidth(
                    viewport = viewport,
                    count = entries.size - fixed.size,
                    gap = gap,
                    taken = fixed.values.fold(0.dp) { taken, width -> taken + width + gap },
                )
            val density = LocalDensity.current
            val gapPx = with(density) { gap.roundToPx() }
            val places =
                remember(entries, fixed, chipWidth, gapPx, density) {
                    with(density) {
                        entries.map { SizedEntry(it, (fixed[it.key] ?: chipWidth).roundToPx() + gapPx) }
                    }
                }
            val strip = rememberStripMove(places, gapPx)
            val active =
                strip.slots.indexOfFirst {
                    !it.isLeaving && it.entry is StripEntry.Chip &&
                        it.entry.tab.isActive
                }
            KeepAtStart(strip.slots.firstOrNull()?.key, list)
            RevealActiveTab(tabs, active, list, strip, viewport)
            val indicator = rememberActiveIndicator(active, isPrivate, strip)
            val corners = FetchTheme.shapes.pillInner
            // Behind everything, the active tab's backing too.
            if (hasGroups) {
                GroupTints(
                    list = list,
                    strip = strip,
                    modifier = Modifier.matchParentSize().fadeUnder(tints, endZone, corners),
                )
            }
            // Behind the chips, so their titles stay sharp over it as it passes.
            ActiveLens(list = list, indicator = indicator, modifier = Modifier.matchParentSize())
            val chipFloor = min(TAB_CHIP_MIN, chipWidth)
            LazyRow(
                state = list,
                modifier = Modifier.fillMaxSize().fadeUnder(chips, endZone, corners).activeIndicator(list, indicator),
                // Every entry brings the gap after it.
                contentPadding = PaddingValues(end = endZone - gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(
                    strip.slots,
                    key = { _, it -> it.key },
                    contentType = { _, it -> it.entry::class },
                ) { index, slot ->
                    when (val entry = slot.entry) {
                        is StripEntry.Label -> {
                            GroupLabel(
                                group = entry.group,
                                onToggle = { actions.onToggleGroup(entry.group.id) },
                                onEdit = { actions.onEditGroup(entry.group.id) },
                                enabled = !slot.isLeaving,
                                modifier =
                                    Modifier.stripSlot(strip, index, floor = labels[entry.key] ?: TAB_CHIP_MIN) {
                                        strip.alpha(index)
                                    },
                            )
                        }

                        is StripEntry.Chip -> {
                            val tab = entry.tab
                            TabChip(
                                tab = tab,
                                isPrivate = isPrivate,
                                showEnd = chipShowsEnd(tab, chipWidth),
                                actions = actions,
                                lift = lift,
                                enabled = !slot.isLeaving,
                                modifier =
                                    Modifier.stripSlot(strip, index, floor = fixed[entry.key] ?: chipFloor) {
                                        strip.alpha(index) * (lift?.chipAlpha(tab.id) ?: 1f)
                                    },
                            )
                        }
                    }
                }
            }
        }
        if (FetchTheme.glass.mode != FetchGlassMode.Solid) {
            // Out to the strip's own edges and corners, not the inset the chips sit in, so the
            // blur fills the strip's end rather than floating in a box inside it.
            BlurredEnd(
                layers = if (hasGroups) listOf(tints, chips) else listOf(chips),
                list = list,
                side = side,
                top = spacing.pillInset,
                bottomCorner = if (onCard) 0.dp else FetchTheme.shapes.radii.pill,
                modifier = Modifier.align(Alignment.CenterEnd).width(endZone + side).fillMaxHeight(),
            )
        }
        NewTabButton(actions.onNewTab, Modifier.align(Alignment.CenterEnd).padding(end = side))
    }
}

/**
 * An entry's room in the strip: as wide as [strip] has it now, with the gap after it. Its content is
 * never laid out narrower than [floor]; it is cut to what room there is instead, so a tab that comes or
 * goes is uncovered or covered whole rather than squeezed.
 */
private fun Modifier.stripSlot(
    strip: StripMove,
    index: Int,
    floor: Dp,
    alpha: () -> Float,
): Modifier =
    layout { measurable, constraints ->
        val width = strip.layout.width(index)
        val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        layout(strip.layout.extents[index], placeable.height) { placeable.placeRelative(0, 0) }
    }.graphicsLayer {
        this.alpha = alpha()
        clip = true
    }.layout { measurable, constraints ->
        val content = maxOf(constraints.maxWidth, floor.roundToPx())
        val placeable = measurable.measure(constraints.copy(minWidth = content, maxWidth = content))
        layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(0, 0) }
    }

/**
 * The tints behind the strip's tab groups: one shape for each, from its label to the end of its last
 * chip, which grows and shrinks with them as [strip] moves.
 */
@Composable
private fun GroupTints(
    list: LazyListState,
    strip: StripMove,
    modifier: Modifier = Modifier,
) {
    val spans = remember(strip) { groupSpans(strip.slots) }
    val colors = FetchTheme.colors.groups
    val fills = spans.map { colors.tint(it.group.color.fill) }
    val corner = FetchTheme.shapes.radii.pillInner
    Box(
        modifier.drawBehind {
            val layout = strip.layout
            val scrolled = layout.scrolled(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
            spans.forEachIndexed { index, span ->
                val start = layout.start(span.first) - scrolled
                val width = (layout.start(span.last + 1) - layout.gapPx - layout.start(span.first)).toFloat()
                if (width <= 0f) return@forEachIndexed
                drawRoundRect(
                    color = fills[index],
                    topLeft =
                        Offset(
                            if (layoutDirection ==
                                LayoutDirection.Ltr
                            ) {
                                start.toFloat()
                            } else {
                                size.width - start - width
                            },
                            0f,
                        ),
                    size = Size(width, size.height),
                    cornerRadius = CornerRadius(corner.toPx()),
                    // It comes and goes with its label.
                    alpha = strip.alpha(span.first),
                )
            }
        },
    )
}

/**
 * The active tab's backing: over its chip's room in [strip], whatever that is at the moment, and
 * [slide] away from it after a switch, which takes it from the old tab to the new one on the bar spring,
 * as a segmented control's thumb moves. While it slides it lifts ([lift] toward 1), swollen and
 * shadowed behind the chips, and settles back into the quieter backing once it stops.
 */
private class ActiveIndicator(
    val strip: StripMove,
    /** The active tab's place among the strip's slots, or -1. */
    val index: Int,
    val slide: ActiveSlide,
    val lift: State<Float>,
    val fill: Color,
    val wash: Color,
    val border: Color,
    val lensHighlight: Color,
    val lensShadow: Color,
    val radius: Dp,
    val reach: Dp,
) {
    val active: Boolean get() = index >= 0

    /** Its start edge, from the start of the list's content, so scrolling never moves it. */
    val position: Float get() = strip.layout.start(index) + slide.offset.value

    val width: Float get() = (strip.layout.width(index) + slide.stretch.value).coerceAtLeast(0f)

    /** Where the backing's left edge stands in a list [room] wide, scrolled as [list] is. */
    fun left(
        list: LazyListState,
        room: Float,
        direction: LayoutDirection,
    ): Float {
        val fromStart = position - strip.layout.scrolled(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        return if (direction == LayoutDirection.Ltr) fromStart else room - fromStart - width
    }
}

/** How far the backing still is from the active tab's chip, and how much wider than it, both on their way to 0. */
private class ActiveSlide(
    offset: Float = 0f,
    stretch: Float = 0f,
    val velocity: Float = 0f,
) {
    val offset = Animatable(offset)
    val stretch = Animatable(stretch)
}

/** The backing last shown. Not state: only the next slide asks. */
private class LastIndicator {
    var indicator: ActiveIndicator? = null
}

@Composable
private fun rememberActiveIndicator(
    index: Int,
    isPrivate: Boolean,
    strip: StripMove,
): ActiveIndicator {
    val motion = FetchTheme.motion
    val colors = FetchTheme.colors
    val last = remember { LastIndicator() }
    val slide =
        remember(strip.slots.getOrNull(index)?.key) {
            Snapshot.withoutReadObservation {
                val from = last.indicator?.takeIf { it.active }
                // From a tab that is no longer in the strip in any way, it is simply there.
                if (from == null || index < 0 || strip.slots.none { it.key == from.strip.slots[from.index].key }) {
                    ActiveSlide()
                } else {
                    ActiveSlide(
                        offset = from.position - strip.layout.start(index),
                        stretch = from.width - strip.layout.width(index),
                        velocity = from.slide.offset.velocity,
                    )
                }
            }
        }
    LaunchedEffect(slide) {
        launch { slide.offset.animateTo(0f, motion.bar(), slide.velocity) }
        launch { slide.stretch.animateTo(0f, motion.bar()) }
    }
    val chipPx = strip.settled.extents.getOrElse(index) { 0 }
    // Settling as soon as it is nearly there, rather than through the spring's last few pixels.
    val moving by remember(slide, chipPx) { derivedStateOf { abs(slide.offset.value) > chipPx * SETTLE_FRACTION } }
    val lift = animateFloatAsState(if (moving) 1f else 0f, motion.quick(), label = "activeLens")
    val indicator =
        ActiveIndicator(
            strip = strip,
            index = index,
            slide = slide,
            lift = lift,
            fill = colors.glassFallbackTint,
            wash = if (isPrivate) colors.privateAccentSubtle else colors.accentSubtle,
            border = colors.glassBorder,
            lensHighlight = colors.glassHighlight,
            lensShadow = colors.glassShadow,
            radius = FetchTheme.shapes.radii.pillInner,
            reach = FetchTheme.spacing.pillInset,
        )
    SideEffect { last.indicator = indicator }
    return indicator
}

/**
 * The active tab's backing at rest, behind the chips: nearly opaque, so the title over it keeps
 * full contrast over any page, and washed in the accent. One backing for the strip rather than
 * one per chip, so it can slide.
 */
private fun Modifier.activeIndicator(
    list: LazyListState,
    indicator: ActiveIndicator,
): Modifier =
    drawWithCache {
        val radius = CornerRadius(indicator.radius.toPx())
        val stroke = Stroke(1.dp.toPx())
        onDrawBehind {
            if (!indicator.active) return@onDrawBehind
            val chip = Size(indicator.width, size.height)
            if (chip.width <= stroke.width) return@onDrawBehind
            translate(left = indicator.left(list, size.width, layoutDirection)) {
                drawRoundRect(indicator.fill, size = chip, cornerRadius = radius)
                drawRoundRect(indicator.wash, size = chip, cornerRadius = radius)
                // Inside the chip's edge, as a border on it would be.
                val inset = stroke.width / 2
                drawRoundRect(
                    indicator.border,
                    topLeft = Offset(inset, inset),
                    size = Size(chip.width - stroke.width, chip.height - stroke.width),
                    cornerRadius = CornerRadius(radius.x - inset),
                    style = stroke,
                )
            }
        }
    }

/** The active tab's color in the strip, over a tab carried out of it, as much as [share] says. Read while drawing. */
@Composable
internal fun Modifier.activeBacking(
    isPrivate: Boolean,
    share: () -> Float,
): Modifier {
    val colors = FetchTheme.colors
    val fill = colors.glassFallbackTint
    val wash = if (isPrivate) colors.privateAccentSubtle else colors.accentSubtle
    return drawBehind {
        val alpha = share()
        drawRect(fill, alpha = alpha)
        drawRect(wash, alpha = alpha)
    }
}

/**
 * The backing while it slides: lifted off the strip behind the chips, swelling out to the
 * strip's own edge (concentric with it) with a soft shadow, then settling back into the
 * resting backing as it comes to rest.
 */
@Composable
private fun ActiveLens(
    list: LazyListState,
    indicator: ActiveIndicator,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.drawBehind {
            val lift = indicator.lift.value
            if (!indicator.active || lift <= 0f) return@drawBehind
            val swell = indicator.reach.toPx() * lift
            // Faded as a whole, shadow included, as it rises and settles; reaching past this
            // box to the strip's edge and the shadow beyond it.
            val reach = indicator.reach.toPx() + LENS_SHADOW.toPx() * 2
            drawIntoCanvas { canvas ->
                canvas.saveLayer(
                    Rect(-reach, -reach, size.width + reach, size.height + reach),
                    Paint().apply { alpha = lift },
                )
            }
            val left = indicator.left(list, size.width, layoutDirection)
            val lens =
                RoundRect(
                    left = left - swell,
                    top = -swell,
                    right = left + indicator.width + swell,
                    bottom = size.height + swell,
                    cornerRadius = CornerRadius(indicator.radius.toPx() + swell),
                )
            val shape = Path().apply { addRoundRect(lens) }
            // Lifted off the strip: a soft shadow around it, never under its glass.
            clipPath(shape, ClipOp.Difference) {
                drawIntoCanvas { canvas ->
                    val paint =
                        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                            color = indicator.lensShadow.toArgb()
                            maskFilter = BlurMaskFilter(LENS_SHADOW.toPx(), BlurMaskFilter.Blur.NORMAL)
                        }
                    val drop = LENS_SHADOW_DROP.toPx()
                    canvas.nativeCanvas.drawRoundRect(
                        lens.left,
                        lens.top + drop,
                        lens.right,
                        lens.bottom + drop,
                        lens.topLeftCornerRadius.x,
                        lens.topLeftCornerRadius.y,
                        paint,
                    )
                }
            }
            drawPath(shape, indicator.fill)
            drawPath(shape, indicator.wash)
            clipPath(shape) {
                // The specular line along glass's top inside edge.
                drawRect(
                    indicator.lensHighlight,
                    topLeft = Offset(lens.left, lens.top),
                    size = Size(lens.width, 1.dp.toPx()),
                )
            }
            drawPath(shape, indicator.border, style = Stroke(1.dp.toPx()))
            drawIntoCanvas { it.restore() }
        },
    )
}

/**
 * Draws the chips, or what is behind them, as usual, recording them into [layer] for [BlurredEnd], and
 * fades them out across the feather before the strip's last [endZone], so none is cut off at a hard edge. Scrolled
 * past the strip's start, they follow its [corners] rather than ending in square ones.
 */
private fun Modifier.fadeUnder(
    layer: GraphicsLayer,
    endZone: Dp,
    corners: Shape,
): Modifier =
    graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        shape = corners
        clip = true
    }.drawWithCache {
        val mask = endFeather(size.width, layoutDirection, endZone.toPx(), NEW_TAB_FEATHER.toPx(), fadeIn = false)
        onDrawWithContent {
            layer.record { this@onDrawWithContent.drawContent() }
            drawLayer(layer)
            drawRect(mask, blendMode = BlendMode.DstIn)
        }
    }

/**
 * The chips under the strip's end, blurred and feathering in where [fadeUnder] fades them out:
 * a chip scrolling toward the new tab button softens into the glass and passes under it. It
 * spans the strip's end to its outer edges, clipped to the strip's end corners, and its [layers]
 * (recorded [side] and [top] inside the strip) are drawn where the chips really are.
 */
@Composable
private fun BlurredEnd(
    layers: List<GraphicsLayer>,
    list: LazyListState,
    side: Dp,
    top: Dp,
    bottomCorner: Dp,
    modifier: Modifier = Modifier,
) {
    val end = RoundedCornerShape(topEnd = FetchTheme.shapes.radii.pill, bottomEnd = bottomCorner)
    Box(
        modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val mask = endFeather(size.width, layoutDirection, size.width, NEW_TAB_FEATHER.toPx(), fadeIn = true)
                onDrawWithContent {
                    drawContent()
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
            },
    ) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    val radius = NEW_TAB_BLUR.toPx()
                    // Decal: past the chips is clear, never their edge pixels smeared to the box.
                    renderEffect = BlurEffect(radius, radius, TileMode.Decal)
                    shape = end
                    clip = true
                }.drawBehind {
                    // Read so a scroll redraws the blur along with the chips it copies.
                    list.firstVisibleItemIndex
                    list.firstVisibleItemScrollOffset
                    // The recording spans the whole list, which ends [side] before this box does.
                    val pad = side.toPx()
                    for (layer in layers) {
                        val ltr = layoutDirection == LayoutDirection.Ltr
                        val shift = if (ltr) size.width - pad - layer.size.width else pad
                        translate(left = shift, top = top.toPx()) { drawLayer(layer) }
                    }
                },
        )
    }
}

/**
 * A horizontal mask over the last [zone] pixels of a box [width] wide at its end (its right, or
 * its left in a right-to-left [direction]), turning over the first [feather] pixels of that zone with an ease:
 * from opaque to clear ([fadeIn] false, everything before the zone opaque), or from clear to
 * opaque ([fadeIn] true, everything before it clear).
 */
internal fun endFeather(
    width: Float,
    direction: LayoutDirection,
    zone: Float,
    feather: Float,
    fadeIn: Boolean,
): Brush {
    val rtl = direction == LayoutDirection.Rtl
    val start = (width - zone).coerceAtLeast(0f)
    val stops =
        (0..FEATHER_STOPS).map { step ->
            val t = step / FEATHER_STOPS.toFloat()
            val x = (start + feather * t).coerceAtMost(width)
            val eased = EaseInOut.transform(t)
            val alpha = if (fadeIn) eased else 1f - eased
            val fraction = if (width > 0f) x / width else 0f
            (if (rtl) 1f - fraction else fraction) to Color.Black.copy(alpha = alpha)
        }
    val before = Color.Black.copy(alpha = if (fadeIn) 0f else 1f)
    val after = Color.Black.copy(alpha = if (fadeIn) 1f else 0f)
    val all = listOf((if (rtl) 1f else 0f) to before) + stops + listOf((if (rtl) 0f else 1f) to after)
    return Brush.horizontalGradient(*all.sortedBy { it.first }.toTypedArray(), startX = 0f, endX = width)
}

/**
 * New tab: a bare plus at the strip's end with no fill of its own, so it sits in the strip's
 * glass. Its hover and press highlight takes the chips' rounded square, which, inset as they
 * are, follows the strip's curve.
 */
@Composable
private fun NewTabButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.touchTarget)
                .clip(FetchTheme.shapes.pillInner)
                .clickable(role = Role.Button, onClick = onClick)
                .testTag(TAB_STRIP_NEW_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = FetchIcons.Plus,
            contentDescription = stringResource(R.string.tab_new),
            tint = colors.content,
            modifier = Modifier.size(22.dp),
        )
    }
}

/**
 * Scrolls the strip to keep the active chip in view. When the strip first appears it jumps
 * there; afterwards it moves on the pane spring, as the strip's own entries do, so a switch reads as a
 * slide. Folding a group is no reason to: it would carry off the label just tapped.
 */
@Composable
private fun RevealActiveTab(
    tabs: List<TabStripItem>,
    /** The active tab's place among the strip's slots, or -1. */
    active: Int,
    list: LazyListState,
    strip: StripMove,
    viewport: Dp,
) {
    val density = LocalDensity.current
    val motion = FetchTheme.motion
    val shown = remember { RevealState() }
    // One that gets its title back where it stands is wider at once.
    val form = tabs.firstOrNull { it.isActive }?.let { it.asIcon to (it.asIcon && it.inSplit) }
    LaunchedEffect(tabs.indexOfFirst { it.isActive }, tabs.size, form, viewport) {
        if (active < 0) return@LaunchedEffect
        // Where everything will stand once those leaving are gone, which is what stays in view.
        val layout = strip.settled
        val first = list.firstVisibleItemIndex
        val offset = list.firstVisibleItemScrollOffset.coerceAtMost(layout.extents.getOrElse(first) { 0 })
        val current = layout.scrolled(first, offset)
        val target =
            stripScrollTarget(
                startPx = layout.start(active),
                chipPx = layout.width(active),
                viewportPx = with(density) { viewport.roundToPx() },
                currentPx = current,
                peekPx = with(density) { REVEAL_PEEK.roundToPx() },
            )
        val animate = shown.once
        shown.once = true
        when {
            target == current -> Unit
            animate -> list.animateScrollBy((target - current).toFloat(), motion.pane())
            else -> layout.entryAt(target).let { (entry, into) -> list.scrollToItem(entry, into) }
        }
    }
}

/**
 * Keeps a strip that is at its start there as something else comes to stand [first] in it, such as the
 * label of a group its first tab has joined. The list would stay with that tab, and leave the label out of sight.
 */
@Composable
private fun KeepAtStart(
    first: String?,
    list: LazyListState,
) {
    // Before the list is laid out with it, which is when it would look for the tab.
    DisposableEffect(first, list) {
        if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.requestScrollToItem(0)
        onDispose {}
    }
}

/** Whether the strip has been placed once since it appeared. Not state: nothing draws from it. */
private class RevealState {
    var once = false
}

/**
 * How wide each label among [entries] is, by its key: as its text needs, within a touch target and
 * [GROUP_LABEL_MAX].
 */
@Composable
private fun groupLabelWidths(entries: List<StripEntry>): Map<String, Dp> {
    val measurer = rememberTextMeasurer()
    val style = FetchTheme.typography.label
    val density = LocalDensity.current
    val min = FetchTheme.spacing.touchTarget
    return entries.filterIsInstance<StripEntry.Label>().associate { label ->
        val text = labelText(label.group)
        val measured =
            remember(measurer, text, style, density) { measurer.measure(text, style, maxLines = 1).size.width }
        label.key to
            (with(density) { measured.toDp() } + 1.dp + (GROUP_TAG_PADDING + GROUP_LABEL_INSET) * 2)
                .coerceIn(min, GROUP_LABEL_MAX)
    }
}

/** A group's name, with how many tabs it has while they are folded away. */
@Composable
private fun labelText(group: TabStripGroup): String {
    val title = groupTitle(group.name, group.count)
    return if (group.isCollapsed && group.name.isNotEmpty()) {
        stringResource(R.string.tab_group_label_collapsed, title, group.count)
    } else {
        title
    }
}

/** A group's label before its chips, the strip's whole height to touch. */
@Composable
private fun GroupLabel(
    group: TabStripGroup,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptics = FetchTheme.haptics
    val description = stringResource(R.string.tab_group_label, groupTitle(group.name, group.count))
    val folds = stringResource(if (group.isCollapsed) R.string.tab_group_collapsed else R.string.tab_group_expanded)
    Box(
        modifier =
            modifier
                .fillMaxHeight()
                .clip(FetchTheme.shapes.pillInner)
                .combinedClickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel =
                        stringResource(
                            if (group.isCollapsed) R.string.tab_group_expand else R.string.tab_group_collapse,
                        ),
                    onLongClickLabel = stringResource(R.string.tab_group_edit),
                    onLongClick = {
                        haptics.holdArm()
                        onEdit()
                    },
                    hapticFeedbackEnabled = false,
                    onClick = onToggle,
                ).semantics {
                    contentDescription = description
                    stateDescription = folds
                }.testTag(TAB_STRIP_GROUP_TAG),
        contentAlignment = Alignment.Center,
    ) {
        GroupTag(labelText(group), group.color, Modifier.padding(horizontal = GROUP_LABEL_INSET))
    }
}

/**
 * One tab: a single surface that selects it, so its press and hover cover the whole chip, with
 * the close control (or out of split view, in one) as a circular button laid over its trailing end. The title fades out short of
 * that button, giving way as it comes and taking the room back as it goes, and the button's touch target is the full height
 * of the chip. A chip on its way out of the strip is not [enabled].
 */
@Composable
private fun TabChip(
    tab: TabStripItem,
    isPrivate: Boolean,
    showEnd: Boolean,
    actions: TabStripActions,
    modifier: Modifier = Modifier,
    lift: TabLift? = null,
    enabled: Boolean = true,
) {
    val shape = FetchTheme.shapes.pillInner
    val title = tab.title.ifEmpty { stringResource(R.string.tab_untitled) }
    val closeLabel = stringResource(R.string.tab_close, title)
    val privateLabel = stringResource(R.string.tabs_segment_private)
    val splitLabel = stringResource(R.string.split_tab_state)
    val openLeft = stringResource(R.string.split_open_left)
    val openRight = stringResource(R.string.split_open_right)
    val offersSides = tab.closable && lift?.offersSides == true
    val exitLabel = stringResource(R.string.split_exit)
    val floatingLabel = stringResource(R.string.floating_tab_state)
    val floatLeft = stringResource(R.string.floating_open_left)
    val floatRight = stringResource(R.string.floating_open_right)
    // A new tab page has nothing to float.
    val onFloat = actions.onFloat.takeIf { tab.closable && !tab.isFloating && tab.url.isNotEmpty() }
    val pinnedLabel = stringResource(R.string.tab_pinned_state)
    val pinLabel = stringResource(if (tab.isPinned) R.string.tab_unpin else R.string.tab_pin)
    val groupLabel = tab.group?.let { stringResource(R.string.tab_group_in, groupTitle(it.name, it.count)) }
    // One on its way out stays as it was: the room it leaves is no reason for it to gain a button.
    val lastEnd = remember { LastEnd(showEnd) }
    val hasEnd = if (enabled) showEnd else lastEnd.shows
    SideEffect { lastEnd.shows = hasEnd }
    val endShare = animateFloatAsState(if (hasEnd) 1f else 0f, FetchTheme.motion.quick(), label = "chipEnd")
    val endShows by remember { derivedStateOf { endShare.value > 0f } }
    val titleShare = animateFloatAsState(if (tab.asIcon) 0f else 1f, FetchTheme.motion.quick(), label = "chipTitle")
    val titleShows by remember { derivedStateOf { titleShare.value > 0f } }
    Box(
        modifier =
            modifier
                .fillMaxHeight()
                // The active tab's backing is the strip's, which slides between tabs.
                .clip(shape),
        contentAlignment = Alignment.CenterStart,
    ) {
        ChipFace(
            tab = tab,
            isPrivate = isPrivate,
            endShare = { endShare.value },
            titleShare = { titleShare.value },
            showsTitle = !tab.asIcon || titleShows,
            modifier =
                Modifier
                    .matchParentSize()
                    // No press tint: the backing sliding to the tab is the answer to the tap.
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        enabled = enabled,
                        role = Role.Tab,
                    ) { actions.onSelect(tab.id) }
                    .semantics {
                        selected = tab.isActive
                        // Which its title is otherwise.
                        if (tab.asIcon) contentDescription = title
                        // The accent marks the private set to the eye; this, to assistive technology.
                        val states =
                            listOfNotNull(
                                privateLabel.takeIf { isPrivate },
                                pinnedLabel.takeIf { tab.isPinned },
                                splitLabel.takeIf { tab.inSplit },
                                floatingLabel.takeIf { tab.isFloating },
                                groupLabel,
                            )
                        if (states.isNotEmpty()) stateDescription = states.joinToString()
                        // Every tab can be closed, including those whose control is hidden.
                        if (tab.closable) {
                            customActions =
                                buildList {
                                    add(
                                        CustomAccessibilityAction(closeLabel) {
                                            actions.onClose(tab.id)
                                            true
                                        },
                                    )
                                    // What holding the chip opens a menu for.
                                    add(
                                        CustomAccessibilityAction(pinLabel) {
                                            actions.onPin(tab.id, !tab.isPinned)
                                            true
                                        },
                                    )
                                    // What dragging the chip to a side does.
                                    if (offersSides) {
                                        add(
                                            CustomAccessibilityAction(openLeft) {
                                                lift.openBeside(tab, onLeft = true)
                                            },
                                        )
                                        add(
                                            CustomAccessibilityAction(openRight) {
                                                lift.openBeside(tab, onLeft = false)
                                            },
                                        )
                                    }
                                    if (onFloat != null) {
                                        for ((label, side) in listOf(
                                            floatLeft to ScreenSide.Left,
                                            floatRight to ScreenSide.Right,
                                        )) {
                                            add(
                                                CustomAccessibilityAction(label) {
                                                    onFloat(tab.id, side)
                                                    true
                                                },
                                            )
                                        }
                                    }
                                }
                        }
                    }.testTag(TAB_CHIP_TAG),
        )
        if (hasEnd || endShows) {
            ChipEndButton(
                exitsSplit = tab.inSplit,
                label = if (tab.inSplit) exitLabel else closeLabel,
                onClick = { if (tab.inSplit) actions.onExitSplit() else actions.onClose(tab.id) },
                enabled = enabled && showEnd,
                modifier = Modifier.align(Alignment.CenterEnd).graphicsLayer { alpha = endShare.value },
            )
        }
    }
}

/**
 * Whether [tab]'s chip, [width] wide, has a button at its end: to close it, or to end the split view it is in. One that
 * is only an icon has no room for the first, which its menu and the switcher do.
 */
internal fun chipShowsEnd(
    tab: TabStripItem,
    width: Dp,
): Boolean = tab.closable && (tab.inSplit || (!tab.asIcon && (tab.isActive || width >= CLOSE_ON_EVERY_CHIP_FROM)))

/**
 * What a chip shows of its [tab]: the icon and the title, which leaves [endShare] of the end button's room
 * free. A tab lifted out of the strip shows the same, so nothing of it changes as it leaves or comes back. The title
 * shows as far as [titleShare] says, from 0 for a tab that is only an icon to 1.
 */
@Composable
internal fun ChipFace(
    tab: TabStripItem,
    isPrivate: Boolean,
    endShare: () -> Float,
    modifier: Modifier = Modifier,
    titleShare: () -> Float = { 1f },
    showsTitle: Boolean = true,
    start: () -> Dp = { lerp(ICON_CHIP_START, CHIP_START_PADDING, titleShare()) },
) {
    val spacing = FetchTheme.spacing
    Row(
        modifier =
            modifier.layout { measurable, constraints ->
                // Padding that follows the button in and out without composing the chip each frame.
                val before = start().roundToPx()
                val after = lerp(spacing.md, spacing.touchTarget, endShare()).roundToPx()
                val placeable = measurable.measure(constraints.offset(horizontal = -before - after))
                layout(constraints.maxWidth, placeable.height) { placeable.placeRelative(before, 0) }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Box(Modifier.floatingBadge(tab.isFloating)) { TabIcon(tab, isPrivate) }
        if (showsTitle) {
            if (tab.isPinned && !tab.asIcon) {
                Icon(
                    imageVector = FetchIcons.PinFilled,
                    contentDescription = null,
                    tint = FetchTheme.colors.contentMuted,
                    modifier = Modifier.size(PIN_MARK_SIZE).graphicsLayer { alpha = titleShare() },
                )
            }
            ChipTitle(
                tab.title.ifEmpty { stringResource(R.string.tab_untitled) },
                Modifier.graphicsLayer { alpha = titleShare() },
            )
        }
    }
}

/**
 * A tab's title on one line, fading out where its room ends rather than ending in dots, which would jump
 * from letter to letter as the chip is resized.
 */
@Composable
private fun ChipTitle(
    title: String,
    modifier: Modifier = Modifier,
) {
    val cut = remember { TitleCut() }
    Text(
        text = title,
        style = FetchTheme.typography.tabTitle,
        color = FetchTheme.colors.content,
        maxLines = 1,
        softWrap = false,
        onTextLayout = { cut.readsLeft = it.getParagraphDirection(0) == ResolvedTextDirection.Rtl },
        modifier =
            modifier
                .drawWithContent {
                    if (!cut.isCut || size.width <= 0f) {
                        drawContent()
                        return@drawWithContent
                    }
                    val feather = TITLE_FEATHER.toPx().coerceAtMost(size.width)
                    val clear = if (cut.readsLeft) 0f else size.width
                    val solid = if (cut.readsLeft) feather else size.width - feather
                    drawIntoCanvas { it.saveLayer(size.toRect(), Paint()) }
                    clipRect { this@drawWithContent.drawContent() }
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = solid, endX = clear),
                        blendMode = BlendMode.DstIn,
                    )
                    drawIntoCanvas { it.restore() }
                }.layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                    val width = placeable.width.coerceAtMost(constraints.maxWidth)
                    cut.isCut = placeable.width > width
                    // From where the title starts, which is its right when it is read to the left.
                    layout(width, placeable.height) {
                        placeable.place(if (cut.readsLeft) width - placeable.width else 0, 0)
                    }
                },
    )
}

/** Whether a chip had its end button when last shown. Not state: only the chip's way out asks. */
private class LastEnd(
    var shows: Boolean,
)

/** Whether a title is longer than its room, and which way it is read. Set as it is laid out, for drawing. */
private class TitleCut {
    var isCut by mutableStateOf(false)
    var readsLeft by mutableStateOf(false)
}

/**
 * A chip's close control, or in split view the way out of it: a touch target the chip's height, whose
 * press and hover show as a circle around the glyph rather than a block of the chip.
 */
@Composable
private fun ChipEndButton(
    exitsSplit: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.touchTarget)
                .clickable(
                    interactionSource = interactions,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ).semantics { contentDescription = label }
                .testTag(if (exitsSplit) TAB_CHIP_EXIT_SPLIT_TAG else TAB_CHIP_CLOSE_TAG),
        contentAlignment = Alignment.Center,
    ) {
        ChipEndGlyph(exitsSplit, Modifier.clip(CircleShape).indication(interactions, LocalIndication.current))
    }
}

/** What a chip's end button shows, in the circle it is pressed in. */
@Composable
internal fun ChipEndGlyph(
    exitsSplit: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.size(CLOSE_CIRCLE_SIZE), contentAlignment = Alignment.Center) {
        Crossfade(exitsSplit, animationSpec = FetchTheme.motion.quick(), label = "chipEnd") { exits ->
            Icon(
                imageVector = if (exits) FetchIcons.SplitExit else FetchIcons.Close,
                contentDescription = null,
                tint = FetchTheme.colors.content,
                modifier =
                    Modifier
                        .padding(
                            if (exits) 0.dp else 1.dp,
                        ).size(if (exits) EXIT_ICON_SIZE else CLOSE_ICON_SIZE),
            )
        }
    }
}

/** The site's own icon, ringed in the accent for the active tab, or the tab's monogram. */
@Composable
internal fun TabIcon(
    tab: TabStripItem,
    isPrivate: Boolean,
) {
    val icon = rememberFavicon(tab.url, isPrivate)
    if (icon == null) {
        TabMonogram(tab, isPrivate)
        return
    }
    val colors = FetchTheme.colors
    FaviconPlate(
        icon = icon,
        size = MONOGRAM_SIZE,
        ring =
            when {
                !tab.isActive -> colors.glassBorder
                isPrivate -> colors.privateAccent
                else -> colors.accent
            },
        ringWidth = if (tab.isActive) ACTIVE_RING else 1.dp,
    )
}

/**
 * The tab's host initial in a small disc: neutral glass for a tab in the background, the
 * accent (or the private accent) for the active one. A new tab shows the new tab glyph.
 */
@Composable
private fun TabMonogram(
    tab: TabStripItem,
    isPrivate: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val raised = tab.isActive
    val fill =
        when {
            !raised -> colors.glassFallbackTint
            isPrivate -> colors.privateAccent
            else -> colors.accent
        }
    val ink =
        when {
            !raised -> colors.content
            isPrivate -> colors.onPrivateAccent
            else -> colors.onAccent
        }
    Box(
        modifier =
            modifier
                .size(MONOGRAM_SIZE)
                .clip(CircleShape)
                .background(fill)
                .then(if (raised) Modifier else Modifier.border(1.dp, colors.glassBorder, CircleShape))
                .testTag(TAB_MONOGRAM_TAG),
        contentAlignment = Alignment.Center,
    ) {
        val initial = monogramOf(tab)
        if (initial != null) {
            Text(text = initial, style = FetchTheme.typography.caption, color = ink, maxLines = 1)
        } else {
            Icon(
                imageVector = if (isPrivate) FetchIcons.Private else FetchIcons.Plus,
                contentDescription = null,
                tint = ink,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** The first letter or digit of the tab's host, or of its title when it has no host. */
internal fun monogramOf(tab: TabStripItem): String? =
    tab.host
        .ifEmpty { tab.title }
        .firstOrNull { it.isLetterOrDigit() }
        ?.uppercase()

internal val TAB_CHIP_MIN = 120.dp
internal val TAB_CHIP_MAX = 240.dp

/** From this width every chip shows its close control; narrower, only the active one does. */
internal val CLOSE_ON_EVERY_CHIP_FROM = 168.dp
private val REVEAL_PEEK = 32.dp
private val GROUP_LABEL_MAX = 150.dp

/** How long a title takes to fade out where its room ends. */
private val TITLE_FEATHER = 16.dp

/** Between a group's tag and the edge of the tint it lies on. */
private val GROUP_LABEL_INSET = 6.dp

/** How far before the new tab button the chips start to slip under it. */
internal val NEW_TAB_FEATHER = 16.dp

/** The lens's shadow: how soft, and how far below it. */
private val LENS_SHADOW = 6.dp
private val LENS_SHADOW_DROP = 2.dp

/** The backing counts as sliding while it is more than this share of a chip from its tab. */
private const val SETTLE_FRACTION = 1f / 16

/** Enough that a chip's title becomes color alone as it passes under the button. */
private val NEW_TAB_BLUR = 12.dp

/** Enough stops that the eased feather shows no bands. */
private const val FEATHER_STOPS = 8
internal val CHIP_START_PADDING = 10.dp

/** Has the icon in the middle of a chip that shows nothing else. */
internal val ICON_CHIP_START = 12.dp
private val PIN_MARK_SIZE = 14.dp
private val MONOGRAM_SIZE = 24.dp
private val ACTIVE_RING = 2.dp
private val CLOSE_CIRCLE_SIZE = 28.dp
private val CLOSE_ICON_SIZE = 16.dp
private val EXIT_ICON_SIZE = 18.dp

const val TAB_STRIP_TAG = "tab_strip"
const val TAB_CHIP_TAG = "tab_chip"
const val TAB_STRIP_GROUP_TAG = "tab_strip_group"
const val TAB_CHIP_CLOSE_TAG = "tab_chip_close"
const val TAB_CHIP_EXIT_SPLIT_TAG = "tab_chip_exit_split"
const val TAB_MONOGRAM_TAG = "tab_monogram"
const val TAB_STRIP_NEW_TAG = "tab_strip_new"
