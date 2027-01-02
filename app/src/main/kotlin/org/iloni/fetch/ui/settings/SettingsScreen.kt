package org.iloni.fetch.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.ReleaseChannel
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.CompactBarStyle
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.FloatedPageChoice
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.data.settings.PreviewExpansion
import org.iloni.fetch.core.data.settings.SearchEngine
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.settings.TrackingProtectionLevel
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.data.settings.VideoControlsMode
import org.iloni.fetch.core.design.FetchGlassEdge
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.LocalFetchGlassBlurEnabled
import org.iloni.fetch.core.design.LocalFetchGlassState
import org.iloni.fetch.core.design.fetchGlass
import org.iloni.fetch.core.design.fetchGlassEdge
import org.iloni.fetch.core.design.fetchGlassSource
import org.iloni.fetch.core.design.fetchPopover
import org.iloni.fetch.core.design.rememberFetchPopover
import org.iloni.fetch.core.engine.EngineInfo
import org.iloni.fetch.core.engine.extensions.AdBlockerStatus
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.BackStep
import org.iloni.fetch.ui.BackStepHandler
import org.iloni.fetch.ui.SwipeFeel
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.library.ClearBrowsingDataDialog
import org.iloni.fetch.ui.library.ClearBrowsingDataScope
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.sites.SiteDataListState
import kotlin.math.abs

/** How the ad blocker's update check that Settings can start is going. */
enum class AdBlockerCheck {
    /** Not asked for while Settings has been up. */
    None,

    /** A check, install or update check is running. */
    Running,

    /** The check Settings asked for has finished. */
    Done,
}

/** What the About page says about this build. */
@Immutable
data class AboutInfo(
    val versionName: String,
    val versionCode: Long,
    val channel: ReleaseChannel,
    val engine: EngineInfo,
)

/** What Settings' rows do. The screen keeps no settings of its own; it shows what it is given. */
class SettingsActions(
    val onSearchEngine: (SearchEngine) -> Unit,
    val onCollapseStrategy: (CollapseStrategy) -> Unit,
    val onUrlPillSide: (UrlPillSide) -> Unit,
    val onExpandedBarStyle: (ExpandedBarStyle) -> Unit,
    val onCompactBarStyle: (CompactBarStyle) -> Unit,
    val onBarButtons: (BarForm, BarButtons) -> Unit,
    val onExpandOnlyOnTap: (Boolean) -> Unit,
    val onThemeMode: (ThemeMode) -> Unit,
    val onLiveBlur: (Boolean) -> Unit,
    val onDarkPages: (Boolean) -> Unit,
    val onPureBlack: (Boolean) -> Unit,
    val onSiteTint: (Boolean) -> Unit,
    val onAppIcon: (AppIcon) -> Unit,
    val onTrackingProtection: (TrackingProtectionLevel) -> Unit,
    val onRetryAdBlocker: () -> Unit,
    val onCheckAdBlockerUpdates: () -> Unit,
    val onClearBrowsingData: (ClearBrowsingDataScope) -> Unit,
    val onOpenLink: (url: String) -> Unit,
    val onGestures: (change: (BarGestures) -> BarGestures) -> Unit = {},
    val onLinkPreviews: (LinkPreviewMode) -> Unit = {},
    val onVideoControls: (VideoControlsMode) -> Unit = {},
    val onPreviewExpansion: (PreviewExpansion) -> Unit = {},
    val onFloatedPage: (FloatedPageChoice) -> Unit = {},
    val onDeveloperMode: (Boolean) -> Unit = {},
    val onDevConsole: (Boolean) -> Unit = {},
    val onPinnedTabsAsIcons: (Boolean) -> Unit = {},
)

/**
 * The v1 Settings screen (spec: Settings), one topic to a [page] ([SettingsPage]): the search
 * engine; which links open in a preview, and where that goes when expanded; how the bar gets out of the way and the address's side on wide screens; theme, pure
 * black, dark web pages, live blur, site tint and the app icon; Tracking Protection; the ad blocker; clearing browsing data; and what this build is. The
 * bar's anchor is not offered: v1 keeps it at the bottom.
 *
 * There is no top bar. Each page opens under its large title, which settles into a small glass
 * pill in the top corner once the page scrolls, and the page slides under feathered glass at the
 * top and bottom of the screen. In the Compact [tier] the browser's bar becomes Settings' dock in
 * the same place: Back, and the open page's name, which opens a picker of the pages above it. In
 * the Expanded tier the pages are listed in a column beside the open one, under a Back pill.
 * Either way the page's content keeps to a comfortable reading width.
 *
 * Appearance offers the [appIconChoices], [appIcon] being the one in use, when there is a choice.
 * [clearing] mutes the clear row while a clear runs, and [adBlockerCheck] says how the ad
 * blocker's update check is going. [updatesContent] is the self-updater, shown as the Updates
 * page, [translationContent] the languages downloaded for translating, [sitesContent] every site's settings, shown as the Sites page, and [siteDataContent] what each
 * site stored, shown on the Browsing data page and filtered by the search that floats at the bottom of
 * the screen there, above the dock if there is one. A device that [foldsBetweenTiers] has the toolbar of either to
 * customize, any other only its own. [pageBack] is how far a Back gesture has taken a page opened from
 * another one toward that one, and [swipe] pulls the pages away, where they can be.
 */
@Composable
internal fun SettingsScreen(
    page: SettingsPage,
    onPageChange: (SettingsPage) -> Unit,
    settings: BrowserSettings,
    adBlocker: AdBlockerStatus,
    about: AboutInfo,
    actions: SettingsActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    tier: LayoutTier = LayoutTier.Compact,
    foldsBetweenTiers: Boolean = false,
    appIcon: AppIcon = AppIcon.Stable,
    appIconChoices: List<AppIcon> = emptyList(),
    clearing: Boolean = false,
    adBlockerCheck: AdBlockerCheck = AdBlockerCheck.None,
    updatesContent: (@Composable () -> Unit)? = null,
    translationContent: (@Composable () -> Unit)? = null,
    sitesContent: (@Composable () -> Unit)? = null,
    siteDataContent: (@Composable (SiteDataListState) -> Unit)? = null,
    pageBack: () -> Float = { 0f },
    swipe: SettingsSwipe? = null,
) {
    val title = stringResource(R.string.settings_title)
    val haptics = FetchTheme.haptics
    // Each page keeps its place while another is shown, and across a fold.
    val scrolls = remember { SettingsPage.entries.associateWith { ScrollState(0) } }
    // Here rather than on the page, which starts anew in the other tier.
    val siteData = rememberSaveable(saver = SiteDataListState.Saver) { SiteDataListState() }
    // What a changed search finds starts at the top.
    LaunchedEffect(siteData, scrolls) {
        snapshotFlow { siteData.query }.drop(1).collect { scrolls.getValue(SettingsPage.BrowsingData).scrollTo(0) }
    }
    var clearDialogOpen by rememberSaveable { mutableStateOf(false) }
    val state = SettingsPageState(settings, adBlocker, about, appIcon, appIconChoices, clearing, adBlockerCheck)
    val body: @Composable (SettingsPage) -> Unit = { shown ->
        SettingsPageBody(
            page = shown,
            state = state,
            actions = actions,
            onOpenPage = onPageChange,
            tier = tier,
            foldsBetweenTiers = foldsBetweenTiers,
            scroll = scrolls.getValue(shown),
            onClearRequest = { clearDialogOpen = true },
            updatesContent = updatesContent,
            translationContent = translationContent,
            sitesContent = sitesContent,
            siteDataContent = siteDataContent,
            siteData = siteData,
        )
    }
    val select: (SettingsPage) -> Unit = { next ->
        if (next != page) {
            haptics.tabSwitch()
            // On the way in rather than out, where the whole list would show again as it fades.
            if (next == SettingsPage.BrowsingData) siteData.query = ""
            onPageChange(next)
        }
    }

    CompositionLocalProvider(
        LocalFetchGlassState provides rememberHazeState(),
        LocalFetchGlassBlurEnabled provides settings.preferLiveBlur,
    ) {
        Box(
            modifier =
                modifier
                    .fillMaxSize()
                    // Nothing reaches the browser underneath, even between rows, until it is back in use.
                    .then(if (swipe?.screen?.ownsExit == true) Modifier else Modifier.consumeTaps())
                    .semantics { paneTitle = title }
                    .testTag(SETTINGS_TAG),
        ) {
            if (tier == LayoutTier.Expanded) {
                SettingsPages(
                    page = page,
                    scrolls = scrolls,
                    sides = WindowInsetsSides.End,
                    bottomReserve = 0.dp,
                    siteData = siteData,
                    searchBottom = FetchTheme.spacing.pillMargin,
                    body = body,
                    back = pageBack,
                    modifier = Modifier.fillMaxSize().background(FetchTheme.colors.background),
                    columnWidth = NAV_COLUMN_WIDTH,
                    column = { reserve ->
                        SettingsNavColumn(
                            current = page.parent ?: page,
                            onSelect = select,
                            onBack = onBack,
                            bottomReserve = reserve,
                            modifier =
                                Modifier
                                    .width(NAV_COLUMN_WIDTH)
                                    .fillMaxHeight()
                                    .windowInsetsPadding(
                                        WindowInsets.safeDrawing.only(
                                            WindowInsetsSides.Start + WindowInsetsSides.Vertical,
                                        ),
                                    ).padding(
                                        start = FetchTheme.spacing.gutter,
                                        top = FetchTheme.spacing.pillMargin,
                                        bottom = FetchTheme.spacing.pillMargin,
                                    ),
                        )
                    },
                )
            } else {
                CompactSettings(
                    page = page,
                    scrolls = scrolls,
                    siteData = siteData,
                    onSelect = select,
                    onBack = onBack,
                    pageBack = pageBack,
                    swipe = swipe,
                    body = body,
                )
            }
        }
    }

    if (clearDialogOpen) {
        ClearBrowsingDataDialog(
            onDismiss = { clearDialogOpen = false },
            onConfirm = { scope ->
                haptics.confirm()
                clearDialogOpen = false
                actions.onClearBrowsingData(scope)
            },
        )
    }
}

/** The phone's Settings: the open page over the dock, which picks between the pages. */
@Composable
private fun CompactSettings(
    page: SettingsPage,
    scrolls: Map<SettingsPage, ScrollState>,
    siteData: SiteDataListState,
    onSelect: (SettingsPage) -> Unit,
    onBack: () -> Unit,
    pageBack: () -> Float,
    swipe: SettingsSwipe?,
    body: @Composable (SettingsPage) -> Unit,
) {
    val spacing = FetchTheme.spacing
    val haptics = FetchTheme.haptics
    val focusManager = LocalFocusManager.current
    val slop = with(LocalDensity.current) { PICKER_SLOP.toPx() }
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    var hovered by remember { mutableStateOf<SettingsPage?>(null) }
    val rows = remember { PageRowBounds() }
    // Back closes the picker before it closes Settings.
    val back = rememberBackPreview()
    BackStepHandler(BackStep(back) { pickerOpen = false }.takeIf { pickerOpen })
    val picker = rememberFetchPopover(pickerOpen, back = { back.progress })
    // Opened by another finger, the picker has the page stay where it is.
    LaunchedEffect(pickerOpen, swipe) { if (pickerOpen) swipe?.of(page)?.callOff() }
    val pick: (SettingsPage) -> Unit = { next ->
        // Once: on its way out, the picker no longer picks.
        if (pickerOpen) {
            pickerOpen = false
            hovered = null
            onSelect(next)
        }
    }

    Box(Modifier.fillMaxSize()) {
        SettingsPages(
            page = page,
            scrolls = scrolls,
            sides = WindowInsetsSides.Horizontal,
            bottomReserve = spacing.pillHeight + spacing.pillMargin * 2,
            siteData = siteData,
            searchBottom = spacing.pillMargin + spacing.pillHeight + spacing.sm,
            searchCovered = pickerOpen,
            body = body,
            back = pageBack,
            swipe = swipe,
            modifier = Modifier.fillMaxSize().settingsCard(swipe),
        )
        if (pickerOpen) {
            // A tap anywhere else puts the picker away without doing anything else.
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { pickerOpen = false } })
        }
        // Where the browser's bar is, so the bar turns into the dock in place.
        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxHeight()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = spacing.gutter, vertical = spacing.pillMargin)
                    .widthIn(max = DOCK_MAX_WIDTH)
                    .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.Bottom),
        ) {
            if (picker.isPresent) {
                BackPreviewSurface(back, pickerOpen)
                SettingsPicker(
                    current = page.parent ?: page,
                    hovered = hovered,
                    rows = rows,
                    onSelect = pick,
                    modifier = Modifier.weight(1f, fill = false).fetchPopover(picker) { BOTTOM_CENTER },
                )
            }
            SettingsDock(
                page = page,
                pickerOpen = pickerOpen,
                onBack = onBack,
                onTogglePicker = {
                    hovered = null
                    pickerOpen = !pickerOpen
                    // The keyboard makes room for the pages.
                    if (pickerOpen) focusManager.clearFocus()
                },
                onHold = {
                    if (!pickerOpen) haptics.sheetOpen()
                    pickerOpen = true
                },
                onHoldMove = { window: Offset ->
                    val over = rows.pageAt(window, slop)
                    if (over != hovered) {
                        if (over != null) haptics.pillSnap()
                        hovered = over
                    }
                },
                onHoldEnd = { window: Offset? ->
                    // Letting go off the list leaves the picker open to tap.
                    val over = window?.let { rows.pageAt(it, slop) } ?: hovered
                    hovered = null
                    // Off the list, the picker stays open, and the keyboard makes room for it.
                    if (over != null) pick(over) else focusManager.clearFocus()
                },
                modifier = Modifier.settingsCardDock(swipe),
            )
        }
    }
}

/**
 * The open page, scrolled under feathered glass at the top and bottom: its large title, which
 * settles into a glass pill in the top corner as the page scrolls, then its settings at a reading
 * width. [sides] are the horizontal window insets it keeps clear of, and [bottomReserve] what
 * floats over its bottom (the dock), which the last setting scrolls clear of. On the Browsing data
 * page, [siteData]'s search floats [searchBottom] above the bottom, or above the keyboard, while the page offers
 * it; [searchCovered] is whether the picker is open over it. A wide screen's [column] of pages stands
 * in the first [columnWidth], with the glass running across it too: over the top edge, so its Back
 * pill stays crisp, and under the bottom one, which its list scrolls clear of by the reserve it is given.
 */
@Composable
private fun SettingsPages(
    page: SettingsPage,
    scrolls: Map<SettingsPage, ScrollState>,
    sides: WindowInsetsSides,
    bottomReserve: Dp,
    siteData: SiteDataListState,
    searchBottom: Dp,
    body: @Composable (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
    back: () -> Float = { 0f },
    swipe: SettingsSwipe? = null,
    searchCovered: Boolean = false,
    columnWidth: Dp = 0.dp,
    column: @Composable (bottomReserve: Dp) -> Unit = {},
) {
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val glass = FetchTheme.glass
    val density = LocalDensity.current
    val scroll = scrolls.getValue(page)
    val collapseAt = with(density) { TITLE_COLLAPSE.toPx() }
    // Derived, so scrolling recomposes only when these flip.
    val collapsed by remember(scroll, collapseAt) { derivedStateOf { scroll.value >= collapseAt } }
    val underTop by remember(scroll) { derivedStateOf { scroll.value > 0 } }
    val moreBelow by remember(scroll) { derivedStateOf { scroll.canScrollForward } }
    val topEdge by animateFloatAsState(if (underTop) 1f else 0f, motion.quick(), label = "topEdge")
    val bottomEdge by animateFloatAsState(if (moreBelow) 1f else 0f, motion.quick(), label = "bottomEdge")
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottomInset = WindowInsets.navigationBars.union(WindowInsets.ime)
    val reserveOn: (SettingsPage) -> Dp = { on ->
        if (on == SettingsPage.BrowsingData && siteData.isSearchable) {
            searchBottom + spacing.touchTarget + spacing.pillMargin
        } else {
            bottomReserve
        }
    }

    Box(modifier) {
        // First, so the keyboard's focus reaches it before the page; what it stands over goes below it.
        column(reserveOn(page))
        AnimatedContent(
            targetState = page,
            transitionSpec = { fadeIn(motion.quick()) togetherWith fadeOut(motion.quick()) },
            contentAlignment = Alignment.TopCenter,
            label = "settingsPage",
            modifier =
                Modifier
                    .zIndex(UNDER_COLUMN)
                    .fillMaxSize()
                    .fetchGlassSource(glass)
                    .padding(start = columnWidth)
                    .then(if (swipe != null) Modifier.pullsSettings(swipe.of(page)) else Modifier)
                    .graphicsLayer {
                        // Only the page gives way: the dock and the column stay for the one it goes back to.
                        val pulled = swipe?.page?.offset ?: 0f
                        val progress =
                            if (motion.reducedMotion) {
                                0f
                            } else {
                                maxOf(back(), (abs(pulled) / SwipeFeel.Screen.reach.toPx()).coerceAtMost(1f))
                            }
                        translationY = if (motion.reducedMotion) 0f else pulled
                        scaleX = 1f - PAGE_BACK_SCALE * progress
                        scaleY = scaleX
                        alpha = 1f - PAGE_BACK_FADE * progress
                    },
        ) { shown ->
            val shownScroll = scrolls.getValue(shown)
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(shownScroll)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(sides + WindowInsetsSides.Vertical))
                        .padding(
                            start = spacing.gutter,
                            end = spacing.gutter,
                            top = TITLE_TOP,
                            bottom = reserveOn(shown) + spacing.xxl,
                        ).testTag(SETTINGS_LIST_TAG),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.xl),
                ) {
                    Text(
                        text = stringResource(shown.label),
                        style = FetchTheme.typography.display,
                        color = FetchTheme.colors.content,
                        modifier =
                            Modifier
                                .padding(horizontal = spacing.lg)
                                // It fades as it goes under the glass, where its pill takes over.
                                .graphicsLayer {
                                    alpha = 1f - (shownScroll.value / collapseAt).coerceIn(0f, 1f)
                                }.semantics { heading() }
                                .testTag(SETTINGS_PAGE_TITLE_TAG),
                    )
                    body(shown)
                }
            }
        }
        Box(
            Modifier
                .zIndex(UNDER_COLUMN)
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(statusBar + spacing.pillMargin + spacing.touchTarget + EDGE_FEATHER)
                .graphicsLayer { alpha = topEdge }
                .fetchGlassEdge(glass, FetchGlassEdge.Top),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightAbove(bottomInset, reserveOn(page) + EDGE_FEATHER)
                .graphicsLayer { alpha = bottomEdge }
                .fetchGlassEdge(glass, FetchGlassEdge.Bottom),
        )
        SettingsSearchPill(
            sites = siteData,
            visible = page == SettingsPage.BrowsingData && siteData.isSearchable,
            covered = searchCovered,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = columnWidth)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(sides + WindowInsetsSides.Bottom))
                    .padding(start = spacing.gutter, end = spacing.gutter, bottom = searchBottom)
                    .widthIn(max = DOCK_MAX_WIDTH),
        )
        TitlePill(
            title = stringResource(page.label),
            visible = collapsed,
            scroll = scroll,
            sides = sides,
            modifier = Modifier.align(Alignment.TopStart).padding(start = columnWidth),
        )
    }
}

/** [height] on top of [insets]' bottom, read while measuring, so the keyboard's animation recomposes nothing. */
private fun Modifier.heightAbove(
    insets: WindowInsets,
    height: Dp,
): Modifier =
    layout { measurable, constraints ->
        val total = constraints.constrainHeight(insets.getBottom(this) + height.roundToPx())
        val placeable = measurable.measure(constraints.copy(minHeight = total, maxHeight = total))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

/** The open page's name in a glass pill in the top corner; a tap scrolls the page back up. */
@Composable
private fun TitlePill(
    title: String,
    visible: Boolean,
    scroll: ScrollState,
    sides: WindowInsetsSides,
    modifier: Modifier = Modifier,
) {
    val spacing = FetchTheme.spacing
    val motion = FetchTheme.motion
    val scope = rememberCoroutineScope()
    // It grows out of the corner it sits in.
    val corner = TransformOrigin(if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else 0f, 0.5f)
    AnimatedVisibility(
        visible = visible,
        modifier =
            modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(sides + WindowInsetsSides.Top))
                .padding(start = spacing.gutter, top = spacing.pillMargin),
        enter =
            fadeIn(motion.quick()) + scaleIn(motion.bar(), initialScale = TITLE_PILL_SCALE, transformOrigin = corner),
        exit =
            fadeOut(
                motion.quick(),
            ) + scaleOut(motion.quick(), targetScale = TITLE_PILL_SCALE, transformOrigin = corner),
    ) {
        Box(
            modifier =
                Modifier
                    .heightIn(min = spacing.touchTarget)
                    .fetchGlass(FetchTheme.glass, FetchTheme.shapes.pill)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.settings_scroll_to_top),
                    ) { scope.launch { scroll.animateScrollTo(0) } }
                    .padding(horizontal = spacing.lg)
                    .testTag(SETTINGS_TITLE_PILL_TAG),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = title, style = FetchTheme.typography.title, color = FetchTheme.colors.content, maxLines = 1)
        }
    }
}

const val SETTINGS_TAG = "settings"
const val SETTINGS_BACK_TAG = "settings_back"
internal const val SETTINGS_LIST_TAG = "settings_list"
internal const val SETTINGS_DOCK_TAG = "settings_dock"
internal const val SETTINGS_PAGE_SELECTOR_TAG = "settings_page_selector"
internal const val SETTINGS_PICKER_TAG = "settings_picker"
internal const val SETTINGS_PAGE_TITLE_TAG = "settings_page_title"
internal const val SETTINGS_TITLE_PILL_TAG = "settings_title_pill"
internal const val SETTINGS_LIVE_BLUR_TAG = "settings_live_blur"
internal const val SETTINGS_DARK_PAGES_TAG = "settings_dark_pages"
internal const val SETTINGS_PURE_BLACK_TAG = "settings_pure_black"
internal const val SETTINGS_SITE_TINT_TAG = "settings_site_tint"
internal const val SETTINGS_EXPAND_ON_TAP_TAG = "settings_expand_on_tap"
internal const val SETTINGS_PINNED_ICONS_TAG = "settings_pinned_icons"
internal const val SETTINGS_TOOLBAR_EDITOR_TAG = "settings_toolbar_editor"
internal const val SETTINGS_ADBLOCK_CHECK_TAG = "settings_adblock_check"
internal const val SETTINGS_CLEAR_DATA_TAG = "settings_clear_data"
internal const val SETTINGS_VERSION_TAG = "settings_version"
internal const val SETTINGS_CHANNEL_TAG = "settings_channel"
internal const val SETTINGS_ENGINE_TAG = "settings_engine"
internal const val SETTINGS_LICENSE_TAG = "settings_license"
internal const val SETTINGS_SOURCE_TAG = "settings_source"
internal const val SETTINGS_DEVELOPER_MODE_TAG = "settings_developer_mode"
internal const val SETTINGS_DEVELOPER_TAG = "settings_developer"
internal const val SETTINGS_DEV_CONSOLE_TAG = "settings_dev_console"
internal const val SETTINGS_UPDATES_TAG = "settings_updates"

internal fun settingsPageTag(page: SettingsPage) = "settings_page_${page.name}"

internal fun searchEngineTag(engine: SearchEngine) = "settings_search_${engine.id}"

internal fun linkPreviewsTag(mode: LinkPreviewMode) = "settings_link_previews_${mode.name}"

internal fun videoControlsTag(mode: VideoControlsMode) = "settings_video_controls_${mode.name}"

internal fun previewExpansionTag(expansion: PreviewExpansion) = "settings_preview_expansion_${expansion.name}"

internal fun floatedPageTag(choice: FloatedPageChoice) = "settings_floated_page_${choice.name}"

internal fun collapseTag(strategy: CollapseStrategy) = "settings_collapse_${strategy.name}"

internal fun pillSideTag(side: UrlPillSide) = "settings_pill_side_${side.name}"

internal fun themeTag(mode: ThemeMode) = "settings_theme_${mode.name}"

internal fun appIconTag(icon: AppIcon) = "settings_app_icon_${icon.name}"

internal fun trackingTag(level: TrackingProtectionLevel) = "settings_tracking_${level.name}"

private val CONTENT_MAX_WIDTH = 640.dp

/** The browser's Compact pill is no wider; the dock takes its place, and the search is as wide. */
private val DOCK_MAX_WIDTH = 560.dp

private val NAV_COLUMN_WIDTH = 280.dp

/** The large title's distance below the status bar. */
private val TITLE_TOP = 24.dp

/** About the large title's height: past it, the title has gone under the glass, and its pill shows. */
private val TITLE_COLLAPSE = 44.dp

/** How far the edge glass reaches past what floats in it before it has faded out. */
private val EDGE_FEATHER = 32.dp

/** How far around the picker a held finger still picks its nearest page. */
private val PICKER_SLOP = 24.dp

private const val UNDER_COLUMN = -1f

/** How far a page opened from another draws back, and fades, at the end of a Back gesture. */
private const val PAGE_BACK_SCALE = 0.06f
private const val PAGE_BACK_FADE = 0.4f

private const val TITLE_PILL_SCALE = 0.85f
private val BOTTOM_CENTER = TransformOrigin(0.5f, 1f)

@Preview
@Composable
private fun SettingsScreenPreview() {
    FetchTheme {
        SettingsScreen(
            page = SettingsPage.First,
            onPageChange = {},
            settings = BrowserSettings(),
            adBlocker = AdBlockerStatus.Installed(version = "1.62.0", enabledInPrivate = true),
            about = AboutInfo("0.1.0-dev", 1, ReleaseChannel.Dev, EngineInfo("GeckoView", "146.0")),
            actions = SettingsActions({}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
            onBack = {},
        )
    }
}
