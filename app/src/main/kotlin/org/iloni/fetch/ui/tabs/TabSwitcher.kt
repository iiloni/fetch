package org.iloni.fetch.ui.tabs

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.boundingRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.iloni.fetch.R
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.browser.TabGroup
import org.iloni.fetch.core.data.sites.siteOrigin
import org.iloni.fetch.core.design.FetchGlassMode
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchGlassBlurEnabled
import org.iloni.fetch.core.design.LocalFetchGlassState
import org.iloni.fetch.core.design.fetchGlassSource
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.FaviconPlate
import org.iloni.fetch.ui.HoldTooltip
import org.iloni.fetch.ui.HoldTooltipState
import org.iloni.fetch.ui.SelectionMark
import org.iloni.fetch.ui.bar.PillIconButton
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.floating.floatingBadge
import org.iloni.fetch.ui.holdToName
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.rememberSiteIcon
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
    /** Whether its page has a window of its own, which may be parked. */
    val isFloating: Boolean = false,
    /** Whether the user pinned it. Its card has a pin in the close button's place, and stands at the grid's end. */
    val isPinned: Boolean = false,
)

/** Pictures of tabs, read as the switcher shows them. */
interface TabPictures {
    /** Counts up whenever a picture changes, so cards read theirs again. */
    val changes: StateFlow<Long>

    /** Whether the tab has a picture, though [load] may take a moment to read it. */
    fun has(tabId: String): Boolean = cached(tabId) != null

    /** The picture if it is at hand, for the first frame. */
    fun cached(tabId: String): ImageBitmap? = null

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
    /** Closes every tab of the set showing, but for pinned regular ones. */
    val onCloseAll: () -> Unit,
    val onUndo: () -> Unit,
    val onDismiss: () -> Unit,
    val onCloseSelected: (List<String>) -> Unit = {},
    val onGroupSelected: (List<String>) -> Unit = {},
    val onBookmarkSelected: (List<String>) -> Unit = {},
    /** Shows two tabs in split view; null where there is no room for it. */
    val onSplitSelected: ((first: String, second: String) -> Unit)? = null,
    /** Has a tab's page stand in a floating window; null where there is no room for one. */
    val onFloat: ((tabId: String) -> Unit)? = null,
    /** Pins tabs, or has pinned ones be ordinary ones again. */
    val onPin: (tabIds: List<String>, pin: Boolean) -> Unit = { _, _ -> },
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
 * ([undoTabs]) are the caller's.
 *
 * Grouped tabs lie on their group's card, whose header folds them away (ADR 0007). Holding a card or a
 * header, or the button at the top left, starts a [selection]: a drag on from there or taps choose tabs, and
 * the dock turns into the bar of what can be done with them ([DockMorph]).
 *
 * To [pick] the other tab of a split view, or one for the page to float over, the same cards show around the page, only to choose from, and the dock says so
 * in the toggle's place ([PickFaces]).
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
    /** The regular tabs just closed that can still be brought back. */
    undoTabs: List<TabCard> = emptyList(),
    /** How many pinned tabs stayed as Close all closed those. */
    undoKept: Int = 0,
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
    /** Shows the cards for one to be chosen, around the page it goes beside or behind. */
    pick: TabPick? = null,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val density = LocalDensity.current
    val background by animateColorAsState(
        targetValue = if (showingPrivate) colors.privateSurface else colors.background,
        animationSpec = FetchTheme.motion.quick(),
        label = "switcher background",
    )
    val title =
        stringResource(
            when {
                pick != null -> pick.place.title
                showingPrivate -> R.string.tabs_private_title
                else -> R.string.tabs_title
            },
        )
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
    val tooltips = remember { HoldTooltipState() }
    // One for each set: both have their grids for a moment as the one fades into the other.
    val regularCover = remember { SwitcherCover() }
    val privateCover = remember { SwitcherCover() }
    val morph = rememberDockMorph(selection.isActive, selectionBack)
    val picker = transition?.picker.takeIf { pick != null }
    val room =
        picker?.let {
            val page = it.pageAt(1f).boundingRect
            when {
                it.isAbove -> PageRoom(top = page.bottom.roundToInt())
                it.slot == SplitSlot.First -> PageRoom(left = page.right.roundToInt())
                else -> PageRoom(right = (it.pageAt(0f).right - page.left).roundToInt())
            }
        }
    transition?.dock = morph
    val undo = rememberUndoRoom(shown = undoTabs.isNotEmpty(), leaving = leaving, barHeight = controlHeight)
    if (transition != null) {
        val pageInsets = pageInsets()
        val covered = with(density) { dockHeight.roundToPx() } + if (undo.isPresent) undo.fullPx else 0
        SideEffect {
            transition.pageInsetsPx = pageInsets
            transition.dockHeightPx = covered
        }
    }

    // As the bar has it, over the page rather than over the switcher.
    val pageGlass = FetchTheme.glass
    CompositionLocalProvider(
        LocalFetchGlassState provides rememberHazeState(),
        LocalFetchGlassBlurEnabled provides liveBlur,
    ) {
        val glass = FetchTheme.glass
        val pull = transition?.pull
        val showsTarget = pull != null && rememberShowsTarget(pull)
        if (pull != null) FollowAim(pull)
        // The target lies between the cards and the page in hand, which the dock's glass blurs together.
        val underTarget = rememberHazeState()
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
                    .aroundPage(transition)
                    .underNewTab(transition?.newTab)
                    .background(background),
            )
            if (transition != null && transition.flying && transition.byFinger) HeldStatusBar(transition)
            Box(
                Modifier
                    .fillMaxSize()
                    .switcherTransition(transition)
                    .fetchGlassSource(glass)
                    .aroundPage(transition)
                    // Inside the source, so the dock's glass sees the new tab's page there too.
                    .underNewTab(transition?.newTab),
            ) {
                AnimatedContent(
                    targetState = showingPrivate,
                    transitionSpec = { fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()) },
                    contentAlignment = Alignment.Center,
                    label = "switcher set",
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .then(
                                if (showsTarget &&
                                    glass.mode == FetchGlassMode.Blur
                                ) {
                                    Modifier.hazeSource(underTarget)
                                } else {
                                    Modifier
                                },
                            ).switcherZoom(transition)
                            .onPlaced { transition?.cardsPlaced(it) },
                ) { private ->
                    TabGrid(
                        tabs = if (private) privateTabs else normalTabs,
                        groups = if (private) privateGroups else normalGroups,
                        shownTabs = shownTabs,
                        isPrivate = private,
                        pictures = pictures,
                        actions = actions,
                        selection = selection,
                        tooltips = tooltips,
                        cover = if (private) privateCover else regularCover,
                        bottomPadding = dockHeight + spacing.lg,
                        undo = undo,
                        transition = transition,
                        leaving = leaving,
                        pick = pick,
                        room = room,
                    )
                }
                if (pull != null && showsTarget) {
                    CompositionLocalProvider(LocalFetchGlassState provides underTarget) {
                        DropZones(transition, pull, showingPrivate)
                    }
                }
                if (transition != null && transition.flying) {
                    if (transition.heroes.size > 1) HandleStandIn(transition)
                    for (hero in transition.heroes) {
                        key(hero) {
                            val id = hero.tabId
                            val privateCard = privateTabs.firstOrNull { it.id == id }
                            val card =
                                privateCard ?: normalTabs.firstOrNull { it.id == id }
                                    ?: pick?.page?.takeIf { it.id == id }
                            if (card != null) {
                                // One far out of sight is not there to have read it.
                                val own = if (!hero.isInSight) rememberTabPicture(id, pictures).value else null
                                SwitcherHero(
                                    transition = transition,
                                    hero = hero,
                                    card = card,
                                    isPrivate = privateCard != null || (hero.lands && showingPrivate),
                                    isFocused = hero.tabId == transition.heroTabId,
                                    picture = own?.image ?: transition.pictures[id],
                                    isAwaited = own?.isAwaited ?: (id in transition.awaited),
                                )
                            }
                        }
                    }
                }
            }
            // Before the dock, so the bar slides out from behind it and back.
            if (undo.isPresent) {
                // Keeps what it said on the bar while it leaves.
                val last = remember { arrayOf(undoTabs to undoKept) }
                if (undoTabs.isNotEmpty()) last[0] = undoTabs to undoKept
                UndoBar(
                    closed = last[0].first,
                    kept = last[0].second,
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
                hasTabs = shown.isNotEmpty() && pick == null,
                isPrivate = showingPrivate,
                keepsPinned = !showingPrivate && shown.any { it.isPinned },
                cover = if (showingPrivate) privateCover else regularCover,
                tooltips = tooltips,
                onSelect = { if (!leaving) selection.start() },
                onEndSelection = selection::end,
                onCloseAll = actions.onCloseAll,
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
                        ).padding(horizontal = spacing.gutter, vertical = spacing.sm)
                        .graphicsLayer { alpha = transition?.topBarAlpha ?: 1f },
            )
            if (transition?.bar != null) {
                StripStandIn(transition)
                NavigationStandIn(transition, pageGlass)
                DockShell(transition, pageGlass)
            }
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .besidePage(room)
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
                // Over a bar, the glass is the shell that grows out of the bar's pill.
                if (transition?.bar == null) DockGlass(morph, Modifier.matchParentSize())
                Dock(
                    normalCount = normalTabs.size,
                    privateCount = privateTabs.size,
                    showingPrivate = showingPrivate,
                    actions = actions,
                    transition = transition,
                    morph = morph,
                    picks = pick != null,
                    pickPlace = transition?.picker?.place ?: TabPickPlace.Pane,
                    tooltips = tooltips,
                    // Whichever is on its way out lies under the other, past touching.
                    modifier = Modifier.align(Alignment.BottomCenter).zIndex(if (morph.selecting) 0f else 1f),
                )
                if (morph.hasBar) {
                    BulkBar(
                        tabs = shown,
                        selection = selection,
                        actions = actions,
                        height = controlHeight,
                        back = selectionBack,
                        modifier =
                            Modifier
                                .onGloballyPositioned { transition?.bulkPlaced(it) }
                                .barFace(morph, FetchTheme.shapes.radii.pill),
                    )
                }
            }
            if (pick != null && !leaving) {
                val label = stringResource(R.string.split_pick_page)
                // Where the page rests, over all of it: it is a picture meanwhile, and touching it brings it back.
                Box(
                    Modifier
                        .standsAt { transition?.picker?.pageAt(1f)?.boundingRect }
                        .clickable(
                            interactionSource = null,
                            indication = null,
                            role = Role.Button,
                            onClick = actions.onDismiss,
                        ).semantics { contentDescription = label }
                        .testTag(TAB_PICK_PAGE_TAG),
                )
            }
            if (pull != null && showsTarget) DropName(transition, pull)
            HoldTooltip(tooltips)
        }
    }
}

/**
 * The undo bar above the dock and the room the cards make for it, both on one [progress]: the
 * cards rise as the bar comes in and follow it down as it goes, whether its time is up or the
 * tab came back. [progress] is read while placing and drawing, never while composing.
 */
@Stable
internal class UndoRoom(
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

/**
 * A tab's card. [selected] says whether it is chosen while selecting, and is null otherwise. One that lies
 * on its group's card ([inGroup]) needs no line around it to stand out.
 */
@Composable
internal fun TabCardView(
    card: TabCard,
    inGroup: Boolean,
    isPrivate: Boolean,
    pictures: TabPictures?,
    selected: Boolean?,
    tooltips: HoldTooltipState,
    onClick: () -> Unit,
    /** Null, with [onClose], for a card that is only there to be chosen. */
    onHold: (() -> Unit)?,
    onClose: ((String) -> Unit)?,
    transition: TabSwitcherTransition?,
    modifier: Modifier = Modifier,
    /** Offered to assistive technology alone. */
    pickPlace: TabPickPlace = TabPickPlace.Pane,
    onFloat: ((String) -> Unit)? = null,
    /** A pinned card's button unpins it. To pin one is offered to assistive technology alone; others hold the card, which selects it. */
    onPin: ((List<String>, Boolean) -> Unit)? = null,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val pinnedLabel = stringResource(R.string.tab_pinned_state)
    // What the card's button does not do.
    val otherAction = stringResource(if (card.isPinned) R.string.menu_close_tab else R.string.tab_pin)
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    val shape = FetchTheme.shapes.card
    val title = card.title.ifEmpty { stringResource(R.string.tab_untitled) }
    val floatingLabel = stringResource(R.string.floating_tab_state)
    val floatLabel = stringResource(R.string.floating_open)
    val ring =
        when {
            selected ?: card.isActive -> {
                Modifier.border(ACTIVE_RING, if (isPrivate) colors.privateAccent else colors.accent, shape)
            }

            inGroup -> {
                Modifier
            }

            else -> {
                Modifier.border(1.dp, colors.border, shape)
            }
        }

    var width by remember { mutableIntStateOf(0) }
    var offset by remember { mutableFloatStateOf(0f) }
    var pastThreshold by remember { mutableStateOf(false) }
    val threshold = width * DISMISS_FRACTION

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .onSizeChanged { width = it.width }
                .graphicsLayer {
                    translationX = offset
                    val swiped = if (width > 0) 1f - (abs(offset) / width).coerceAtMost(1f) * SWIPE_FADE else 1f
                    alpha = swiped * (transition?.cardAlpha(card.id) ?: 1f)
                }.draggable(
                    orientation = Orientation.Horizontal,
                    enabled = selected == null && onClose != null,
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
                        if (dismiss && onClose != null) {
                            // At once: the grid fades the card out from where it was let go.
                            onClose(card.id)
                        } else {
                            animate(offset, 0f, animationSpec = motion.bar()) { value, _ -> offset = value }
                        }
                    },
                ).clip(shape)
                .background(colors.surface)
                .then(ring)
                .combinedClickable(
                    role =
                        when {
                            selected != null -> Role.Checkbox
                            onClose == null -> Role.Button
                            else -> Role.Tab
                        },
                    onClickLabel = if (onClose == null) stringResource(pickPlace.choice) else null,
                    onLongClickLabel = stringResource(R.string.tab_select),
                    onLongClick = onHold,
                    // The switcher's own haptic marks the hold.
                    hapticFeedbackEnabled = false,
                    onClick = onClick,
                ).semantics {
                    if (selected != null) {
                        toggleableState = ToggleableState(selected)
                    } else if (onClose != null) {
                        this.selected = card.isActive
                    }
                    val states =
                        listOfNotNull(
                            pinnedLabel.takeIf { card.isPinned },
                            floatingLabel.takeIf { card.isFloating },
                        )
                    if (states.isNotEmpty()) stateDescription = states.joinToString()
                    if (selected == null) {
                        // A new tab page has nothing to float.
                        val float = onFloat.takeIf { !card.isFloating && card.url.isNotEmpty() }
                        val pin = onPin.takeIf { onClose != null }
                        customActions =
                            listOfNotNull(
                                pin?.let {
                                    CustomAccessibilityAction(otherAction) {
                                        if (card.isPinned) onClose?.invoke(card.id) else it(listOf(card.id), true)
                                        true
                                    }
                                },
                                float?.let {
                                    CustomAccessibilityAction(floatLabel) {
                                        it(card.id)
                                        true
                                    }
                                },
                            )
                    }
                }.testTag(TAB_CARD_TAG),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(spacing.touchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.padding(start = spacing.sm).floatingBadge(card.isFloating)) {
                SiteIcon(card, isPrivate, HEADER_ICON_SIZE)
            }
            Text(
                text = title,
                style = FetchTheme.typography.tabTitle,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = spacing.sm),
            )
            if (selected != null) {
                Box(Modifier.size(spacing.touchTarget), contentAlignment = Alignment.Center) {
                    SelectionMark(selected = selected, isPrivate = isPrivate)
                }
            } else if (card.isPinned) {
                // Where the card is only there to be chosen, it merely says so.
                if (onPin == null) {
                    Box(Modifier.size(spacing.touchTarget), contentAlignment = Alignment.Center) {
                        Icon(FetchIcons.PinFilled, contentDescription = null, tint = colors.contentMuted)
                    }
                } else {
                    PillIconButton(
                        icon = FetchIcons.PinFilled,
                        label = stringResource(R.string.tab_unpin_named, title),
                        onClick = { onPin(listOf(card.id), false) },
                        modifier = Modifier.testTag(TAB_CARD_PIN_TAG),
                        tooltips = tooltips,
                    )
                }
            } else if (onClose != null) {
                PillIconButton(
                    icon = FetchIcons.Close,
                    label = stringResource(R.string.tab_close, title),
                    onClick = { onClose(card.id) },
                    tooltips = tooltips,
                )
            } else {
                Spacer(Modifier.width(spacing.sm))
            }
        }
        val picture by rememberTabPicture(card.id, pictures)
        if (transition != null) {
            // The hero shows what the card shows, and lands where the card shows it.
            DisposableEffect(transition, card.id) { onDispose { transition.forget(card.id) } }
            SideEffect {
                picture.image?.let { if (transition.pictures[card.id] !== it) transition.pictures[card.id] = it }
                if (!picture.isAwaited) {
                    transition.awaited.remove(card.id)
                } else if (card.id !in transition.awaited) {
                    transition.awaited[card.id] = Unit
                }
            }
        }
        TabPictureContent(
            card = card,
            isPrivate = isPrivate,
            picture = picture.image,
            awaited = picture.isAwaited,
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

/** A tab's picture as far as its card knows: [isAwaited] while there is one that has yet to be read. */
@Immutable
private data class CardPicture(
    val image: ImageBitmap?,
    val isAwaited: Boolean,
)

/** [tabId]'s picture from [pictures], read again whenever it changes, the last one staying until then. */
@Composable
private fun rememberTabPicture(
    tabId: String,
    pictures: TabPictures?,
): State<CardPicture> {
    val version by (pictures?.changes ?: NoPictureChanges).collectAsState()
    val first =
        remember(pictures, tabId) {
            val cached = pictures?.cached(tabId)
            CardPicture(cached, isAwaited = cached == null && pictures?.has(tabId) == true)
        }
    return produceState(first, pictures, tabId, version) {
        val loaded = pictures?.load(tabId)
        // The one shown already comes in a new wrapper, which is no reason to compose the card again.
        val isSame = loaded != null && loaded.asAndroidBitmap() === value.image?.asAndroidBitmap()
        // A closed tab's picture is gone at once, while its card still fades out with it.
        val isLeaving = loaded == null && value.image != null
        if (!isSame && !isLeaving) value = CardPicture(loaded, isAwaited = false)
    }
}

/**
 * The site's icon, or a disc with its host's initial while there is none, [size] across. One still being read
 * has its empty plate until then, rather than a glimpse of the initial.
 */
@Composable
private fun SiteIcon(
    card: TabCard,
    isPrivate: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val icon = rememberSiteIcon(remember(card.url) { listOfNotNull(siteOrigin(card.url)) }, isPrivate)
    if (icon.image != null || icon.isAwaited) {
        FaviconPlate(icon = icon.image, size = size, modifier = modifier, ring = FetchTheme.colors.border)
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

/**
 * A tab's [picture], or a calm stand-in with its site's icon or initial while there is none. One that is
 * [awaited] has only the stand-in's ground until it is there, rather than a glimpse of the stand-in.
 */
@Composable
internal fun TabPictureContent(
    card: TabCard,
    isPrivate: Boolean,
    picture: ImageBitmap?,
    modifier: Modifier = Modifier,
    awaited: Boolean = false,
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
        if (awaited) return@Column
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
internal fun EmptyState(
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

/**
 * What was just [closed], a single tab by its site's icon and title, and the way to take that back. Pinned tabs that
 * Close all [kept] are told of too.
 */
@Composable
private fun UndoBar(
    closed: List<TabCard>,
    kept: Int,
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
        val single = closed.singleOrNull().takeIf { kept == 0 }
        if (single != null) SiteIcon(single, isPrivate = false, HEADER_ICON_SIZE, Modifier.padding(end = spacing.sm))
        Text(
            text =
                if (single != null) {
                    stringResource(R.string.tabs_closed, single.title.ifEmpty { stringResource(R.string.tab_untitled) })
                } else if (kept > 0) {
                    pluralStringResource(R.plurals.tabs_closed_count_kept, closed.size, closed.size, kept)
                } else {
                    pluralStringResource(R.plurals.tabs_closed_count, closed.size, closed.size)
                },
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
 * the toggle's height with corners concentric to it. While it [picks] a tab for a [place][pickPlace], the toggle's glass
 * says what to do, and Done is × ([PickFaces]).
 */
@Composable
private fun Dock(
    normalCount: Int,
    privateCount: Int,
    showingPrivate: Boolean,
    actions: TabSwitcherActions,
    transition: TabSwitcherTransition?,
    morph: DockMorph,
    picks: Boolean,
    pickPlace: TabPickPlace,
    tooltips: HoldTooltipState,
    modifier: Modifier = Modifier,
) {
    val colors = FetchTheme.colors
    val spacing = FetchTheme.spacing
    val shapes = FetchTheme.shapes
    val controlHeight = spacing.touchTarget + spacing.pillInset * 2
    val newTabSpot = rememberDockSpot(transition, morph, coveredFrom = NEW_TAB_COVERED)
    val doneSpot = rememberDockSpot(transition, morph, coveredFrom = DONE_COVERED)
    val faces = rememberPickFaces(picks)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .then(
                    if (morph.selecting) {
                        Modifier.clearAndSetSemantics {}
                    } else {
                        Modifier.testTag(if (picks) TAB_PICK_BAR_TAG else TAB_DOCK_TAG)
                    },
                ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .testTag(TAB_SEGMENTS_TAG)
                    .onSizeChanged { morph.togglePx = it.width }
                    .onGloballyPositioned { transition?.togglePlaced(it) }
                    .toggleFace(morph)
                    .dockSegments(transition, shapes.radii.pill)
                    .padding(spacing.pillInset),
        ) {
            if (faces.hasOwn) {
                Row(
                    Modifier
                        .dockFace { faces.own }
                        .then(if (picks) Modifier.clearAndSetSemantics {} else Modifier.selectableGroup()),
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
            }
            if (faces.hasPick) {
                // Over the toggle on its way out, which is past touching.
                PickTitle(
                    pickPlace,
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = spacing.touchTarget)
                        .dockFace { faces.pick }
                        .then(if (picks) Modifier else Modifier.clearAndSetSemantics {}),
                )
            }
        }
        DockButton(
            label = stringResource(if (showingPrivate) R.string.menu_new_private_tab else R.string.menu_new_tab),
            onClick = actions.onNewTab,
            size = controlHeight,
            tooltips = tooltips,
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
            label = stringResource(if (picks) pickPlace.cancel else R.string.tabs_done),
            onClick = actions.onDismiss,
            size = controlHeight,
            tooltips = tooltips,
            modifier =
                Modifier
                    .dockArrival(transition, doneSpot)
                    .testTag(if (picks) TAB_PICK_CANCEL_TAG else TAB_DONE_TAG),
        ) {
            Icon(
                imageVector = FetchIcons.ChevronDown,
                contentDescription = null,
                tint = colors.content,
                modifier = Modifier.dockFace { faces.own },
            )
            Icon(
                imageVector = FetchIcons.Close,
                contentDescription = null,
                tint = colors.content,
                modifier = Modifier.dockFace { faces.pick },
            )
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
    tooltips: HoldTooltipState,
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
                .holdToName(tooltips, label, onClick = onClick)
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

private const val MIN_COLUMNS = 2
private const val MAX_COLUMNS = 4
internal val CARD_MIN_WIDTH = 180.dp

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

/** How far the glass can be on its way over New tab and Done for each still to stand there. */
private const val NEW_TAB_COVERED = 0.15f
private const val DONE_COVERED = 0.45f

private val EMPTY_MAX_WIDTH = 360.dp

const val TAB_SWITCHER_TAG = "tab_switcher"
const val TAB_GRID_TAG = "tab_grid"
const val PRIVATE_TAB_GRID_TAG = "tab_grid_private"
const val TAB_CARD_TAG = "tab_card"
const val TAB_CARD_PIN_TAG = "tab_card_pin"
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
