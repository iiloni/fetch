package org.iloni.fetch.ui.browser

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchGroupColors
import org.iloni.fetch.core.design.FetchPopover
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.GLASS_GROUP_INSET
import org.iloni.fetch.ui.GlassGroupItemShape
import org.iloni.fetch.ui.GlassGroupUpright
import org.iloni.fetch.ui.HoldTooltipState
import org.iloni.fetch.ui.bar.BarAnchor
import org.iloni.fetch.ui.bar.GestureAction
import org.iloni.fetch.ui.bar.TabCountBadge
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.glassGroup
import org.iloni.fetch.ui.glassPress
import org.iloni.fetch.ui.holdToName
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.dissolvingEdges
import kotlin.math.roundToInt

/** One row of the overflow menu. */
data class MenuItem(
    val label: String,
    val icon: ImageVector?,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    /** A switch's state, shown with a check when on; null for plain actions. */
    val checked: Boolean? = null,
    val tag: String? = null,
    /** A second line, such as where a setting's value comes from. On a tile it is only read out. */
    val detail: String? = null,
    /** A shorter name for a tile, whose place says the rest. */
    val shortLabel: String = label,
    /** Its name as one of [MenuBlock.Icons] on a narrow screen, or beside the switches. */
    val tightLabel: String = shortLabel,
    /** What one of [MenuBlock.Switches] has for a second line, in a few words. */
    val state: String? = null,
    /** The color of its own that one of [MenuBlock.Tiles] is washed in. */
    val hue: ((FetchGroupColors) -> Color)? = null,
    /** Drawn in the accent, as what one of [MenuBlock.Icons] opens is open. */
    val active: Boolean = false,
)

/** Items of the overflow menu that are laid out alike. */
@Immutable
sealed interface MenuBlock {
    val items: List<MenuItem>

    /** One under the other, each as wide as the menu, with room for a [MenuItem.detail]. */
    @Immutable
    data class Rows(
        override val items: List<MenuItem>,
    ) : MenuBlock

    /** Abreast in one [glassGroup]: switches, each with its [MenuItem.state] under its name where there is one. */
    @Immutable
    data class Switches(
        override val items: List<MenuItem>,
    ) : MenuBlock

    /** Abreast straight on the glass, each an icon over its name. */
    @Immutable
    data class Icons(
        override val items: List<MenuItem>,
    ) : MenuBlock

    /** Abreast, each a tile washed in its [MenuItem.hue]. */
    @Immutable
    data class Tiles(
        override val items: List<MenuItem>,
    ) : MenuBlock
}

/** How an [OverflowMenu] is laid out. */
enum class MenuLayout {
    /** A narrow list, whatever its blocks, with a line between groups. */
    List,

    /**
     * Wide, each block as it asks, with room between them. Where the text is too large for that it is a wide
     * [List]. It opens at its end, where the thumb is, should it need to scroll.
     */
    Grid,
}

/** What acts on the same thing, set apart from the menu's other groups. */
@Immutable
data class MenuGroup(
    val blocks: List<MenuBlock>,
) {
    constructor(vararg blocks: MenuBlock) : this(blocks.toList())
}

/** How many tabs are open in the mode showing. */
@Immutable
data class TabCount(
    val tabs: Int,
    val isPrivate: Boolean,
)

/** One of the icon buttons along the top or the foot of the overflow menu. */
data class MenuAction(
    /** Read out, and shown while the button is held where it has no caption. */
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    /** Drawn in the accent, e.g. the star of a page that is bookmarked. */
    val active: Boolean = false,
    val tag: String? = null,
    /** Its caption, along the top. */
    val shortLabel: String = label,
    /** In place of the icon, the bar's own tab count. */
    val tabCount: TabCount? = null,
)

/**
 * The bar's overflow menu: thick glass over the page, just above the bar's pill ([anchor]),
 * its end lined up with the pill's end, where the menu button is, in either tier and on
 * either side of the Expanded row. Without an anchor it sits above the bar on [side]. A row
 * of icon [actions] on the page sits on top of the [groups], which scroll when the window is too short
 * for all of them, and another of icons alone at its [foot], each naming itself in [tooltips] while held.
 * Whatever is in it shows a tap as [glassPress] does. The menu stands on the bar, so what is at its end has
 * the same place however much is above it. Drawn in the screen's own tree so its glass can blur the page. A tap
 * outside closes it.
 *
 * It grows out of the menu button and shrinks back into it with [popover]; compose it while that
 * is present. On its way out it is only a picture of the menu: it keeps the items, state and place
 * it had, whatever the tapped row changes, it takes no action and accessibility no longer sees
 * it. Taps on it go nowhere, so a hurried second tap on a row never lands on the page behind,
 * while the rest of the screen answers at once.
 */
@Composable
fun OverflowMenu(
    groups: List<MenuGroup>,
    side: UrlPillSide,
    popover: FetchPopover,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    actions: List<MenuAction> = emptyList(),
    foot: List<MenuAction> = emptyList(),
    tooltips: HoldTooltipState = remember { HoldTooltipState() },
    anchor: BarAnchor? = null,
    title: String = stringResource(R.string.bar_menu),
    /** The bar's button it opens from. */
    button: (BarAnchor) -> Rect = BarAnchor::menuButton,
    tag: String = MENU_TAG,
    arrangement: MenuLayout = MenuLayout.List,
) {
    val spacing = FetchTheme.spacing
    val insets = WindowInsets.safeDrawing
    // Where this layer sits in the root, which the anchor's bounds are measured in.
    val origin = remember { mutableStateOf(Offset.Zero) }
    val open = popover.isOpen
    val last = remember { LastMenu() }
    val wide = arrangement == MenuLayout.Grid
    val flat = wide && isFlat()
    val room = roomFor(if (flat) FLAT_WIDTH else GRID_WIDTH)
    val grid = wide && room >= GRID_ROOM
    val snug = room < SNUG_ROOM
    val icons =
        groups.maxOfOrNull { group -> group.blocks.maxOf { if (it is MenuBlock.Icons) it.items.size else 0 } } ?: 0
    // More than a line has room for are on two, with room for their names.
    val tight = flat || room < NAMES_ROOM || icons in (FLAT_ICONS + 1)..LINE_ICONS
    val scroll = rememberScrollState(if (wide) Int.MAX_VALUE else 0)
    if (open) {
        last.groups = groups
        last.actions = actions
        last.foot = foot
    }
    // Where the menu button is along the menu's bottom edge, as a fraction of the menu's width.
    val buttonFraction = remember { mutableFloatStateOf(if (side == UrlPillSide.Left) 0f else 1f) }
    Box(modifier = modifier.fillMaxSize().onPlaced { origin.value = it.positionInRoot() }) {
        if (open) DismissScrim(onDismiss)
        Column(
            modifier =
                Modifier
                    .layout { measurable, constraints ->
                        val gutter = spacing.gutter.roundToPx()
                        val left = insets.getLeft(this, layoutDirection) + gutter
                        val right = constraints.maxWidth - insets.getRight(this, layoutDirection) - gutter
                        val top = insets.getTop(this) + gutter
                        // Read here, in layout, so the menu follows the pill without recomposing.
                        // Closing, it stays put: the pill may be off to edit an address or find.
                        if (open) last.pill = anchor?.bounds?.takeUnless { it.isEmpty }?.translate(-origin.value)
                        if (open) last.button = anchor?.let(button)?.takeUnless { it.isEmpty }?.translate(-origin.value)
                        val pill = last.pill
                        val from = last.button
                        val bottom =
                            if (pill != null) {
                                pill.top.roundToInt() - spacing.pillMargin.roundToPx()
                            } else {
                                constraints.maxHeight - insets.getBottom(this) -
                                    (spacing.pillHeight + spacing.pillMargin * 2).roundToPx()
                            }
                        val menu =
                            measurable.measure(
                                Constraints(
                                    maxWidth = (right - left).coerceAtLeast(0),
                                    maxHeight = (bottom - top).coerceAtLeast(0),
                                ),
                            )
                        // Its edge over the button's, out to the pill's own where the button is at an end of it,
                        // and spreading toward the pill's middle.
                        val inset = spacing.pillInset.toPx()
                        val x =
                            when {
                                pill == null && side == UrlPillSide.Left -> left
                                pill == null -> right - menu.width
                                from == null -> pill.right.roundToInt() - menu.width
                                from.center.x < pill.center.x -> (from.left - inset).roundToInt()
                                else -> (from.right + inset).roundToInt() - menu.width
                            }.coerceIn(left, (right - menu.width).coerceAtLeast(left))
                        if (pill != null && from != null && menu.width > 0) {
                            buttonFraction.floatValue = ((from.center.x - x) / menu.width).coerceIn(0f, 1f)
                        }
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            menu.place(x, (bottom - menu.height).coerceAtLeast(top))
                        }
                    }.fetchPopover(popover) { TransformOrigin(buttonFraction.floatValue, 1f) }
                    .width(
                        if (flat) {
                            FLAT_WIDTH
                        } else if (wide) {
                            GRID_WIDTH
                        } else {
                            LIST_WIDTH
                        },
                    ).fetchGlassThick(
                        FetchTheme.glass,
                        if (wide) FetchTheme.shapes.dockedSheet else FetchTheme.shapes.sheet,
                    ).consumeTaps()
                    .testTag(tag)
                    .then(
                        if (open) Modifier.semantics { paneTitle = title } else Modifier.clearAndSetSemantics {},
                    ),
        ) {
            CompositionLocalProvider(LocalIndication provides glassPress()) {
                val inset = if (snug) spacing.sm else GRID_INSET
                if (last.actions.isNotEmpty()) {
                    MenuActions(
                        last.actions,
                        tooltips,
                        captioned = grid,
                        snug,
                        live = open,
                        // Six of them need all of the narrowest menu for their touch targets.
                        (if (snug) Modifier else Modifier.padding(horizontal = inset))
                            .padding(top = spacing.sm, bottom = spacing.xs),
                    )
                    HorizontalDivider(
                        Modifier.padding(horizontal = if (grid) inset else 0.dp),
                        color = FetchTheme.colors.glassBorder,
                    )
                }
                Column(
                    modifier =
                        Modifier
                            .weight(1f, fill = false)
                            // What there is no room for shows as more to come, not cut off in the middle.
                            .dissolvingEdges(scroll)
                            .verticalScroll(scroll),
                ) {
                    if (grid) {
                        MenuGrid(last.groups, flat, snug, tight, live = open, inset)
                    } else {
                        MenuList(last.groups, live = open)
                    }
                }
                if (last.foot.isNotEmpty()) {
                    HorizontalDivider(
                        Modifier.padding(horizontal = if (grid) inset else 0.dp),
                        color = FetchTheme.colors.glassBorder,
                    )
                    MenuActions(
                        last.foot,
                        tooltips,
                        captioned = false,
                        snug,
                        live = open,
                        // Six icons without words need all of the narrowest menu for their touch targets.
                        Modifier.padding(horizontal = if (snug) 0.dp else inset, vertical = spacing.xs),
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuList(
    groups: List<MenuGroup>,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        groups.forEachIndexed { index, group ->
            if (index > 0) HorizontalDivider(color = FetchTheme.colors.glassBorder)
            Column(Modifier.padding(vertical = FetchTheme.spacing.xs)) {
                group.blocks.forEach { block -> block.items.forEach { MenuRow(it, live) } }
            }
        }
    }
}

/**
 * [isFlat] has two lines, all but the tiles on one of them if there is room, and those no taller than it. [isSnug] is where everything spends less on the
 * room around its words, and [isTight] where the icons have shorter ones.
 */
@Composable
private fun MenuGrid(
    groups: List<MenuGroup>,
    isFlat: Boolean,
    isSnug: Boolean,
    isTight: Boolean,
    live: Boolean,
    /** From the menu's sides. */
    inset: Dp,
    modifier: Modifier = Modifier,
) {
    val blocks = groups.flatMap { it.blocks }.filter { it.items.isNotEmpty() }
    val lines =
        if (isFlat) {
            val (tiles, rest) = blocks.partition { it is MenuBlock.Tiles }
            val (icons, others) = blocks.partition { it is MenuBlock.Icons }
            // Six icons leave the switches' names no room, which the tiles do.
            if (icons.sumOf { it.items.size } > FLAT_ICONS) {
                listOf(icons, others).filter { it.isNotEmpty() }
            } else {
                listOf(rest, tiles).filter { it.isNotEmpty() }
            }
        } else {
            blocks
                .flatMap {
                    if (it is MenuBlock.Icons && it.items.size > LINE_ICONS) {
                        it.items.chunked((it.items.size + 1) / 2).map(MenuBlock::Icons)
                    } else {
                        listOf(it)
                    }
                }.map { listOf(it) }
        }
    val gap = Arrangement.spacedBy(FetchTheme.spacing.sm)
    val ends = if (isFlat) FetchTheme.spacing.sm else GRID_INSET
    Column(modifier.padding(vertical = ends), verticalArrangement = gap) {
        lines.forEach { line ->
            // The more icons, the more of what the switches beside them have they need.
            val icons = if (isFlat) line.sumOf { if (it is MenuBlock.Icons) it.items.size else 0 } else 0
            val isFull = icons >= 4
            val share =
                when {
                    icons > 4 -> FULL_SWITCHES_SHARE
                    isFull -> TIGHT_SWITCHES_SHARE
                    else -> SWITCHES_SHARE
                }
            // Six of them need all of a narrow menu for their names and touch targets.
            val isWhole = !isFlat && line.all { it is MenuBlock.Icons && it.items.size > FLAT_ICONS }
            Row(
                Modifier
                    .padding(horizontal = if (isWhole) 0.dp else inset)
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = gap,
            ) {
                line.forEach {
                    // Beside icons over their names, switches have theirs next to them.
                    val width = Modifier.weight(if (it is MenuBlock.Switches) share else 1f).fillMaxHeight()
                    if (it is MenuBlock.Icons) {
                        MenuIconRow(it.items, isSnug, isTight, live, width)
                    } else {
                        MenuBlockRow(it, isFlat, isSnug || (isFull && it is MenuBlock.Switches), live, width)
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuBlockRow(
    block: MenuBlock,
    isFlat: Boolean,
    isSnug: Boolean,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    val isGroup = block is MenuBlock.Switches
    Row(
        modifier = if (isGroup) modifier.glassGroup().padding(GLASS_GROUP_INSET) else modifier,
        horizontalArrangement = Arrangement.spacedBy(if (isGroup) 0.dp else FetchTheme.spacing.sm),
    ) {
        val cell = Modifier.weight(1f).fillMaxHeight()
        block.items.forEachIndexed { index, it ->
            if (isGroup && index > 0) GlassGroupUpright()
            when (block) {
                is MenuBlock.Switches -> MenuSwitch(it, isSnug, live, cell)
                is MenuBlock.Tiles -> MenuTile(it, isFlat, isSnug, live, cell)
                is MenuBlock.Icons, is MenuBlock.Rows -> MenuIcon(it, isSnug, live, cell)
            }
        }
    }
}

/**
 * Icons over their names, each as wide as the others where every name fits that, and otherwise with what the shorter names
 * leave over.
 */
@Composable
private fun MenuIconRow(
    items: List<MenuItem>,
    isSnug: Boolean,
    isTight: Boolean,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    val target = FetchTheme.spacing.touchTarget
    Layout(
        content = {
            items.forEach { MenuIcon(if (isTight) it.copy(shortLabel = it.tightLabel) else it, isSnug, live) }
        },
        modifier = modifier,
    ) { cells, constraints ->
        val needs =
            cells.map {
                maxOf(it.maxIntrinsicWidth(Constraints.Infinity) + NAMES_APART.roundToPx(), target.roundToPx())
            }
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else needs.sum()
        val widths = shareWidth(width, needs, least = target.roundToPx())
        val height =
            maxOf(
                constraints.minHeight,
                cells.zip(widths) { cell, own -> cell.minIntrinsicHeight(own) }.maxOrNull() ?: 0,
            )
        val placed = cells.zip(widths) { cell, own -> cell.measure(Constraints.fixed(own, height)) }
        layout(width, height) {
            var x = 0
            placed.forEach {
                it.placeRelative(x, 0)
                x += it.width
            }
        }
    }
}

/**
 * [width] for cells that need [needs]: evenly if that is enough for each, else with only what is left over shared evenly.
 * Where there is too little, each still has the [least] if that is possible at all, and more in proportion to its need.
 */
internal fun shareWidth(
    width: Int,
    needs: List<Int>,
    least: Int = 0,
): List<Int> {
    if (needs.isEmpty()) return emptyList()
    val even = width / needs.size
    if (needs.all { it <= even }) return needs.map { even }
    val all = needs.sum()
    if (all <= width) return needs.map { it + (width - all) / needs.size }
    val floor = minOf(least, even)
    val more = all - floor * needs.size
    return needs.map { floor + (it - floor) * (width - floor * needs.size) / more }
}

/** What the menu last showed while open. A plain holder, not state: it only follows the menu. */
private class LastMenu {
    var groups: List<MenuGroup> = emptyList()
    var actions: List<MenuAction> = emptyList()
    var foot: List<MenuAction> = emptyList()
    var pill: Rect? = null
    var button: Rect? = null
}

/** How wide a menu of [width] is next to its text: at twice the text size, half as wide. */
@Composable
private fun roomFor(width: Dp): Dp =
    minOf(width, windowSize().width - FetchTheme.spacing.gutter * 2) / LocalDensity.current.fontScale

/** Whether the window has the width for a menu of half the rows, and not the height for one of them all. */
@Composable
private fun isFlat(): Boolean = windowSize().height < FLAT_WINDOW && roomFor(FLAT_WIDTH) >= FLAT_WIDTH

@Composable
private fun windowSize(): DpSize {
    val window = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { DpSize(window.width.toDp(), window.height.toDp()) }
}

/** A row of icon buttons, [captioned] or else named in [tooltips] while held. */
@Composable
private fun MenuActions(
    actions: List<MenuAction>,
    tooltips: HoldTooltipState,
    captioned: Boolean,
    isSnug: Boolean,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth()) {
        actions.forEach { action ->
            val button = Modifier.weight(1f)
            val press = remember { MutableInteractionSource() }
            MenuActionFace(
                action,
                captioned,
                isSnug,
                if (captioned) {
                    // The press is drawn apart, in its shape, which would cut off a word that is wider.
                    button.clickable(press, null, live && action.enabled, role = Role.Button, onClick = action.onClick)
                } else {
                    button.clip(FetchTheme.shapes.control).namedWhileHeld(action, tooltips, live)
                },
                press = press.takeIf { captioned },
            )
        }
    }
}

/** A dimmed button names itself too: without a caption nothing else says what it is. */
@Composable
private fun Modifier.namedWhileHeld(
    action: MenuAction,
    tooltips: HoldTooltipState,
    live: Boolean,
): Modifier {
    val onlyNamed = live && !action.enabled
    return holdToName(
        tooltips,
        action.label,
        enabled = live && action.enabled,
        hold = if (onlyNamed) GestureAction(label = null, done = action.label) {} else null,
        onClick = action.onClick,
    ).then(if (onlyNamed) Modifier.semantics { disabled() } else Modifier)
}

@Composable
private fun MenuActionFace(
    action: MenuAction,
    captioned: Boolean,
    isSnug: Boolean,
    modifier: Modifier = Modifier,
    /** Whose presses to show, where [modifier] does not. */
    press: InteractionSource? = null,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Box(
        modifier =
            modifier
                .heightIn(min = if (captioned) CAPTIONED_HEIGHT else spacing.touchTarget)
                .alpha(if (action.enabled) 1f else DISABLED_ALPHA)
                .semantics { contentDescription = action.label }
                .then(if (action.tag != null) Modifier.testTag(action.tag) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (press != null) {
            Spacer(
                Modifier.matchParentSize().clip(FetchTheme.shapes.control).indication(press, LocalIndication.current),
            )
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (action.tabCount != null) {
                TabCountBadge(
                    action.tabCount.tabs,
                    action.tabCount.isPrivate,
                    // The button's name is all there is to read out.
                    Modifier.clearAndSetSemantics {},
                )
            } else {
                Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = if (action.active) colors.accent else colors.content,
                    modifier = Modifier.size(22.dp),
                )
            }
            if (captioned) MenuCaption(action.shortLabel, isSnug, isWhole = true)
        }
    }
}

/** A word under an icon. */
@Composable
private fun MenuCaption(
    text: String,
    isSnug: Boolean,
    weight: FontWeight = FontWeight.Medium,
    /** Reaches past its button's sides rather than be cut off, over the room that the shorter words beside it leave. */
    isWhole: Boolean = false,
) {
    val style = FetchTheme.typography.caption
    Text(
        text = text,
        style = if (isSnug) style.copy(letterSpacing = 0.em) else style.copy(fontWeight = weight),
        color = FetchTheme.colors.content,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (isWhole) Modifier.wrapContentWidth(unbounded = true) else Modifier,
    )
}

/** What all of the grid shares: the tap, the dimming, the tag, and read out what there is no room to show. */
@Composable
private fun Modifier.menuItem(
    item: MenuItem,
    live: Boolean,
    /** Told of presses, for whoever draws them apart. */
    press: MutableInteractionSource? = null,
): Modifier {
    val spoken = item.detail?.let { stringResource(R.string.menu_tile_detail, item.label, it) } ?: item.label
    val tap =
        if (press == null) {
            menuTap(item, live)
        } else {
            clickable(press, null, live && item.enabled, role = Role.Button, onClick = item.onClick)
        }
    return tap
        .alpha(if (item.enabled) 1f else DISABLED_ALPHA)
        .then(if (spoken != item.shortLabel) Modifier.semantics { contentDescription = spoken } else Modifier)
        .then(if (item.tag != null) Modifier.testTag(item.tag) else Modifier)
}

/** An icon over its name. */
@Composable
private fun MenuIcon(
    item: MenuItem,
    isSnug: Boolean,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    // The press is drawn apart, in its shape, which would cut off a word that is wider.
    val press = remember { MutableInteractionSource() }
    Box(
        modifier = modifier.heightIn(min = CAPTIONED_HEIGHT).menuItem(item, live, press),
        contentAlignment = Alignment.Center,
    ) {
        Spacer(Modifier.matchParentSize().clip(FetchTheme.shapes.control).indication(press, LocalIndication.current))
        Column(
            verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item.icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = if (item.active) FetchTheme.colors.accent else FetchTheme.colors.content,
                    modifier = Modifier.size(22.dp),
                )
            }
            MenuCaption(item.shortLabel, isSnug, isWhole = true)
        }
    }
}

@Composable
private fun MenuSwitch(
    item: MenuItem,
    isSnug: Boolean,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val shapes = FetchTheme.shapes
    val isOn = item.checked == true
    Row(
        modifier =
            modifier
                .heightIn(min = FetchTheme.spacing.touchTarget)
                .clip(GlassGroupItemShape)
                .menuItem(item, live)
                .padding(horizontal = if (isSnug) 4.dp else FetchTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isSnug) 6.dp else 10.dp),
    ) {
        item.icon?.let {
            Box(
                Modifier
                    .size(if (isSnug) 28.dp else 32.dp)
                    .clip(shapes.control)
                    .background(if (isOn) colors.accent else colors.glassField),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = if (isOn) colors.onAccent else colors.content,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = item.shortLabel,
                style = FetchTheme.typography.label,
                color = colors.content,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            item.state?.let {
                Text(
                    text = it,
                    style = FetchTheme.typography.caption,
                    color = colors.contentMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MenuTile(
    item: MenuItem,
    isFlat: Boolean,
    isSnug: Boolean,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    val groups = FetchTheme.colors.groups
    val hue = item.hue?.invoke(groups) ?: groups.slate
    Column(
        modifier =
            modifier
                .heightIn(min = if (isFlat) CAPTIONED_HEIGHT else TILE_HEIGHT)
                // Concentric with the menu's corners.
                .clip(FetchTheme.shapes.pillInner)
                .background(groups.tint(hue))
                .menuItem(item, live),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item.icon?.let {
            Icon(imageVector = it, contentDescription = null, tint = hue, modifier = Modifier.size(22.dp))
        }
        MenuCaption(item.shortLabel, isSnug, FontWeight.SemiBold)
    }
}

/** Taps for [item], a switch or a plain button. */
private fun Modifier.menuTap(
    item: MenuItem,
    live: Boolean,
): Modifier =
    if (item.checked != null) {
        toggleable(
            value = item.checked,
            enabled = live && item.enabled,
            role = Role.Switch,
            onValueChange = { item.onClick() },
        )
    } else {
        clickable(enabled = live && item.enabled, role = Role.Button, onClick = item.onClick)
    }

/** [live] is whether it can be tapped at all; it looks the same either way. */
@Composable
internal fun MenuRow(
    item: MenuItem,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val checked = item.checked
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = spacing.touchTarget)
                .clip(FetchTheme.shapes.control)
                .menuTap(item, live)
                .alpha(if (item.enabled) 1f else DISABLED_ALPHA)
                .padding(horizontal = spacing.lg, vertical = spacing.xs)
                .then(if (item.tag != null) Modifier.testTag(item.tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            item.icon?.let { Icon(imageVector = it, contentDescription = null, tint = colors.content) }
        }
        Column(Modifier.weight(1f)) {
            Text(text = item.label, style = FetchTheme.typography.label, color = colors.content)
            if (item.detail != null) {
                Spacer(Modifier.height(spacing.xxs))
                // Thick glass keeps muted text legible over any page (ADR 0002).
                Text(
                    text = item.detail,
                    style = FetchTheme.typography.caption,
                    color = colors.contentMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (checked != null) {
            if (checked) {
                Icon(
                    imageVector = FetchIcons.Check,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Spacer(Modifier.size(20.dp))
            }
        }
    }
}

private val LIST_WIDTH = 264.dp

/** As wide as the pill of most phones, which it stands on; narrower windows have it from gutter to gutter. */
private val GRID_WIDTH = 380.dp

/** On a phone on its side, whose pill is as wide. */
private val FLAT_WIDTH = 560.dp
private val FLAT_WINDOW = 480.dp

/** From the menu's sides to its tiles, whose corners are concentric with its own. */
private val GRID_INSET = 12.dp

private const val SWITCHES_SHARE = 1.3f

/**
 * Beside four icons and beside five, which take 239 and 261 dp for their names and 48 dp each. The switches' names need
 * 267 dp, so with five there is nothing to spare.
 */
private const val TIGHT_SWITCHES_SHARE = 1.15f
private const val FULL_SWITCHES_SHARE = 1.02f

/** The most icons that the switches fit beside. */
private const val FLAT_ICONS = 5

/** The most icons, over their names, that have room on a line of the narrowest phone. */
private const val LINE_ICONS = 6

/** The least between two names under icons. */
private val NAMES_APART = 3.dp
private val TILE_HEIGHT = 72.dp
private val CAPTIONED_HEIGHT = 56.dp

/** The least of [roomFor] that its words fit in: a 320 dp window has it at the usual text size. */
private val GRID_ROOM = 284.dp

/** Under this the words get more of the room. */
private val SNUG_ROOM = 326.dp

/** Under this the icons in a row have their shorter names, as six of them always do. */
private val NAMES_ROOM = 332.dp

/** Disabled rows dim (WCAG exempts inactive controls from the contrast minimums). */
private const val DISABLED_ALPHA = 0.55f

const val MENU_TAG = "overflow_menu"
const val SELECTION_MENU_TAG = "selection_menu"
const val SELECTION_ALL_TAG = "selection_all"
const val MENU_DESKTOP_TAG = "menu_desktop"
const val MENU_DARK_PAGE_TAG = "menu_dark_page"
const val MENU_SPLIT_TAG = "menu_split"
const val MENU_FLOATING_TAG = "menu_floating"
const val MENU_TRANSLATE_TAG = "menu_translate"
const val MENU_AD_BLOCKER_TAG = "menu_ad_blocker"
const val MENU_SITE_TAG = "menu_site"
const val MENU_TABS_TAG = "menu_tabs"
const val MENU_HOME_TAG = "menu_home"
const val MENU_NEW_TAB_TAG = "menu_new_tab"
const val MENU_NEW_PRIVATE_TAB_TAG = "menu_new_private_tab"
const val MENU_REOPEN_TAB_TAG = "menu_reopen_tab"
const val MENU_CLOSE_TAB_TAG = "menu_close_tab"
const val MENU_CLOSE_PRIVATE_TABS_TAG = "menu_close_private_tabs"
const val MENU_RELOAD_TAG = "menu_reload"
const val MENU_SHARE_TAG = "menu_share"
const val MENU_BOOKMARK_TAG = "menu_bookmark"
const val MENU_BOOKMARKS_TAG = "menu_bookmarks"
const val MENU_HISTORY_TAG = "menu_history"
const val MENU_DOWNLOADS_TAG = "menu_downloads"
const val MENU_PIN_PAGE_TAG = "menu_pin_page"
const val MENU_HOME_SCREEN_TAG = "menu_home_screen"
const val MENU_FIND_TAG = "menu_find"
const val MENU_SETTINGS_TAG = "menu_settings"
