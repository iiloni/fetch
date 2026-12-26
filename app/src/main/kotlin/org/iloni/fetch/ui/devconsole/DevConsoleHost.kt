package org.iloni.fetch.ui.devconsole

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassThick
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.LayoutTierPolicy
import org.iloni.fetch.tier.WindowGeometry
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.KeyboardPrivacy
import org.iloni.fetch.ui.browser.MenuItem
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.LibraryIconButton
import org.iloni.fetch.ui.library.LibraryMenuButton
import org.iloni.fetch.ui.library.LibraryPlaces
import org.iloni.fetch.ui.window.EdgeWindow
import org.iloni.fetch.ui.window.EdgeWindowGrip
import org.iloni.fetch.ui.window.EdgeWindowSizes
import org.iloni.fetch.ui.window.EdgeWindowSizing
import org.iloni.fetch.ui.window.EdgeWindowState
import org.iloni.fetch.ui.window.ParkHandleIcon
import org.iloni.fetch.ui.window.ScreenEdge
import org.iloni.fetch.ui.window.edge
import org.iloni.fetch.ui.window.keepsSidewaysDrags
import org.iloni.fetch.ui.window.offersParking
import org.iloni.fetch.ui.window.parksWhenPushed
import org.iloni.fetch.ui.window.rememberEdgeWindowState
import org.iloni.fetch.ui.window.sideWindowSize
import kotlin.math.roundToInt

/** The page the dev console is open for. */
internal data class DevConsolePage(
    /** Null on a new tab page. */
    val host: String?,
    val isPrivate: Boolean,
    val onReload: () -> Unit,
    val isLoading: Boolean = false,
)

/**
 * The dev console's window: at the top of a phone, and at a [side] of a wider screen ([devConsoleEdge]), with the [page]
 * in use around it. It makes way while something else has the screen ([aside]), and at the top for the page's own keyboard, but goes on
 * looking at the page meanwhile. [parkedSide] is where a library window is parked, whose handle it stands above.
 * At the top its handle is under the status bar, and light if [icons there are dark][hasDarkStatusIcons].
 */
@Composable
internal fun DevConsoleHost(
    state: DevConsoleState,
    page: DevConsolePage,
    window: WindowGeometry,
    side: UrlPillSide,
    barRoom: Dp,
    aside: Boolean,
    handleShown: Boolean,
    hasDarkStatusIcons: Boolean,
    modifier: Modifier = Modifier,
    parkedSide: UrlPillSide? = null,
) {
    val focusManager = LocalFocusManager.current
    val haptics = FetchTheme.haptics
    val edge = devConsoleEdge(window, side, state.isAcross)
    var hasFocus by remember { mutableStateOf(false) }
    val edgeWindow =
        rememberEdgeWindowState(
            edge = edge,
            open = state.isOpen,
            parked = state.isParked,
            aside = aside || keyboardCrowds(state, hasFocus),
            onPark = { parked ->
                if (parked) focusManager.clearFocus()
                state.isParked = parked
            },
            back = state.windowBack,
        )
    SideEffect { state.window = edgeWindow }
    // As the library's windows have it: pulled back in, it gives the finger its own.
    LaunchedEffect(state.isOpen) { if (state.isOpen && !state.isParked) haptics.sheetOpen() }
    BackPreviewSurface(state.windowBack, open = state.isOpen && !state.isParked)
    val errors = state.console.errors
    EdgeWindow(
        state = edgeWindow,
        title =
            if (errors == 0) {
                stringResource(R.string.devconsole_title)
            } else {
                pluralStringResource(R.plurals.devconsole_title_errors, errors, errors)
            },
        sizing = DevConsoleSizing,
        barRoom = barRoom,
        onClose = state::close,
        modifier = modifier,
        // At the top it is out of the way of all that comes up at the bottom.
        handleShown = handleShown || !edge.isSide,
        handleShift = if (parkedSide != null && parkedSide.edge == edge) -HANDLE_APART else 0.dp,
        isHandleDark = if (edge.isSide) FetchTheme.colors.isDark else !hasDarkStatusIcons,
        handle = {
            ParkHandleIcon(FetchIcons.Terminal)
            if (errors > 0) ErrorCount(errors)
        },
    ) {
        DisposableEffect(Unit) { onDispose { hasFocus = false } }
        KeyboardPrivacy(page.isPrivate) {
            DevConsolePanel(state, edgeWindow, page, Modifier.onFocusChanged { hasFocus = it.hasFocus })
        }
    }
}

/**
 * Where the console stands: at the top where the page is taller than it is wide, and at a side where a window at the
 * top would leave too little of either. That goes for a phone on its side too.
 */
internal fun devConsoleEdge(
    window: WindowGeometry,
    side: UrlPillSide,
    isAcross: Boolean,
): ScreenEdge {
    val isWide = window.widthDp > window.heightDp && window.widthDp >= SIDE_FROM_WIDTH
    if (LayoutTierPolicy.tier(window) != LayoutTier.Expanded && !isWide) return ScreenEdge.Top
    return if ((side == UrlPillSide.Left) != isAcross) ScreenEdge.Left else ScreenEdge.Right
}

internal val DevConsoleSizing: EdgeWindowSizing = { edge, clear ->
    if (edge.isSide) {
        EdgeWindowSizes(
            least = SIDE_LEAST,
            first = sideWindowSize(clear).width,
            most = minOf(clear.width * SIDE_MOST_SHARE, SIDE_MOST, clear.width - SIDE_LEAST),
        )
    } else {
        EdgeWindowSizes(
            least = TOP_LEAST,
            first = (clear.height * TOP_FIRST_SHARE).coerceIn(TOP_LEAST, TOP_FIRST_MOST),
            most = clear.height * TOP_MOST_SHARE,
        )
    }
}

/**
 * Whether the page's own keyboard leaves too little of the page between it and the console at the top. A keyboard that
 * the console has just let go of is still in sight for a moment, which is nothing to make way for.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun keyboardCrowds(
    state: DevConsoleState,
    hasFocus: Boolean,
): Boolean {
    val density = LocalDensity.current
    val height by rememberUpdatedState(LocalWindowInfo.current.containerSize.height)
    val focused by rememberUpdatedState(hasFocus)
    val keyboard = WindowInsets.ime
    val settled = WindowInsets.imeAnimationTarget
    val isCrowded by remember(state, density, keyboard, settled) {
        derivedStateOf {
            val window = state.window?.takeIf { it.edge == ScreenEdge.Top && state.isOpen && !state.isParked }
            window != null && !focused && settled.getBottom(density) > 0 &&
                window.leavesTooLittle(height - keyboard.getBottom(density), density)
        }
    }
    var makesWay by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        snapshotFlow { isCrowded }.collectLatest {
            if (it) delay(KEYBOARD_SETTLE_MS)
            makesWay = it
        }
    }
    return makesWay
}

private fun EdgeWindowState.leavesTooLittle(
    keyboardTop: Int,
    density: Density,
): Boolean = keyboardTop - rest.bottom < with(density) { PAGE_LEAST.toPx() }

@Composable
private fun ErrorCount(count: Int) {
    val colors = FetchTheme.colors
    Text(
        text = if (count > MOST_COUNTED) "$MOST_COUNTED+" else count.toString(),
        style = FetchTheme.typography.caption,
        color = colors.onDestructive,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier =
            Modifier
                .background(colors.destructive, CircleShape)
                .widthIn(min = 18.dp)
                .padding(horizontal = 5.dp),
    )
}

/** What is in the window: its header, and below it the tab that is chosen there. */
@Composable
private fun DevConsolePanel(
    state: DevConsoleState,
    window: EdgeWindowState,
    page: DevConsolePage,
    modifier: Modifier = Modifier,
) {
    val title = stringResource(R.string.devconsole_title)
    Column(
        modifier
            .fillMaxSize()
            .fetchGlassThick(FetchTheme.glass, FetchTheme.shapes.dockedSheet)
            // From anywhere, whichever tab is showing: its lists leave the window what they have no use for.
            .parksWhenPushed(window.park)
            .consumeTaps()
            .semantics { paneTitle = title }
            .testTag(DEV_CONSOLE_TAG),
    ) {
        DevConsoleHeader(state, window, page)
        // Its tabs show what the state has now, so one on its way out keeps nothing of the last page.
        LibraryPlaces(state.tab, Unit, Modifier.weight(1f).fillMaxWidth()) { tab, _ ->
            when (tab) {
                DevConsoleTab.Console -> ConsoleTab(state, page)
                DevConsoleTab.Network -> NetworkTab(state, page)
                DevConsoleTab.Storage -> StorageTab(state, page)
            }
        }
        // Here rather than in the tabs, so that it is still while they change.
        if (window.edge.isSide) Spacer(Modifier.size(FetchTheme.spacing.sm)) else EdgeWindowGrip(window)
    }
}

@Composable
private fun DevConsoleHeader(
    state: DevConsoleState,
    window: EdgeWindowState,
    page: DevConsolePage,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val title = stringResource(R.string.devconsole_title)
    val park = stringResource(R.string.library_park)
    Row(
        modifier
            .fillMaxWidth()
            // Clear of the window's round corner, which the first tab's fill would cross.
            .padding(start = DEV_CONSOLE_FILL_INSET, top = spacing.xs, end = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .offersParking(park)
                .semantics {
                    contentDescription = title
                    heading()
                },
        ) { DevConsoleTabs(state) }
        val items =
            listOfNotNull(
                MenuItem(
                    label = stringResource(R.string.devconsole_preserve),
                    icon = FetchIcons.Pin,
                    onClick = { state.isPreserved = !state.isPreserved },
                    checked = state.isPreserved,
                ),
                MenuItem(
                    stringResource(R.string.devconsole_reload),
                    FetchIcons.Refresh,
                    page.onReload,
                    enabled = page.host != null,
                ),
                MenuItem(
                    stringResource(R.string.devconsole_other_side),
                    FetchIcons.Swap,
                    { state.isAcross = !state.isAcross },
                ).takeIf { window.edge.isSide },
                MenuItem(
                    label = park,
                    icon =
                        when (window.edge) {
                            ScreenEdge.Top -> FetchIcons.ChevronUp
                            ScreenEdge.Left -> FetchIcons.ChevronLeft
                            ScreenEdge.Right -> FetchIcons.ChevronRight
                        },
                    onClick = { window.park.onPark(true) },
                ),
            )
        val ofTab =
            when (state.tab) {
                DevConsoleTab.Console -> consoleMenuItems(state.console, page)
                DevConsoleTab.Network -> networkMenuItems(state.network)
                DevConsoleTab.Storage -> storageMenuItems(state.storage)
            }
        LibraryMenuButton(
            ofTab + items,
            contentDescription = stringResource(R.string.devconsole_more),
        )
        LibraryIconButton(
            FetchIcons.Close,
            stringResource(R.string.library_close),
            state::close,
            Modifier.testTag(DEV_CONSOLE_CLOSE_TAG),
        )
    }
}

/** The console's tabs. Where they need more room than there is, as with large text, they scroll. */
@Composable
private fun DevConsoleTabs(state: DevConsoleState) {
    val colors = FetchTheme.colors
    val scroll = rememberScrollState()
    // With room for all of them, a sideways push here is one of the window like any other.
    val overflows = scroll.maxValue in 1 until Int.MAX_VALUE
    val motion = FetchTheme.motion
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    // Where the middle of each is in the row.
    val middles = remember { mutableStateMapOf<DevConsoleTab, Float>() }
    val middle = middles[state.tab]
    LaunchedEffect(middle, overflows, scroll.maxValue, scroll.viewportSize, isLtr) {
        if (middle == null || !overflows) return@LaunchedEffect
        // In the middle, with the names beside it under the fading ends rather than its own.
        val fromStart = if (isLtr) middle else scroll.maxValue + scroll.viewportSize - middle
        val target = (fromStart - scroll.viewportSize / 2f).roundToInt().coerceIn(0, scroll.maxValue)
        scroll.animateScrollTo(target, motion.quick())
    }
    Row(
        Modifier
            .then(if (overflows) Modifier.keepsSidewaysDrags().fadingEnds(scroll) else Modifier)
            .horizontalScroll(scroll, enabled = overflows)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(FetchTheme.spacing.xxs),
    ) {
        for (tab in DevConsoleTab.entries) {
            val isSelected = state.tab == tab
            val touches = remember { MutableInteractionSource() }
            val fill by animateColorAsState(
                if (isSelected) colors.accentSubtle else colors.accentSubtle.copy(alpha = 0f),
                motion.quick(),
                label = "tab fill",
            )
            val name by animateColorAsState(
                if (isSelected) colors.content else colors.contentMuted,
                motion.quick(),
                label = "tab name",
            )
            Box(
                Modifier
                    .onPlaced { middles[tab] = it.positionInParent().x + it.size.width / 2f }
                    .heightIn(min = FetchTheme.spacing.touchTarget)
                    .selectable(
                        selected = isSelected,
                        interactionSource = touches,
                        indication = null,
                        role = Role.Tab,
                        onClick = { state.tab = tab },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(tab.label),
                    style = FetchTheme.typography.label,
                    color = name,
                    maxLines = 1,
                    modifier =
                        Modifier
                            .clip(FetchTheme.shapes.control)
                            .background(fill)
                            // In the shape that is seen, which is lower than what takes the touch.
                            .indication(touches, LocalIndication.current)
                            .padding(horizontal = TAB_PADDING, vertical = FetchTheme.spacing.sm),
                )
            }
        }
    }
}

/** Has a row that goes on past its ends dissolve there, rather than cut through a letter. */
private fun Modifier.fadingEnds(scroll: ScrollState): Modifier =
    drawWithContent {
        fun fade(
            size: Float,
            isLeft: Boolean,
        ) {
            if (size <= 0f) return
            val from = if (isLeft) 0f else this.size.width - size
            val colors = listOf(Color.Transparent, Color.Black)
            drawRect(
                Brush.horizontalGradient(if (isLeft) colors else colors.reversed(), from, from + size),
                Offset(from, 0f),
                Size(size, this.size.height),
                blendMode = BlendMode.DstIn,
            )
        }
        val isLtr = layoutDirection == LayoutDirection.Ltr
        val before = minOf(scroll.value.toFloat(), FADE.toPx())
        val after = minOf((scroll.maxValue - scroll.value).toFloat(), FADE.toPx())
        drawContext.canvas.withSaveLayer(size.toRect(), Paint()) {
            this@drawWithContent.drawContent()
            fade(if (isLtr) before else after, isLeft = true)
            fade(if (isLtr) after else before, isLeft = false)
        }
    }

/** From here on a window lying on its side has it at the side, as the menu there has the room to lie flat. */
private const val SIDE_FROM_WIDTH = 560f

private val SIDE_LEAST = 320.dp
private const val SIDE_MOST_SHARE = 0.6f
private val SIDE_MOST = 640.dp

/** The header, the filters, the line for code and the foot take a good half of this, which leaves room for three messages. */
private val TOP_LEAST = 320.dp
private const val TOP_FIRST_SHARE = 0.42f
private val TOP_FIRST_MOST = 460.dp
private const val TOP_MOST_SHARE = 0.72f

/** How much of the page is to be seen over its keyboard. */
private val PAGE_LEAST = 120.dp
private const val KEYBOARD_SETTLE_MS = 100L
private val TAB_PADDING = 10.dp

/** Well past the gap between two tabs: where the row ends in one, the name before it is what shows that there is more. */
private val FADE = 40.dp

/** From the middle of one parked window's handle to the next one's. */
private val HANDLE_APART = 100.dp
private const val MOST_COUNTED = 99

const val DEV_CONSOLE_TAG = "dev_console"
const val DEV_CONSOLE_CLOSE_TAG = "dev_console_close"
