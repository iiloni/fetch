package org.iloni.fetch.ui.bar

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.ui.icons.FetchIcons

/** A tab as the Expanded tier's strip shows it. */
@Immutable
data class TabStripItem(
    val id: String,
    /** The page's title or host; empty for a new tab. */
    val title: String,
    val isActive: Boolean,
    /** The page's host, for the chip's monogram; empty when the page has none. */
    val host: String = "",
    /** False for the stand-in the bar shows before the tabs are back, which has nothing to close. */
    val closable: Boolean = true,
)

/**
 * How wide each chip in the strip is: the strip's [viewport] shared out between [count]
 * chips [gap] apart, within [min] and [max]. A few tabs get roomy chips; past the point where
 * they would be narrower than [min], the strip scrolls. A chip is never wider than the strip,
 * so the active one's close control stays in view.
 */
internal fun tabChipWidth(
    viewport: Dp,
    count: Int,
    gap: Dp,
    min: Dp = TAB_CHIP_MIN,
    max: Dp = TAB_CHIP_MAX,
): Dp {
    if (count <= 0) return max
    val share = (viewport - gap * (count - 1)) / count
    val width = share.coerceIn(min, max)
    return if (viewport > 0.dp) width.coerceAtMost(viewport) else width
}

/**
 * The narrowest the strip should be: its New tab control, [control] wide, and one chip at its
 * minimum, inside its [inset]. The URL pill gives way to keep it in a narrow row.
 */
internal fun tabStripMinWidth(
    inset: Dp,
    control: Dp,
): Dp = inset * 2 + control + TAB_CHIP_MIN

/**
 * The scroll position, in pixels from the strip's start, that shows the chip at [index]
 * whole, with up to [peekPx] of its neighbors beside it so the strip reads as scrollable;
 * [currentPx] when the chip is in view already. Every chip is [chipPx] wide, [gapPx] apart, in
 * a strip [viewportPx] wide. The list clamps a position past its end.
 */
internal fun stripScrollTarget(
    index: Int,
    chipPx: Int,
    gapPx: Int,
    viewportPx: Int,
    currentPx: Int,
    peekPx: Int,
): Int {
    val start = index * (chipPx + gapPx)
    val end = start + chipPx
    // A peek never pushes the chip itself out of a narrow strip.
    val peek = peekPx.coerceAtMost(((viewportPx - chipPx) / 2).coerceAtLeast(0))
    return when {
        chipPx >= viewportPx -> start
        start - peek < currentPx -> (start - peek).coerceAtLeast(0)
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
    /** A swipe up anywhere on the strip: the tab switcher. */
    val onSwipeUp: () -> Unit,
)

/**
 * The Expanded tier's tab strip (spec: Responsive tiers): thin glass beside the URL pill with
 * the open tabs of the set showing and the new tab control. Regular and private tabs switch
 * in the tab switcher or the menu; the private set shows here in the private accent.
 * Chips share the strip's width until they reach their minimum, then the strip scrolls; it
 * keeps the active tab in view as tabs switch, open and close. Each chip carries its host's
 * monogram, raised in the accent for the active tab. Chips have a close control while they
 * are wide enough, and the active one always does; assistive technology can close any of them.
 *
 * A swipe up anywhere on the strip opens the tab switcher, as on the URL pill: the strip
 * follows the finger with resistance and ticks where releasing commits. A drag that starts
 * sideways stays the list's scroll, and one that goes up never scrolls it or taps a chip.
 *
 * [list] is hoisted so the strip keeps its place while it steps aside (editing, collapsing)
 * and across tier changes. [swipeable] is false while it leaves, so a swipe on the way out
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
) {
    val spacing = FetchTheme.spacing
    val swipes =
        rememberPillSwipeState(hasPrevious = false, hasNext = false, sideways = false) { swipe ->
            if (swipe == PillSwipe.TabSwitcher) actions.onSwipeUp()
        }
    Row(
        modifier =
            modifier
                // Ahead of the list, which would otherwise scroll on a drag that drifts sideways.
                .pillSwipes(swipes, enabled = swipeable, pass = PointerEventPass.Initial)
                .graphicsLayer { translationY = swipes.offsetY }
                .height(spacing.pillHeight)
                .fetchGlass(FetchTheme.glass, FetchTheme.shapes.pill)
                .testTag(TAB_STRIP_TAG)
                .padding(spacing.pillInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val gap = spacing.xs
            val chipWidth = tabChipWidth(maxWidth, tabs.size, gap)
            val closeOnEveryChip = chipWidth >= CLOSE_ON_EVERY_CHIP_FROM
            RevealActiveTab(tabs, list, chipWidth, gap, maxWidth)
            val motion = FetchTheme.motion
            LazyRow(
                state = list,
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(tabs, key = { it.id }) { tab ->
                    TabChip(
                        tab = tab,
                        isPrivate = isPrivate,
                        showClose = tab.closable && (tab.isActive || closeOnEveryChip),
                        actions = actions,
                        modifier =
                            Modifier
                                .width(chipWidth)
                                .animateItem(
                                    fadeInSpec = motion.quick(),
                                    placementSpec = motion.bar(),
                                    fadeOutSpec = motion.quick(),
                                ),
                    )
                }
            }
        }
        PillIconButton(
            icon = FetchIcons.Plus,
            label = stringResource(R.string.tab_new),
            onClick = actions.onNewTab,
            modifier = Modifier.testTag(TAB_STRIP_NEW_TAG),
        )
    }
}

/**
 * Scrolls the strip to keep the active chip in view. When the strip first appears it jumps
 * there; afterwards it moves on the pane spring, so a switch reads as a slide.
 */
@Composable
private fun RevealActiveTab(
    tabs: List<TabStripItem>,
    list: LazyListState,
    chipWidth: Dp,
    gap: Dp,
    viewport: Dp,
) {
    val density = LocalDensity.current
    val motion = FetchTheme.motion
    val activeIndex = tabs.indexOfFirst { it.isActive }
    val shown = remember { RevealState() }
    LaunchedEffect(activeIndex, tabs.size, chipWidth, gap, viewport) {
        if (activeIndex < 0) return@LaunchedEffect
        val chipPx = with(density) { chipWidth.roundToPx() }
        val gapPx = with(density) { gap.roundToPx() }
        val step = chipPx + gapPx
        val current = list.firstVisibleItemIndex * step + list.firstVisibleItemScrollOffset
        val target =
            stripScrollTarget(
                index = activeIndex,
                chipPx = chipPx,
                gapPx = gapPx,
                viewportPx = with(density) { viewport.roundToPx() },
                currentPx = current,
                peekPx = with(density) { REVEAL_PEEK.roundToPx() },
            )
        val animate = shown.once
        shown.once = true
        when {
            target == current -> Unit
            animate -> list.animateScrollBy((target - current).toFloat(), motion.pane())
            else -> list.scrollToItem(target / step, target % step)
        }
    }
}

/** Whether the strip has been placed once since it appeared. Not state: nothing draws from it. */
private class RevealState {
    var once = false
}

/**
 * One tab: a single surface that selects it, so its press and hover cover the whole chip, with
 * the close control as a circular button laid over its trailing end. The title stops short of
 * that button, and its touch target is the full height of the chip.
 */
@Composable
private fun TabChip(
    tab: TabStripItem,
    isPrivate: Boolean,
    showClose: Boolean,
    actions: TabStripActions,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val shape = FetchTheme.shapes.pillInner
    val title = tab.title.ifEmpty { stringResource(R.string.tab_untitled) }
    val closeLabel = stringResource(R.string.tab_close, title)
    val privateLabel = stringResource(R.string.tabs_segment_private)
    Box(
        modifier =
            modifier
                .fillMaxHeight()
                .clip(shape)
                .then(
                    if (tab.isActive) {
                        // Nearly opaque, so the title keeps full contrast over any page.
                        Modifier
                            .background(colors.glassFallbackTint)
                            .border(1.dp, colors.glassBorder, shape)
                    } else {
                        Modifier
                    },
                ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier =
                Modifier
                    .matchParentSize()
                    .clickable(role = Role.Tab) { actions.onSelect(tab.id) }
                    .semantics {
                        selected = tab.isActive
                        // The accent marks the private set to the eye; this, to assistive technology.
                        if (isPrivate) stateDescription = privateLabel
                        // Every tab can be closed, including those whose control is hidden.
                        if (tab.closable) {
                            customActions =
                                listOf(
                                    CustomAccessibilityAction(closeLabel) {
                                        actions.onClose(tab.id)
                                        true
                                    },
                                )
                        }
                    }.padding(start = CHIP_START_PADDING, end = if (showClose) spacing.touchTarget else spacing.md)
                    .testTag(TAB_CHIP_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            TabMonogram(tab, isPrivate)
            Text(
                text = title,
                style = FetchTheme.typography.tabTitle,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showClose) {
            ChipCloseButton(
                label = closeLabel,
                onClick = { actions.onClose(tab.id) },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/**
 * A chip's close control: a touch target the chip's height, whose press and hover show as a
 * circle around the glyph rather than a block of the chip.
 */
@Composable
private fun ChipCloseButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.touchTarget)
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
                .testTag(TAB_CHIP_CLOSE_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(CLOSE_CIRCLE_SIZE)
                    .clip(CircleShape)
                    .indication(interactions, LocalIndication.current),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = FetchIcons.Close,
                contentDescription = label,
                tint = FetchTheme.colors.content,
                modifier = Modifier.size(CLOSE_ICON_SIZE),
            )
        }
    }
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
private val CHIP_START_PADDING = 10.dp
private val MONOGRAM_SIZE = 24.dp
private val CLOSE_CIRCLE_SIZE = 28.dp
private val CLOSE_ICON_SIZE = 16.dp

const val TAB_STRIP_TAG = "tab_strip"
const val TAB_CHIP_TAG = "tab_chip"
const val TAB_CHIP_CLOSE_TAG = "tab_chip_close"
const val TAB_MONOGRAM_TAG = "tab_monogram"
const val TAB_STRIP_NEW_TAG = "tab_strip_new"
