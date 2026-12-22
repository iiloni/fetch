package org.iloni.fetch.ui.bar

import android.graphics.BlurMaskFilter
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchGlassMode
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.ui.FaviconPlate
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.rememberFavicon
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
 * The narrowest the strip should be: its New tab control, [control] wide, the feather the chips
 * slip under it through, and one chip at its minimum, inside its [inset]. The URL pill gives
 * way to keep it in a narrow row.
 */
internal fun tabStripMinWidth(
    inset: Dp,
    control: Dp,
): Dp = inset * 2 + control + NEW_TAB_FEATHER + TAB_CHIP_MIN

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
    /** Ends the split view on screen; both of its tabs stay open. */
    val onExitSplit: () -> Unit = {},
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
 * A swipe up anywhere on the strip opens the tab switcher, as on the URL pill: the strip
 * follows the finger with resistance and ticks where releasing commits. A drag that starts
 * sideways stays the list's scroll, and one that goes up never scrolls it or taps a chip.
 *
 * Press and hold lifts a tab out of the strip, to be dragged to a side of the screen ([lift]); its chip
 * leaves an empty place until it is let go over a side, or is back.
 *
 * [list] is hoisted so the strip keeps its place while it steps aside (editing, collapsing)
 * and across tier changes. [face], when given, records what is on the strip's glass, for the
 * tab switcher to show while the bar lends it the strip. [swipeable] is false while it leaves, so a swipe on the way out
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
) {
    val spacing = FetchTheme.spacing
    val swipes =
        rememberPillSwipeState(hasPrevious = false, hasNext = false, sideways = false) { swipe ->
            if (swipe == PillSwipe.TabSwitcher) actions.onSwipeUp()
        }
    val endZone = spacing.touchTarget + NEW_TAB_FEATHER
    Box(
        modifier =
            modifier
                // First of all: once a tab is lifted, nothing else in the strip follows the finger.
                .tabLifting(lift, list, tabs, spacing.pillInset, endZone, enabled = swipeable)
                // Ahead of the list, which would otherwise scroll on a drag that drifts sideways.
                .pillSwipes(swipes, enabled = swipeable, pass = PointerEventPass.Initial)
                .graphicsLayer { translationY = swipes.offsetY }
                .height(spacing.pillHeight)
                .fetchGlass(FetchTheme.glass, FetchTheme.shapes.pill)
                .then(if (face != null) Modifier.recordingInto(face) else Modifier)
                .testTag(TAB_STRIP_TAG),
    ) {
        val chips = rememberGraphicsLayer()
        BoxWithConstraints(Modifier.fillMaxSize().padding(spacing.pillInset)) {
            val gap = spacing.xs
            // The list runs under the new tab button to the strip's end; chips are sized for,
            // and kept in view within, the part of it clear of the button and its feather.
            val viewport = (maxWidth - endZone).coerceAtLeast(0.dp)
            val chipWidth = tabChipWidth(viewport, tabs.size, gap)
            val closeOnEveryChip = chipWidth >= CLOSE_ON_EVERY_CHIP_FROM
            RevealActiveTab(tabs, list, chipWidth, gap, viewport)
            val motion = FetchTheme.motion
            val indicator = rememberActiveIndicator(tabs, isPrivate, chipWidth, gap)
            // Behind the chips, so their titles stay sharp over it as it passes.
            ActiveLens(list = list, indicator = indicator, modifier = Modifier.matchParentSize())
            LazyRow(
                state = list,
                modifier = Modifier.fillMaxSize().fadeUnder(chips, endZone).activeIndicator(list, indicator),
                contentPadding = PaddingValues(end = endZone),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(tabs, key = { it.id }) { tab ->
                    TabChip(
                        tab = tab,
                        isPrivate = isPrivate,
                        showEnd = tab.closable && (tab.isActive || tab.inSplit || closeOnEveryChip),
                        actions = actions,
                        lift = lift,
                        modifier =
                            Modifier
                                .width(chipWidth)
                                .graphicsLayer { alpha = lift?.chipAlpha(tab.id) ?: 1f }
                                .animateItem(
                                    fadeInSpec = motion.quick(),
                                    placementSpec = motion.bar(),
                                    fadeOutSpec = motion.quick(),
                                ),
                    )
                }
            }
        }
        if (FetchTheme.glass.mode != FetchGlassMode.Solid) {
            // Out to the strip's own edges and corners, not the inset the chips sit in, so the
            // blur fills the strip's end rather than floating in a box inside it.
            BlurredEnd(
                chips = chips,
                list = list,
                inset = spacing.pillInset,
                modifier = Modifier.align(Alignment.CenterEnd).width(endZone + spacing.pillInset).fillMaxHeight(),
            )
        }
        NewTabButton(actions.onNewTab, Modifier.align(Alignment.CenterEnd).padding(end = spacing.pillInset))
    }
}

/**
 * The active tab's backing, in pixels from the start of the list's content (so scrolling never
 * moves it), and how wide a chip is. A switch slides it from the old tab to the new one on the
 * bar spring, as a segmented control's thumb moves, and the chips' own placement shares that
 * spring as tabs open and close around it. While it slides it lifts ([lift] toward 1),
 * swollen and shadowed behind the chips, and settles back into the quieter backing once it
 * stops.
 */
private class ActiveIndicator(
    val position: State<Float>,
    val lift: State<Float>,
    val chipPx: Int,
    val stepPx: Int,
    val active: Boolean,
    val fill: Color,
    val wash: Color,
    val border: Color,
    val lensHighlight: Color,
    val lensShadow: Color,
    val radius: Dp,
    val reach: Dp,
) {
    /** Where the backing's start edge stands in a list [width] wide, scrolled as [list] is. */
    fun left(
        list: LazyListState,
        width: Float,
        direction: LayoutDirection,
    ): Float {
        val scrolled = list.firstVisibleItemIndex * stepPx + list.firstVisibleItemScrollOffset
        val fromStart = position.value - scrolled
        return if (direction == LayoutDirection.Ltr) fromStart else width - fromStart - chipPx
    }
}

@Composable
private fun rememberActiveIndicator(
    tabs: List<TabStripItem>,
    isPrivate: Boolean,
    chipWidth: Dp,
    gap: Dp,
): ActiveIndicator {
    val density = LocalDensity.current
    val motion = FetchTheme.motion
    val colors = FetchTheme.colors
    val chipPx = with(density) { chipWidth.roundToPx() }
    val stepPx = chipPx + with(density) { gap.roundToPx() }
    val index = tabs.indexOfFirst { it.isActive }
    val target = (index.coerceAtLeast(0) * stepPx).toFloat()
    val position = animateFloatAsState(target, motion.bar(), label = "activeTab")
    val latestTarget by rememberUpdatedState(target)
    val latestStep by rememberUpdatedState(stepPx)
    // Settling as soon as it is nearly there, rather than through the spring's last few pixels.
    val moving by remember { derivedStateOf { abs(position.value - latestTarget) > latestStep * SETTLE_FRACTION } }
    val lift = animateFloatAsState(if (moving) 1f else 0f, motion.quick(), label = "activeLens")
    return ActiveIndicator(
        position = position,
        lift = lift,
        chipPx = chipPx,
        stepPx = stepPx,
        active = index >= 0,
        fill = colors.glassFallbackTint,
        wash = if (isPrivate) colors.privateAccentSubtle else colors.accentSubtle,
        border = colors.glassBorder,
        lensHighlight = colors.glassHighlight,
        lensShadow = colors.glassShadow,
        radius = FetchTheme.shapes.radii.pillInner,
        reach = FetchTheme.spacing.pillInset,
    )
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
        val chip = Size(indicator.chipPx.toFloat(), size.height)
        onDrawBehind {
            if (!indicator.active) return@onDrawBehind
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
                    right = left + indicator.chipPx + swell,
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
 * Draws the chips as usual, recording them into [chips] for [BlurredEnd], and fades them out
 * across the feather before the strip's last [endZone], so none is cut off at a hard edge.
 */
private fun Modifier.fadeUnder(
    chips: GraphicsLayer,
    endZone: Dp,
): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val mask = endFeather(size.width, layoutDirection, endZone.toPx(), NEW_TAB_FEATHER.toPx(), fadeIn = false)
            onDrawWithContent {
                chips.record { this@onDrawWithContent.drawContent() }
                drawLayer(chips)
                drawRect(mask, blendMode = BlendMode.DstIn)
            }
        }

/**
 * The chips under the strip's end, blurred and feathering in where [fadeUnder] fades them out:
 * a chip scrolling toward the new tab button softens into the glass and passes under it. It
 * spans the strip's end to its outer edges, clipped to the strip's end corners, and [chips]
 * (recorded [inset] inside the strip) is drawn where the chips really are.
 */
@Composable
private fun BlurredEnd(
    chips: GraphicsLayer,
    list: LazyListState,
    inset: Dp,
    modifier: Modifier = Modifier,
) {
    val corner = FetchTheme.shapes.radii.pill
    val end = RoundedCornerShape(topEnd = corner, bottomEnd = corner)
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
                    // The recording spans the whole list, which ends [inset] before this box does.
                    val pad = inset.toPx()
                    val shift = if (layoutDirection == LayoutDirection.Ltr) size.width - pad - chips.size.width else pad
                    translate(left = shift, top = pad) { drawLayer(chips) }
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
 * the close control (or out of split view, in one) as a circular button laid over its trailing end. The title stops short of
 * that button, and its touch target is the full height of the chip.
 */
@Composable
private fun TabChip(
    tab: TabStripItem,
    isPrivate: Boolean,
    showEnd: Boolean,
    actions: TabStripActions,
    modifier: Modifier = Modifier,
    lift: TabLift? = null,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val shape = FetchTheme.shapes.pillInner
    val title = tab.title.ifEmpty { stringResource(R.string.tab_untitled) }
    val closeLabel = stringResource(R.string.tab_close, title)
    val privateLabel = stringResource(R.string.tabs_segment_private)
    val splitLabel = stringResource(R.string.split_tab_state)
    val openLeft = stringResource(R.string.split_open_left)
    val openRight = stringResource(R.string.split_open_right)
    val offersSides = tab.closable && lift?.offersSides == true
    val exitLabel = stringResource(R.string.split_exit)
    Box(
        modifier =
            modifier
                .fillMaxHeight()
                // The active tab's backing is the strip's, which slides between tabs.
                .clip(shape),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier =
                Modifier
                    .matchParentSize()
                    // No press tint: the backing sliding to the tab is the answer to the tap.
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        role = Role.Tab,
                    ) { actions.onSelect(tab.id) }
                    .semantics {
                        selected = tab.isActive
                        // The accent marks the private set to the eye; this, to assistive technology.
                        val states = listOfNotNull(privateLabel.takeIf { isPrivate }, splitLabel.takeIf { tab.inSplit })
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
                                }
                        }
                    }.padding(start = CHIP_START_PADDING, end = if (showEnd) spacing.touchTarget else spacing.md)
                    .testTag(TAB_CHIP_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            TabIcon(tab, isPrivate)
            Text(
                text = title,
                style = FetchTheme.typography.tabTitle,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showEnd) {
            ChipEndButton(
                exitsSplit = tab.inSplit,
                label = if (tab.inSplit) exitLabel else closeLabel,
                onClick = { if (tab.inSplit) actions.onExitSplit() else actions.onClose(tab.id) },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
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
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier =
            modifier
                .size(FetchTheme.spacing.touchTarget)
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label }
                .testTag(if (exitsSplit) TAB_CHIP_EXIT_SPLIT_TAG else TAB_CHIP_CLOSE_TAG),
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
}

/** The site's own icon, ringed in the accent for the active tab, or the tab's monogram. */
@Composable
private fun TabIcon(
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
private val CHIP_START_PADDING = 10.dp
private val MONOGRAM_SIZE = 24.dp
private val ACTIVE_RING = 2.dp
private val CLOSE_CIRCLE_SIZE = 28.dp
private val CLOSE_ICON_SIZE = 16.dp
private val EXIT_ICON_SIZE = 18.dp

const val TAB_STRIP_TAG = "tab_strip"
const val TAB_CHIP_TAG = "tab_chip"
const val TAB_CHIP_CLOSE_TAG = "tab_chip_close"
const val TAB_CHIP_EXIT_SPLIT_TAG = "tab_chip_exit_split"
const val TAB_MONOGRAM_TAG = "tab_monogram"
const val TAB_STRIP_NEW_TAG = "tab_strip_new"
