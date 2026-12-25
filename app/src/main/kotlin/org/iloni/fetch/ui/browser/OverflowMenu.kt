package org.iloni.fetch.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchGroupColors
import org.iloni.fetch.core.design.FetchPopover
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.bar.BarAnchor
import org.iloni.fetch.ui.consumeTaps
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
    /** What a tile has for a second line, in a few words. */
    val state: String? = null,
    /** The color of its own that a tile is washed in. */
    val hue: ((FetchGroupColors) -> Color)? = null,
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

    /** Two abreast, each a short tile: an icon, a name and its [MenuItem.state]. One left over is as wide as both. */
    @Immutable
    data class Pairs(
        override val items: List<MenuItem>,
    ) : MenuBlock

    /** Abreast, each a tall tile in its own [MenuItem.hue], for the places most often gone to. */
    @Immutable
    data class Tiles(
        override val items: List<MenuItem>,
    ) : MenuBlock

    /** Abreast under a line, small icons over quiet words: what there is besides. */
    @Immutable
    data class Foot(
        override val items: List<MenuItem>,
    ) : MenuBlock
}

/** How an [OverflowMenu] is laid out. */
enum class MenuLayout {
    /** A narrow list, whatever its blocks, with a line between groups. */
    List,

    /**
     * Wide, each block as it asks, with room between them instead of lines. Where the text is too large for
     * that its blocks are cards of rows. It opens at its end, where the thumb is, should it need to scroll.
     */
    Tiles,
}

/** What acts on the same thing, set apart from the menu's other groups. */
@Immutable
data class MenuGroup(
    val blocks: List<MenuBlock>,
) {
    constructor(vararg blocks: MenuBlock) : this(blocks.toList())
}

/** One of the icon buttons along the top of the overflow menu. */
data class MenuAction(
    /** Read out, since the button has room for a word at most. */
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    /** Drawn in the accent, e.g. the star of a page that is bookmarked. */
    val active: Boolean = false,
    val tag: String? = null,
    /** Shown under the icon. */
    val shortLabel: String = label,
)

/**
 * The bar's overflow menu: thick glass over the page, just above the bar's pill ([anchor]),
 * its end lined up with the pill's end, where the menu button is, in either tier and on
 * either side of the Expanded row. Without an anchor it sits above the bar on [side]. A row
 * of icon [actions] (reload, share, bookmark, pin) sits on top of the [groups], which scroll
 * when the window is too short for all of them. The menu stands on the bar, so what is at its end
 * has the same place however much is above it. Drawn in the screen's own tree so its glass can blur the page. A tap outside closes it.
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
    val tiles = arrangement == MenuLayout.Tiles
    val room = roomForTiles()
    val captioned = room >= TILES_ROOM
    val scroll = rememberScrollState(if (tiles) Int.MAX_VALUE else 0)
    if (open) {
        last.groups = groups
        last.actions = actions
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
                    .width(if (tiles) TILES_WIDTH else LIST_WIDTH)
                    .fetchGlassThick(
                        FetchTheme.glass,
                        if (tiles) FetchTheme.shapes.dockedSheet else FetchTheme.shapes.sheet,
                    ).consumeTaps()
                    .testTag(tag)
                    .then(
                        if (open) Modifier.semantics { paneTitle = title } else Modifier.clearAndSetSemantics {},
                    ),
        ) {
            if (last.actions.isNotEmpty()) {
                Row(
                    modifier =
                        Modifier
                            .padding(start = TILES_INSET, top = TILES_INSET, end = TILES_INSET)
                            .fillMaxWidth()
                            .menuCard()
                            .padding(spacing.xs),
                ) {
                    last.actions.forEach { MenuActionButton(it, captioned, live = open, Modifier.weight(1f)) }
                }
            }
            Column(
                modifier =
                    Modifier
                        .padding(top = if (last.actions.isEmpty()) 0.dp else BLOCK_GAP)
                        .weight(1f, fill = false)
                        // What there is no room for shows as more to come, not as half a tile.
                        .dissolvingEdges(scroll)
                        .verticalScroll(scroll),
            ) {
                if (tiles) {
                    Column(
                        Modifier.padding(
                            start = TILES_INSET,
                            top = if (last.actions.isEmpty()) TILES_INSET else 0.dp,
                            end = TILES_INSET,
                            bottom = if (captioned) spacing.sm else TILES_INSET,
                        ),
                        verticalArrangement = Arrangement.spacedBy(BLOCK_GAP),
                    ) {
                        last.groups.flatMap { it.blocks }.filter { it.items.isNotEmpty() }.forEach { block ->
                            MenuBlockTiles(block, room, live = open)
                        }
                    }
                } else {
                    last.groups.forEachIndexed { index, group ->
                        if (index > 0) HorizontalDivider(color = FetchTheme.colors.glassBorder)
                        Column(Modifier.padding(vertical = spacing.xs)) {
                            group.blocks.forEach { block ->
                                block.items.forEach { item -> MenuRow(item, live = open) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** What the menu last showed while open. A plain holder, not state: it only follows the menu. */
private class LastMenu {
    var groups: List<MenuGroup> = emptyList()
    var actions: List<MenuAction> = emptyList()
    var pill: Rect? = null
    var button: Rect? = null
}

/** How wide the menu is next to its text: at twice the text size, half as wide. */
@Composable
private fun roomForTiles(): Dp {
    val density = LocalDensity.current
    val window =
        with(density) {
            LocalWindowInfo.current.containerSize.width
                .toDp()
        }
    return minOf(TILES_WIDTH, window - FetchTheme.spacing.gutter * 2) / density.fontScale
}

/** A card of the glass's own, with corners concentric with the menu's. */
@Composable
private fun Modifier.menuCard(color: Color = FetchTheme.colors.glassFill): Modifier =
    clip(FetchTheme.shapes.pillInner).background(color)

/** [live] is whether it can be tapped at all; it looks the same either way. */
@Composable
private fun MenuActionButton(
    action: MenuAction,
    captioned: Boolean,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    MenuCaptioned(
        icon = action.icon,
        caption = action.shortLabel.takeIf { captioned },
        iconColor = if (action.active) colors.accent else colors.content,
        captionColor = colors.content,
        modifier =
            modifier
                .clip(FetchTheme.shapes.control)
                .clickable(enabled = live && action.enabled, role = Role.Button, onClick = action.onClick)
                .alpha(if (action.enabled) 1f else DISABLED_ALPHA)
                .heightIn(min = if (captioned) CAPTIONED_HEIGHT else spacing.touchTarget)
                .semantics { contentDescription = action.label }
                .then(if (action.tag != null) Modifier.testTag(action.tag) else Modifier),
    )
}

/** A small icon over a word. */
@Composable
private fun MenuCaptioned(
    icon: ImageVector?,
    caption: String?,
    iconColor: Color,
    captionColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = FetchTheme.spacing.xxs, vertical = FetchTheme.spacing.xs),
        verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xs, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon?.let {
            Icon(imageVector = it, contentDescription = null, tint = iconColor, modifier = Modifier.size(22.dp))
        }
        caption?.let {
            Text(
                text = it,
                style = FetchTheme.typography.caption,
                color = captionColor,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** [block] as it asks to be laid out, or as a card of rows where the text is too large for a tile. */
@Composable
private fun MenuBlockTiles(
    block: MenuBlock,
    room: Dp,
    live: Boolean,
) {
    val snug = room < SNUG_ROOM
    when {
        room < TILES_ROOM || block is MenuBlock.Rows -> {
            Column(Modifier.fillMaxWidth().menuCard().padding(vertical = FetchTheme.spacing.xs)) {
                block.items.forEach { MenuRow(it, live) }
            }
        }

        block is MenuBlock.Foot -> {
            MenuFoot(block.items, live)
        }

        block is MenuBlock.Pairs -> {
            Column(verticalArrangement = Arrangement.spacedBy(TILE_GAP)) {
                block.items.chunked(2).forEach { pair ->
                    MenuLine(pair) { item, modifier -> MenuPlace(item, live, snug, modifier) }
                }
            }
        }

        else -> {
            MenuLine(block.items) { item, modifier -> MenuTile(item, live, snug, modifier) }
        }
    }
}

@Composable
private fun MenuFoot(
    items: List<MenuItem>,
    live: Boolean,
) {
    val muted = FetchTheme.colors.contentMuted
    Column(verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xs)) {
        HorizontalDivider(color = FetchTheme.colors.glassBorder)
        MenuLine(items) { item, modifier ->
            MenuCaptioned(
                icon = item.icon,
                caption = item.shortLabel,
                iconColor = muted,
                captionColor = muted,
                modifier =
                    modifier
                        .heightIn(min = CAPTIONED_HEIGHT)
                        .clip(FetchTheme.shapes.control)
                        .menuTile(item, live),
            )
        }
    }
}

/** [items] abreast, all as wide, and as tall as the tallest should one need another line. */
@Composable
private fun MenuLine(
    items: List<MenuItem>,
    item: @Composable (MenuItem, Modifier) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(TILE_GAP),
    ) {
        items.forEach { item(it, Modifier.weight(1f).fillMaxHeight()) }
    }
}

/** What every tile has: its tap, its dimming, its tag, and read out what it has no room to show. */
@Composable
private fun Modifier.menuTile(
    item: MenuItem,
    live: Boolean,
): Modifier {
    val spoken = item.detail?.let { stringResource(R.string.menu_tile_detail, item.label, it) } ?: item.label
    return menuTap(item, live)
        .alpha(if (item.enabled) 1f else DISABLED_ALPHA)
        .then(if (spoken != item.shortLabel) Modifier.semantics { contentDescription = spoken } else Modifier)
        .then(if (item.tag != null) Modifier.testTag(item.tag) else Modifier)
}

/** A short tile: its icon on a small square of its own, filled with the accent while a switch is on. */
@Composable
private fun MenuPlace(
    item: MenuItem,
    live: Boolean,
    snug: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val on = item.checked == true
    Row(
        modifier =
            modifier
                .heightIn(min = PLACE_HEIGHT)
                .menuCard(if (on) colors.accentSubtle else colors.glassFill)
                .menuTile(item, live)
                .padding(horizontal = spacing.sm, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (snug) spacing.sm else 10.dp),
    ) {
        MenuChip(
            item.icon,
            color = if (on) colors.onAccent else colors.content,
            ground = if (on) colors.accent else colors.glassFill,
            size = if (snug) SNUG_CHIP_SIZE else CHIP_SIZE,
        )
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
                    color = colors.onGlassFillMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A tall tile washed in its [MenuItem.hue]: an icon on a small square of its own over a name. */
@Composable
private fun MenuTile(
    item: MenuItem,
    live: Boolean,
    snug: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val hue = item.hue?.invoke(colors.groups)
    val wash = hue?.let(colors.groups::tint) ?: colors.glassFill
    Column(
        modifier =
            modifier
                .heightIn(min = TILE_HEIGHT)
                .menuCard(wash)
                .menuTile(item, live)
                .padding(if (snug) FetchTheme.spacing.sm else 10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        MenuChip(item.icon, color = hue ?: colors.content, ground = wash, size = CHIP_SIZE)
        Text(
            text = item.shortLabel,
            style = if (snug) FetchTheme.typography.caption else FetchTheme.typography.label,
            color = colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** An icon on a small rounded square, which gives every tile the same place to start reading. */
@Composable
private fun MenuChip(
    icon: ImageVector?,
    color: Color,
    ground: Color,
    size: Dp,
) {
    Box(
        Modifier.size(size).clip(FetchTheme.shapes.control).background(ground),
        contentAlignment = Alignment.Center,
    ) {
        icon?.let { Icon(imageVector = it, contentDescription = null, tint = color, modifier = Modifier.size(20.dp)) }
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
private val TILES_WIDTH = 380.dp

/** Around the tiles: with it their corners are concentric with the menu's. */
private val TILES_INSET = 12.dp
private val BLOCK_GAP = 10.dp
private val TILE_GAP = 8.dp
private val PLACE_HEIGHT = 56.dp
private val TILE_HEIGHT = 88.dp
private val CAPTIONED_HEIGHT = 56.dp
private val CHIP_SIZE = 36.dp
private val SNUG_CHIP_SIZE = 28.dp

/** The least of [roomForTiles] that their words fit in: a 320 dp window has it at the usual text size. */
private val TILES_ROOM = 264.dp

/** Under this tiles spend less on themselves and more on their words. */
private val SNUG_ROOM = 326.dp

/** Disabled rows dim (WCAG exempts inactive controls from the contrast minimums). */
private const val DISABLED_ALPHA = 0.55f

const val MENU_TAG = "overflow_menu"
const val SELECTION_MENU_TAG = "selection_menu"
const val SELECTION_ALL_TAG = "selection_all"
const val MENU_DESKTOP_TAG = "menu_desktop"
const val MENU_DARK_PAGE_TAG = "menu_dark_page"
const val MENU_SITE_TAG = "menu_site"
const val MENU_TABS_TAG = "menu_tabs"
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
const val MENU_FIND_TAG = "menu_find"
const val MENU_SETTINGS_TAG = "menu_settings"
