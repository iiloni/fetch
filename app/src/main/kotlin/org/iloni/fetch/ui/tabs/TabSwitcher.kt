package org.iloni.fetch.ui.tabs

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.iloni.fetch.R
import org.iloni.fetch.browser.TabGroup
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchGlassBlurEnabled
import org.iloni.fetch.core.design.LocalFetchGlassState
import org.iloni.fetch.core.design.animateFractionAsState
import org.iloni.fetch.core.design.fetchGlassSource
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.FaviconPlate
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.rememberFavicon
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** One tab as the switcher shows it. */
@Immutable
data class TabCard(
    val id: String,
    /** The page's title, or what the pill would show; empty for a new tab. */
    val title: String,
    /** The page's host, for the picture's stand-in; empty when there is none. */
    val host: String,
    val isActive: Boolean,
    /** The page's address, for its site's icon. */
    val url: String = "",
    /** The group it is in, if any. */
    val groupId: String? = null,
)

/** Pictures of tabs, read as the switcher shows them. */
interface TabPictures {
    /** Counts up whenever a picture changes, so cards read theirs again. */
    val changes: StateFlow<Long>

    suspend fun load(tabId: String): ImageBitmap?
}

/** What the switcher's controls do. */
@Immutable
data class TabSwitcherActions(
    val onSelect: (String) -> Unit,
    val onClose: (String) -> Unit,
    val onNewTab: () -> Unit,
    /** Shows the private set (true) or the regular one, without leaving the switcher. */
    val onShowPrivate: (Boolean) -> Unit,
    /** Closes every tab of the set showing. */
    val onCloseAll: () -> Unit,
    val onUndo: () -> Unit,
    val onDismiss: () -> Unit,
    val onCloseSelected: (List<String>) -> Unit = {},
    val onGroupSelected: (List<String>) -> Unit = {},
    val onBookmarkSelected: (List<String>) -> Unit = {},
    /** Folds a group away, or unfolds it. */
    val onToggleGroup: (groupId: String) -> Unit = {},
    val onEditGroup: (groupId: String) -> Unit = {},
)

/**
 * The tab switcher (spec: Tab switcher): a grid of tab cards, two to four columns, anchored to
 * the bottom, so the newest tabs sit under the thumb, above a dock of detached controls: the
 * Tabs / Private toggle and Done on thick glass, with New tab as an action button between
 * them. Cards close with their close button or by swiping sideways, and all of them with the icon at
 * the top right. Stateless: the set showing, the tabs and the closed ones that can still come back
 * ([undoCount]) are the caller's.
 *
 * Grouped tabs stand under their group's header, which folds them away (ADR 0007). Holding a card or a
 * header, or the button at the top left, starts a [selection]: taps then choose tabs, and what can be
 * done with them takes the dock's place.
 *
 * The cards scroll under the dock, which blurs them unless [liveBlur] is off. A [transition]
 * brings the switcher in and out (see [TabSwitcherTransition]); without one it is simply there.
 */
@Composable
fun TabSwitcher(
    normalTabs: List<TabCard>,
    privateTabs: List<TabCard>,
    showingPrivate: Boolean,
    actions: TabSwitcherActions,
    modifier: Modifier = Modifier,
    pictures: TabPictures? = null,
    /** How many regular tabs just closed can still be brought back; the title of the one, when it is one. */
    undoCount: Int = 0,
    undoTitle: String = "",
    liveBlur: Boolean = true,
    transition: TabSwitcherTransition? = null,
    /** On its way out: the undo bar and the cards then hold their places as it goes. */
    leaving: Boolean = false,
    normalGroups: List<TabGroup> = emptyList(),
    privateGroups: List<TabGroup> = emptyList(),
    /** The tabs a collapsed group keeps in sight besides its set's active one. */
    shownTabs: Set<String> = emptySet(),
    selection: TabSelection = rememberTabSelection(),
    /** The Back gesture that ends the selection. */
    selectionBack: BackPreview? = null,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val density = LocalDensity.current
    val background by animateColorAsState(
        targetValue = if (showingPrivate) colors.privateSurface else colors.background,
        animationSpec = FetchTheme.motion.quick(),
        label = "switcher background",
    )
    val title = stringResource(if (showingPrivate) R.string.tabs_private_title else R.string.tabs_title)
    // Until the dock is measured, its height as laid out below: the cards start clear of it
    // rather than sliding up to clear it, and the hero knows where they land from the first frame.
    var measuredDockHeight by remember { mutableStateOf<Dp?>(null) }
    val controlHeight = spacing.touchTarget + spacing.pillInset * 2
    val dockHeight =
        measuredDockHeight
            ?: (
                with(density) { WindowInsets.safeDrawing.getBottom(this).toDp() } + spacing.pillMargin + controlHeight
            )
    val motion = FetchTheme.motion
    val undo = rememberUndoRoom(shown = undoCount > 0, leaving = leaving, barHeight = controlHeight)
    if (transition != null) {
        // As FetchTopSafeArea keeps the page: below the status bar and clear of what is beside it.
        val sides = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
        val direction = LocalLayoutDirection.current
        val pageInsets =
            PageInsets(
                left = sides.getLeft(density, direction),
                top = WindowInsets.systemBarsIgnoringVisibility.getTop(density),
                right = sides.getRight(density, direction),
            )
        val covered = with(density) { dockHeight.roundToPx() } + if (undo.isPresent) undo.fullPx else 0
        SideEffect {
            transition.pageInsetsPx = pageInsets
            transition.dockHeightPx = covered
        }
    }

    CompositionLocalProvider(
        LocalFetchGlassState provides rememberHazeState(),
        LocalFetchGlassBlurEnabled provides liveBlur,
    ) {
        val glass = FetchTheme.glass
        Box(
            modifier =
                modifier
                    .fillMaxSize()
                    .onPlaced { transition?.placed(it) }
                    .newTabStage(transition?.newTab)
                    .consumeTaps()
                    .semantics { paneTitle = title }
                    .testTag(TAB_SWITCHER_TAG),
        ) {
            // Behind the hero from its first frame, so the page never shows around it.
            Box(
                Modifier
                    .fillMaxSize()
                    .switcherTransition(transition)
                    .switcherBackdrop(transition)
                    .underNewTab(transition?.newTab)
                    .background(background),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .switcherTransition(transition)
                    .onPlaced { transition?.cardsPlaced(it) }
                    .fetchGlassSource(glass)
                    // Inside the source, so the dock's glass sees the new tab's page there too.
                    .underNewTab(transition?.newTab),
            ) {
                AnimatedContent(
                    targetState = showingPrivate,
                    transitionSpec = { fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()) },
                    contentAlignment = Alignment.Center,
                    label = "switcher set",
                    modifier = Modifier.fillMaxSize().switcherZoom(transition),
                ) { private ->
                    TabGrid(
                        tabs = if (private) privateTabs else normalTabs,
                        groups = if (private) privateGroups else normalGroups,
                        shownTabs = shownTabs,
                        isPrivate = private,
                        pictures = pictures,
                        actions = actions,
                        selection = selection,
                        bottomPadding = dockHeight + spacing.lg,
                        undo = undo,
                        transition = transition,
                        leaving = leaving,
                    )
                }
                if (transition != null && transition.flying) {
                    val id = transition.heroTabId
                    val privateCard = privateTabs.firstOrNull { it.id == id }
                    val card = privateCard ?: normalTabs.firstOrNull { it.id == id }
                    if (card != null) SwitcherHero(transition, card, isPrivate = privateCard != null)
                }
            }
            // Before the dock, so the bar slides out from behind it and back.
            if (undo.isPresent) {
                // Keeps what it said on the bar while it leaves.
                val last = remember { arrayOf(undoCount to undoTitle) }
                if (undoCount > 0) last[0] = undoCount to undoTitle
                val (count, closed) = last[0]
                UndoBar(
                    text =
                        if (count == 1) {
                            stringResource(
                                R.string.tabs_closed,
                                closed.ifEmpty { stringResource(R.string.tab_untitled) },
                            )
                        } else {
                            pluralStringResource(R.plurals.tabs_closed_count, count, count)
                        },
                    onUndo = actions.onUndo,
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                            .padding(horizontal = spacing.gutter)
                            .offset { IntOffset(0, undo.barOffsetPx() - dockHeight.roundToPx()) }
                            .widthIn(max = DOCK_MAX_WIDTH)
                            .onSizeChanged { undo.barHeightPx = it.height }
                            .graphicsLayer { alpha = undo.barAlpha() * (transition?.overlayAlpha ?: 1f) },
                )
            }
            val shown = if (showingPrivate) privateTabs else normalTabs
            SwitcherTopBar(
                selecting = selection.isActive,
                selectedCount = shown.count { it.id in selection },
                hasTabs = shown.isNotEmpty(),
                isPrivate = showingPrivate,
                onSelect = { if (!leaving) selection.start() },
                onEndSelection = selection::end,
                onCloseAll = actions.onCloseAll,
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
                        ).padding(horizontal = spacing.gutter, vertical = spacing.sm)
                        .graphicsLayer { alpha = transition?.overlayAlpha ?: 1f },
            )
            if (transition?.bar != null) {
                StripStandIn(transition)
                // The toggle's glass goes with the toggle while the bulk actions stand in for the dock.
                val shell by animateFloatAsState(
                    if (selection.isActive) 0f else 1f,
                    motion.quick(),
                    label = "dock shell",
                )
                DockShell(transition, Modifier.graphicsLayer { alpha = shell })
            }
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        // Measured with the system bar and margin below it, all of which the
                        // cards must scroll clear of. Not on the way out: the keyboard a new tab
                        // brings up would push the cards off as they go.
                        .onSizeChanged { if (!leaving) measuredDockHeight = with(density) { it.height.toDp() } }
                        .dockWithoutBar(transition)
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                        ).padding(horizontal = spacing.gutter)
                        .padding(bottom = spacing.pillMargin)
                        .widthIn(max = DOCK_MAX_WIDTH)
                        .fillMaxWidth(),
            ) {
                AnimatedContent(
                    targetState = selection.isActive,
                    transitionSpec = {
                        // Unclipped: glass casts its shadow past its bounds.
                        fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()) using SizeTransform(clip = false)
                    },
                    contentAlignment = Alignment.BottomCenter,
                    label = "switcher dock",
                ) { selecting ->
                    if (selecting) {
                        BulkBar(
                            tabs = shown,
                            selection = selection,
                            actions = actions,
                            height = controlHeight,
                            back = selectionBack,
                        )
                    } else {
                        Dock(
                            normalCount = normalTabs.size,
                            privateCount = privateTabs.size,
                            showingPrivate = showingPrivate,
                            actions = actions,
                            transition = transition,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The undo bar above the dock and the room the cards make for it, both on one [progress]: the
 * cards rise as the bar comes in and follow it down as it goes, whether its time is up or the
 * tab came back. [progress] is read while placing and drawing, never while composing.
 */
@Stable
private class UndoRoom(
    shown: Boolean,
    barHeightPx: Int,
    private val gapPx: Int,
) {
    /** 0 without the bar, 1 with it at rest; the bar's bounce may pass 1, but never 0. */
    val progress =
        Animatable(if (shown) 1f else 0f, FetchMotion.FRACTION_THRESHOLD).apply { updateBounds(lowerBound = 0f) }

    /** The bar's height: what it is laid out at least, until it is measured. */
    var barHeightPx by mutableIntStateOf(barHeightPx)

    /** The tab closed last can still come back. */
    var shown by mutableStateOf(shown)

    /** With reduced motion the bar fades where it stands, and only the cards move. */
    var slides by mutableStateOf(true)

    val isPresent by derivedStateOf { this.shown || progress.value > 0f }

    /** The bar and its gap to the dock. */
    val fullPx: Int get() = barHeightPx + gapPx

    fun roomPx(): Float = fullPx * progress.value

    /** Where the bar's bottom is, from the dock's top. */
    fun barOffsetPx(): Int = -gapPx + if (slides) (fullPx - roomPx()).roundToInt() else 0

    fun barAlpha(): Float = ((progress.value - UNDO_FADE_FROM) / UNDO_FADE_OVER).coerceIn(0f, 1f)
}

/**
 * The [UndoRoom] of a bar that is [shown], moving on the bar spring. While the switcher is
 * [leaving] it stops where it is: the hero is already flying from where a card rests.
 */
@Composable
private fun rememberUndoRoom(
    shown: Boolean,
    leaving: Boolean,
    barHeight: Dp,
): UndoRoom {
    val motion = FetchTheme.motion
    val density = LocalDensity.current
    val gap = FetchTheme.spacing.sm
    val room =
        remember(density, gap) { with(density) { UndoRoom(shown, barHeight.roundToPx(), gap.roundToPx()) } }
    room.shown = shown
    room.slides = !motion.reducedMotion
    LaunchedEffect(room, shown, leaving) {
        if (!leaving) room.progress.animateTo(if (shown) 1f else 0f, motion.bar(FetchMotion.FRACTION_THRESHOLD))
    }
    return room
}

@Composable
private fun TabGrid(
    tabs: List<TabCard>,
    groups: List<TabGroup>,
    shownTabs: Set<String>,
    isPrivate: Boolean,
    pictures: TabPictures?,
    actions: TabSwitcherActions,
    selection: TabSelection,
    bottomPadding: Dp,
    undo: UndoRoom,
    transition: TabSwitcherTransition?,
    leaving: Boolean,
) {
    val spacing = FetchTheme.spacing
    if (tabs.isEmpty()) {
        EmptyState(
            isPrivate = isPrivate,
            bottomPadding = bottomPadding,
            modifier = Modifier.offset { IntOffset(0, -undo.roomPx().roundToInt()) },
        )
        return
    }
    // Opens on the active tab: the grid lies against the bottom, so a short set sits right above
    // the dock and a long one starts scrolled to where the user was.
    val entries = remember(tabs, groups, shownTabs) { switcherEntries(tabs, groups, shownTabs) }
    val width =
        with(LocalDensity.current) {
            LocalWindowInfo.current.containerSize.width
                .toDp()
        }
    val columns = switcherColumns(width.coerceAtMost(GRID_MAX_WIDTH) - spacing.gutter * 2, spacing.md)
    val state = rememberLazyGridState(initialFirstVisibleItemIndex = entries.openingIndex(columns))
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics

    fun hold(tabIds: List<String>) {
        if (leaving) return
        haptics.holdArm()
        selection.start(tabIds)
    }

    fun choose(tabIds: List<String>) {
        haptics.tabSwitch()
        selection.toggle(tabIds)
    }
    // Clear of the controls in the top corners.
    val topInset = with(LocalDensity.current) { WindowInsets.safeDrawing.getTop(this).toDp() }
    if (transition != null) {
        DisposableEffect(transition, state) {
            transition.gridShown(state)
            onDispose { transition.gridGone(state) }
        }
    }
    // Only cards resting on the dock make room for the undo bar. A longer list scrolled away from
    // its end keeps its place under the finger, and rises once scrolled there. As the bar leaves,
    // the cards follow it down whatever else changed (a tab brought back may reach below the dock).
    val rests by remember(state) { derivedStateOf { !state.canScrollForward } }
    val makesRoom = remember(state) { booleanArrayOf(true) }
    if (undo.shown || !undo.isPresent) makesRoom[0] = rests
    val share by animateFractionAsState(if (makesRoom[0]) 1f else 0f, motion.bar, label = "undo room")
    LazyVerticalGrid(
        columns = SwitcherColumns,
        state = state,
        modifier =
            Modifier
                .fillMaxHeight()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                // Wide windows add columns, up to four, rather than stretching the cards. The
                // switcher hands the grid an exact width, which only a wrap lets the cap narrow.
                .wrapContentWidth()
                .widthIn(max = GRID_MAX_WIDTH)
                .fillMaxWidth()
                .testTag(if (isPrivate) PRIVATE_TAB_GRID_TAG else TAB_GRID_TAG),
        contentPadding =
            PaddingValues(
                start = spacing.gutter,
                end = spacing.gutter,
                top = topInset + spacing.touchTarget + spacing.sm * 2,
                bottom = bottomPadding,
            ),
        verticalArrangement = Arrangement.spacedBy(spacing.md, Alignment.Bottom),
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        items(
            entries,
            key = { it.key },
            span = { GridItemSpan(if (it is SwitcherEntry.Card) 1 else maxLineSpan) },
            contentType = { it::class },
        ) { entry ->
            val place =
                Modifier
                    .animateItem(
                        fadeInSpec = motion.quick(),
                        // The spring the undo bar moves on, as a close moves both.
                        placementSpec = motion.bar(IntOffset.VisibilityThreshold),
                        fadeOutSpec = motion.quick(),
                    )
                    // Inside animateItem, which would trail a layout that moves every frame.
                    .offset { IntOffset(0, -(undo.roomPx() * share).roundToInt()) }
            when (entry) {
                is SwitcherEntry.Header -> {
                    TabGroupHeader(
                        group = entry.group,
                        count = entry.tabIds.size,
                        isPrivate = isPrivate,
                        selecting = selection.isActive,
                        selected = entry.tabIds.count { it in selection },
                        onToggle = { actions.onToggleGroup(entry.group.id) },
                        onEdit = { actions.onEditGroup(entry.group.id) },
                        onSelect = { if (selection.isActive) choose(entry.tabIds) else hold(entry.tabIds) },
                        modifier = place,
                    )
                }

                is SwitcherEntry.Card -> {
                    val id = entry.card.id
                    TabCardView(
                        card = entry.card,
                        group = entry.group,
                        isPrivate = isPrivate,
                        pictures = pictures,
                        selected = if (selection.isActive) id in selection else null,
                        onClick = { if (selection.isActive) choose(listOf(id)) else actions.onSelect(id) },
                        onHold = { hold(listOf(id)) },
                        onClose = actions.onClose,
                        transition = transition,
                        modifier = place,
                    )
                }

                is SwitcherEntry.End -> {
                    Spacer(place.fillMaxWidth())
                }
            }
        }
    }
}

/** A tab's card. [selected] says whether it is chosen while selecting, and is null otherwise. */
@Composable
private fun TabCardView(
    card: TabCard,
    group: TabGroup?,
    isPrivate: Boolean,
    pictures: TabPictures?,
    selected: Boolean?,
    onClick: () -> Unit,
    onHold: () -> Unit,
    onClose: (String) -> Unit,
    transition: TabSwitcherTransition?,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    val shape = FetchTheme.shapes.card
    val title = card.title.ifEmpty { stringResource(R.string.tab_untitled) }
    val ringed = selected ?: card.isActive
    val ring =
        when {
            ringed -> if (isPrivate) colors.privateAccent else colors.accent
            group != null -> group.color.fill
            else -> colors.border
        }
    val ringWidth =
        when {
            ringed -> ACTIVE_RING
            group != null -> GROUP_BORDER
            else -> 1.dp
        }

    var width by remember { mutableIntStateOf(0) }
    var offset by remember { mutableFloatStateOf(0f) }
    var pastThreshold by remember { mutableStateOf(false) }
    val threshold = width * DISMISS_FRACTION

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .aspectRatio(CARD_ASPECT)
                .onSizeChanged { width = it.width }
                .graphicsLayer {
                    translationX = offset
                    val swiped = if (width > 0) 1f - (abs(offset) / width).coerceAtMost(1f) * SWIPE_FADE else 1f
                    alpha = swiped * (transition?.cardAlpha(card.id) ?: 1f)
                }.draggable(
                    orientation = Orientation.Horizontal,
                    enabled = selected == null,
                    state =
                        rememberDraggableState { delta ->
                            offset += delta
                            val past = threshold > 0 && abs(offset) > threshold
                            if (past != pastThreshold) {
                                pastThreshold = past
                                if (past) haptics.pillSnap()
                            }
                        },
                    onDragStopped = { velocity ->
                        val flung = abs(velocity) > FLING_VELOCITY && sign(velocity) == sign(offset)
                        val dismiss = width > 0 && (abs(offset) > threshold || flung)
                        pastThreshold = false
                        if (dismiss) {
                            // At once: the grid fades the card out from where it was let go.
                            onClose(card.id)
                        } else {
                            animate(offset, 0f, animationSpec = motion.bar()) { value, _ -> offset = value }
                        }
                    },
                ).clip(shape)
                .background(colors.surface)
                .border(ringWidth, ring, shape)
                .combinedClickable(
                    role = if (selected == null) Role.Tab else Role.Checkbox,
                    onLongClickLabel = stringResource(R.string.tab_select).takeIf { selected == null },
                    onLongClick = onHold.takeIf { selected == null },
                    // The switcher's own haptic marks the hold.
                    hapticFeedbackEnabled = false,
                    onClick = onClick,
                ).semantics {
                    if (selected == null) {
                        this.selected = card.isActive
                    } else {
                        toggleableState = ToggleableState(selected)
                    }
                }.testTag(TAB_CARD_TAG),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(spacing.touchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SiteIcon(card, isPrivate, HEADER_ICON_SIZE, Modifier.padding(start = spacing.sm))
            Text(
                text = title,
                style = FetchTheme.typography.tabTitle,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = spacing.sm),
            )
            if (selected == null) {
                PillIconButton(
                    icon = FetchIcons.Close,
                    label = stringResource(R.string.tab_close, title),
                    onClick = { onClose(card.id) },
                )
            } else {
                Box(Modifier.size(spacing.touchTarget), contentAlignment = Alignment.Center) {
                    SelectionMark(selected = selected, isPrivate = isPrivate)
                }
            }
        }
        val picture by rememberTabPicture(card.id, pictures)
        if (transition != null) {
            // The hero shows what the card shows, and lands where the card shows it.
            DisposableEffect(transition, card.id) { onDispose { transition.forget(card.id) } }
            SideEffect { picture?.let { if (transition.pictures[card.id] !== it) transition.pictures[card.id] = it } }
        }
        TabPictureContent(
            card = card,
            isPrivate = isPrivate,
            picture = picture,
            tag = TAB_PICTURE_TAG,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(start = spacing.xs, end = spacing.xs, bottom = spacing.xs)
                    .then(
                        if (transition == null) {
                            Modifier
                        } else {
                            Modifier
                                .onGloballyPositioned { transition.cardPlaced(card.id, it) }
                                .graphicsLayer { alpha = if (transition.hides(card.id)) 0f else 1f }
                        },
                    ).clip(FetchTheme.shapes.control),
        )
    }
}

/** [tabId]'s picture from [pictures], read again whenever it changes. */
@Composable
private fun rememberTabPicture(
    tabId: String,
    pictures: TabPictures?,
): State<ImageBitmap?> {
    val version by (pictures?.changes ?: NoPictureChanges).collectAsState()
    return produceState(null, pictures, tabId, version) { value = pictures?.load(tabId) }
}

/** The site's icon, or a disc with its host's initial while there is none, [size] across. */
@Composable
private fun SiteIcon(
    card: TabCard,
    isPrivate: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val icon = rememberFavicon(card.url, isPrivate)
    if (icon != null) {
        FaviconPlate(icon = icon, size = size, modifier = modifier, ring = FetchTheme.colors.border)
        return
    }
    val colors = FetchTheme.colors
    val ink = if (isPrivate) colors.onPrivateAccent else colors.accent
    val small = size < MONOGRAM_SIZE
    Box(
        modifier =
            modifier
                .size(size)
                .clip(CircleShape)
                .background(if (isPrivate) colors.privateAccent else colors.accentSubtle)
                .testTag(TAB_CARD_MONOGRAM_TAG)
                // Beside the title, its initial read out would only repeat it.
                .then(if (small) Modifier.clearAndSetSemantics {} else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        val initial = (card.host.ifEmpty { card.title }).firstOrNull { it.isLetterOrDigit() }?.uppercase()
        if (initial != null) {
            val type = FetchTheme.typography
            Text(text = initial, style = if (small) type.caption else type.title, color = ink, maxLines = 1)
        } else {
            Icon(
                imageVector = if (isPrivate) FetchIcons.Private else FetchIcons.Plus,
                contentDescription = null,
                tint = ink,
                modifier = Modifier.size(size / 2),
            )
        }
    }
}

/** A tab's [picture], or a calm stand-in with its site's icon or initial while there is none. */
@Composable
internal fun TabPictureContent(
    card: TabCard,
    isPrivate: Boolean,
    picture: ImageBitmap?,
    modifier: Modifier = Modifier,
    tag: String? = null,
) {
    val colors = FetchTheme.colors
    if (picture != null) {
        Image(
            bitmap = picture,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopCenter,
            modifier = if (tag != null) modifier.testTag(tag) else modifier,
        )
        return
    }
    Column(
        modifier = modifier.background(if (isPrivate) colors.privateSurface else colors.background),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FetchTheme.spacing.sm, Alignment.CenterVertically),
    ) {
        SiteIcon(card, isPrivate, MONOGRAM_SIZE)
        if (card.host.isNotEmpty()) {
            Text(
                text = card.host,
                style = FetchTheme.typography.caption,
                color = colors.contentMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = FetchTheme.spacing.sm),
            )
        }
    }
}

@Composable
private fun EmptyState(
    isPrivate: Boolean,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Box(modifier.fillMaxSize().padding(bottom = bottomPadding), contentAlignment = Alignment.BottomCenter) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = EMPTY_MAX_WIDTH)
                    .padding(horizontal = spacing.gutter, vertical = spacing.xxl)
                    .testTag(if (isPrivate) PRIVATE_TABS_EMPTY_TAG else TABS_EMPTY_TAG),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (isPrivate) {
                Icon(imageVector = FetchIcons.Private, contentDescription = null, tint = colors.privateAccent)
            }
            Text(
                text = stringResource(if (isPrivate) R.string.tabs_private_empty_title else R.string.tabs_empty_title),
                style = FetchTheme.typography.display,
                color = colors.content,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(if (isPrivate) R.string.tabs_private_empty_body else R.string.tabs_empty_body),
                style = FetchTheme.typography.bodySmall,
                color = colors.contentMuted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun UndoBar(
    text: String,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.pill)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(start = spacing.lg, end = spacing.xs)
                .heightIn(min = spacing.touchTarget + spacing.pillInset * 2)
                .testTag(TAB_UNDO_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = FetchTheme.typography.label,
            color = colors.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier =
                Modifier
                    .heightIn(min = spacing.touchTarget)
                    .clip(FetchTheme.shapes.pillInner)
                    .clickable(role = Role.Button, onClick = onUndo)
                    .padding(horizontal = spacing.lg),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = stringResource(R.string.tabs_undo), style = FetchTheme.typography.label, color = colors.accent)
        }
    }
}

/**
 * The Tabs / Private toggle on thick glass, then New tab as a floating action button in the
 * set's accent, then Done (a caret down, back to the page) on its own glass, the two buttons at
 * the toggle's height with corners concentric to it.
 */
@Composable
private fun Dock(
    normalCount: Int,
    privateCount: Int,
    showingPrivate: Boolean,
    actions: TabSwitcherActions,
    transition: TabSwitcherTransition?,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val glass = FetchTheme.glass
    val shapes = FetchTheme.shapes
    // Over a bar, the toggle's glass is the shell that grows out of the bar's pill.
    val shell = transition?.bar != null
    val controlHeight = spacing.touchTarget + spacing.pillInset * 2
    val newTabSpot = rememberDockSpot(transition)
    val doneSpot = rememberDockSpot(transition)
    Row(
        modifier = Modifier.fillMaxWidth().testTag(TAB_DOCK_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .testTag(TAB_SEGMENTS_TAG)
                    .then(
                        if (shell) {
                            Modifier.onGloballyPositioned { transition.togglePlaced(it) }
                        } else {
                            Modifier.fetchGlassThick(glass, shapes.pill)
                        },
                    ).dockSegments(transition, shapes.radii.pill)
                    .padding(spacing.pillInset)
                    .selectableGroup(),
        ) {
            Segment(
                label = stringResource(R.string.tabs_segment_regular),
                count = normalCount,
                description =
                    pluralStringResource(
                        R.plurals.tabs_segment_regular_description,
                        normalCount,
                        normalCount,
                    ),
                selected = !showingPrivate,
                isPrivate = false,
                onClick = { actions.onShowPrivate(false) },
                modifier = Modifier.weight(1f).testTag(TAB_SEGMENT_REGULAR_TAG),
            )
            Segment(
                label = stringResource(R.string.tabs_segment_private),
                count = privateCount,
                description =
                    pluralStringResource(
                        R.plurals.tabs_segment_private_description,
                        privateCount,
                        privateCount,
                    ),
                selected = showingPrivate,
                isPrivate = true,
                onClick = { actions.onShowPrivate(true) },
                modifier = Modifier.weight(1f).testTag(TAB_SEGMENT_PRIVATE_TAG),
            )
        }
        DockButton(
            label = stringResource(if (showingPrivate) R.string.menu_new_private_tab else R.string.menu_new_tab),
            onClick = actions.onNewTab,
            size = controlHeight,
            fill = if (showingPrivate) colors.privateAccent else colors.accent,
            modifier =
                Modifier
                    .onGloballyPositioned { transition?.newTabButton = it.boundsInRoot() }
                    .dockArrival(transition, newTabSpot, opens = true)
                    .testTag(TAB_NEW_TAG),
        ) {
            Icon(
                imageVector = FetchIcons.Plus,
                contentDescription = null,
                tint = if (showingPrivate) colors.onPrivateAccent else colors.onAccent,
            )
        }
        DockButton(
            label = stringResource(R.string.tabs_done),
            onClick = actions.onDismiss,
            size = controlHeight,
            modifier = Modifier.dockArrival(transition, doneSpot).testTag(TAB_DONE_TAG),
        ) {
            Icon(imageVector = FetchIcons.ChevronDown, contentDescription = null, tint = colors.content)
        }
    }
}

/**
 * A square at the toggle's height, tappable all over: thick glass, or solid [fill] with no glass
 * or outline for the one action that stands out.
 */
@Composable
private fun DockButton(
    label: String,
    onClick: () -> Unit,
    size: Dp,
    modifier: Modifier = Modifier,
    fill: Color? = null,
    content: @Composable () -> Unit,
) {
    val shape = FetchTheme.shapes.pill
    Box(
        modifier =
            modifier
                .size(size)
                .then(
                    if (fill == null) {
                        Modifier.fetchGlassThick(FetchTheme.glass, shape)
                    } else {
                        Modifier.clip(shape).background(fill)
                    },
                ).clip(shape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun Segment(
    label: String,
    count: Int,
    description: String,
    selected: Boolean,
    isPrivate: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val fill by animateColorAsState(
        targetValue =
            when {
                !selected -> colors.accentSubtle.copy(alpha = 0f)
                isPrivate -> colors.privateAccent
                else -> colors.accentSubtle
            },
        animationSpec = motion.quick(),
        label = "segment fill",
    )
    val content = if (selected && isPrivate) colors.onPrivateAccent else colors.content
    Row(
        modifier =
            modifier
                .heightIn(min = spacing.touchTarget)
                .clip(FetchTheme.shapes.pillInner)
                .background(fill)
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .semantics { contentDescription = description }
                .padding(horizontal = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs, Alignment.CenterHorizontally),
    ) {
        if (isPrivate) {
            Icon(
                imageVector = FetchIcons.Private,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = label,
            style = FetchTheme.typography.label,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            text = count.toString(),
            style = FetchTheme.typography.caption,
            color = if (selected && isPrivate) colors.onPrivateAccent else colors.contentMuted,
            maxLines = 1,
        )
    }
}

private val NoPictureChanges: StateFlow<Long> = MutableStateFlow(0L)

/**
 * How many columns of cards fit [available] width with [gap] between them: as many as stay at
 * least [CARD_MIN_WIDTH] wide, two on a phone and up to four on an unfolded Fold or a tablet,
 * so cards never grow to the size of the screen they picture. The grid fills from the bottom
 * whatever the count; a short set leaves the top empty.
 */
internal fun switcherColumns(
    available: Dp,
    gap: Dp,
): Int = ((available + gap) / (CARD_MIN_WIDTH + gap)).toInt().coerceIn(MIN_COLUMNS, MAX_COLUMNS)

/** [switcherColumns] of the grid's width, as equal columns (as [GridCells.Fixed] shares them). */
private data object SwitcherColumns : GridCells {
    override fun Density.calculateCrossAxisCellSizes(
        availableSize: Int,
        spacing: Int,
    ): List<Int> {
        val count = switcherColumns(availableSize.toDp(), spacing.toDp())
        val cells = availableSize - spacing * (count - 1)
        val size = cells / count
        val remainder = cells % count
        return List(count) { size + if (it < remainder) 1 else 0 }
    }
}

private const val MIN_COLUMNS = 2
private const val MAX_COLUMNS = 4
internal val CARD_MIN_WIDTH = 180.dp

/** Taller than wide, like the phone page each card pictures. */
private const val CARD_ASPECT = 0.74f
private const val DISMISS_FRACTION = 0.4f
private const val SWIPE_FADE = 0.7f

/** The undo bar fades over the upper part of its way, so it is gone before it stands behind the dock. */
private const val UNDO_FADE_FROM = 0.35f
private const val UNDO_FADE_OVER = 0.55f

/** Pixels per second past which a sideways fling closes a card, whatever its distance. */
private const val FLING_VELOCITY = 1_800f
private val ACTIVE_RING = 2.5.dp
private val MONOGRAM_SIZE = 48.dp
private val HEADER_ICON_SIZE = 24.dp
private val DOCK_MAX_WIDTH = 480.dp

/** Four cards of about 240 dp across, with their gaps and the gutters. */
private val GRID_MAX_WIDTH = 1040.dp
private val EMPTY_MAX_WIDTH = 360.dp

const val TAB_SWITCHER_TAG = "tab_switcher"
const val TAB_GRID_TAG = "tab_grid"
const val PRIVATE_TAB_GRID_TAG = "tab_grid_private"
const val TAB_CARD_TAG = "tab_card"
const val TAB_CARD_MONOGRAM_TAG = "tab_card_monogram"
const val TAB_PICTURE_TAG = "tab_picture"
const val TAB_DOCK_TAG = "tab_dock"
const val TAB_SEGMENTS_TAG = "tab_segments"
const val TAB_SEGMENT_REGULAR_TAG = "tab_segment_regular"
const val TAB_SEGMENT_PRIVATE_TAG = "tab_segment_private"
const val TAB_NEW_TAG = "tab_new"
const val TAB_DONE_TAG = "tab_done"
const val TAB_UNDO_TAG = "tab_undo"
const val TABS_EMPTY_TAG = "tabs_empty"
const val PRIVATE_TABS_EMPTY_TAG = "tabs_empty_private"
