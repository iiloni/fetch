package org.iloni.fetch.ui.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.BarAction
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.design.fetchGlassFade
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.summary.PageSummaries
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.KeyboardPrivacy
import org.iloni.fetch.ui.SwipeAway
import org.iloni.fetch.ui.actions.icon
import org.iloni.fetch.ui.actions.title
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.downloads.DownloadsSheet
import org.iloni.fetch.ui.drawSheetBack
import org.iloni.fetch.ui.icons.FetchIcons
import org.iloni.fetch.ui.library.BookmarksSheet
import org.iloni.fetch.ui.library.HistorySheet
import org.iloni.fetch.ui.library.LibraryRepositories
import org.iloni.fetch.ui.movedBy
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.rememberSwipeAway
import org.iloni.fetch.ui.sites.ActiveSite
import org.iloni.fetch.ui.sites.SiteSheet
import org.iloni.fetch.ui.summary.SUMMARY_SHEET_TAG
import org.iloni.fetch.ui.summary.SummarySheet
import org.iloni.fetch.ui.swipeToDismiss
import org.iloni.fetch.ui.translate.TranslatablePage
import org.iloni.fetch.ui.translate.TranslateSheet
import org.iloni.fetch.ui.window.ParkHandle
import org.iloni.fetch.ui.window.ParkHandleIcon
import org.iloni.fetch.ui.window.edge
import org.iloni.fetch.ui.window.inner
import org.iloni.fetch.ui.window.movedBy
import org.iloni.fetch.ui.window.outward
import org.iloni.fetch.ui.window.parkedAway
import org.iloni.fetch.ui.window.parkingRoom
import org.iloni.fetch.ui.window.parksWhenPushed
import org.iloni.fetch.ui.window.rememberEdgePark
import org.iloni.fetch.ui.window.sideWindowSize
import kotlin.math.roundToInt

/** The sheets the menu opens (spec: Bookmarks and History, Downloads, Site settings, Page translation, AI). */
enum class LibrarySheet { Bookmarks, History, Downloads, Site, Translate, Summary }

/**
 * Presents the open library [sheet] over the browser: anchored to the bottom like the pill, or, where it [floats],
 * as a window at a [side] between the status bar and the [barRoom] the browser's bar takes, with the page in sight
 * beside it. It comes on the sheet spring, and a tap outside or a swipe up or down ([SwipeAway]) dismisses it,
 * while a Back gesture ([back]), which its owner handles, draws it back.
 *
 * A window pushed out over its side is [parked] ([EdgePark]): it stays as it is out there, a handle at the edge
 * pulls it back in, and what is under it is in use meanwhile. [onPark] is told of either. The handle keeps out of the
 * way while it is not [handleShown].
 *
 * Going from one layout to the other, as a fold
 * does, only lays it out anew: what it shows stays, and so does its being parked. Opening a
 * bookmark or history entry hands its address to [onOpen]. The Downloads sheet lists [downloads],
 * and keeps it in step with the system while it is open; without them it is never shown. The Site
 * sheet is for the active tab's [site] and the Translate sheet for its [translatable] page, and each closes when that
 * tab no longer shows one. The Summary sheet shows the card of [summaries], and the two close together;
 * [onOpenAiSettings] is its way to what it is set up with. [isPrivate] is
 * whether they are opened from private browsing, whose typing the keyboard is asked not to learn from.
 * [searchReady] has Bookmarks and History open with the keyboard up for a search, and [quiet] without a
 * haptic, for a hold that has given its own.
 */
@Composable
fun LibrarySheetHost(
    sheet: LibrarySheet?,
    library: LibraryRepositories,
    shortcuts: ShortcutRepository,
    onOpen: (url: String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    downloads: FetchDownloadManager? = null,
    site: ActiveSite? = null,
    translatable: TranslatablePage? = null,
    summaries: PageSummaries? = null,
    onOpenAiSettings: () -> Unit = {},
    isPrivate: Boolean = false,
    back: BackPreview = rememberBackPreview(),
    takesBack: Boolean = true,
    searchReady: Boolean = false,
    quiet: Boolean = false,
    side: UrlPillSide = UrlPillSide.Right,
    floats: Boolean = false,
    barRoom: Dp = 0.dp,
    parked: Boolean = false,
    onPark: (Boolean) -> Unit = {},
    handleShown: Boolean = true,
) {
    val motion = FetchTheme.motion
    val haptics = FetchTheme.haptics
    // The sheet that was open, so it keeps its content while it slides away.
    val shown = remember { LastSheet() }
    if (sheet != null) shown.sheet = sheet
    if (site != null) shown.site = site
    if (translatable != null) shown.translatable = translatable
    val dismiss by rememberUpdatedState(onDismiss)
    val pageGone =
        (sheet == LibrarySheet.Site && site == null) || (sheet == LibrarySheet.Translate && translatable == null)
    LaunchedEffect(pageGone) { if (pageGone) dismiss() }
    LaunchedEffect(sheet, summaries) {
        if (sheet == LibrarySheet.Summary) {
            // Nor is there a card after Android has restarted Fetch: only the user's tap asks for a summary.
            summaries?.card?.first { it == null }
            dismiss()
        } else {
            summaries?.close()
        }
    }
    val swipe = rememberSwipeAway(open = sheet != null, onDismiss = { dismiss() })
    val park = rememberEdgePark(parked, open = sheet != null, edge = side.edge, floats = floats, onPark = onPark)
    // A finger that has it across a fold no longer has the sheet it took.
    LaunchedEffect(floats) { swipe.drop() }
    LaunchedEffect(sheet) {
        if (sheet != null) {
            if (!quiet && !parked) haptics.sheetOpen()
            swipe.reopen()
        }
    }

    val sideTravel = with(LocalDensity.current) { (SIDE_TRAVEL * side.outward).roundToPx() }
    Box(modifier.fillMaxSize()) {
        if (sheet != null && !parked) DismissScrim(onDismiss, Modifier.testTag(LIBRARY_SCRIM_TAG))
        AnimatedVisibility(
            visible = sheet != null || swipe.isLeaving,
            modifier = Modifier.fillMaxSize(),
            enter =
                fadeIn(motion.quick()) +
                    when {
                        !floats -> slideInVertically(motion.sheet()) { it / 3 }
                        motion.reducedMotion -> EnterTransition.None
                        else -> slideInHorizontally(motion.sheet()) { sideTravel }
                    },
            exit =
                when {
                    swipe.ownsExit -> {
                        ExitTransition.None
                    }

                    else -> {
                        fadeOut(motion.quick()) +
                            when {
                                !floats -> slideOutVertically(motion.sheet()) { it / 3 }
                                motion.reducedMotion -> ExitTransition.None
                                else -> slideOutHorizontally(motion.sheet()) { sideTravel }
                            }
                    }
                },
        ) {
            DisposableEffect(swipe, park) {
                onDispose {
                    swipe.reset()
                    park.reset()
                }
            }
            BackPreviewSurface(back, open = sheet != null)
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        // As large as the screen, so the fading layer never cuts the glass's shadow.
                        .graphicsLayer { drawSheetBack(back, motion, swipe.alpha, if (floats) side.outward else 0f) }
                        .parkingRoom(park)
                        .then(if (floats) Modifier.windowRoom(barRoom) else Modifier.sheetRoom()),
                contentAlignment =
                    when {
                        !floats -> Alignment.BottomCenter
                        side == UrlPillSide.Left -> AbsoluteAlignment.BottomLeft
                        else -> AbsoluteAlignment.BottomRight
                    },
            ) {
                // Those about the page are as tall as their controls, unlike the lists: it stays in sight.
                val wraps = shown.sheet != null && shown.sheet !in LISTS
                val size = if (floats) Modifier.sideWindowSize(wraps) else Modifier.sheetSize(wraps)
                val sheetModifier =
                    size
                        .swipeToDismiss(swipe)
                        .parksWhenPushed(park)
                        .consumeTaps()
                // Around the sheet, so the handle rides on its edge.
                Box(Modifier.movedBy(swipe).movedBy(park)) {
                    shown.sheet?.let {
                        ParkHandle(
                            title = stringResource(it.action?.title ?: R.string.summary_title),
                            park = park,
                            shown = handleShown && sheet != null,
                            onPull = { onPark(false) },
                            onClose = onDismiss,
                            modifier = Modifier.align(side.inner),
                            swipeModifier = Modifier.swipeToDismiss(swipe),
                        ) { ParkHandleIcon(it.action?.icon ?: FetchIcons.Summary) }
                    }
                    Box(Modifier.parkedAway(parked && sheet != null).fetchGlassFade { park.alpha }) {
                        KeyboardPrivacy(isPrivate) {
                            when (shown.sheet) {
                                LibrarySheet.Bookmarks -> {
                                    BookmarksSheet(
                                        bookmarks = library.bookmarks,
                                        shortcuts = shortcuts,
                                        onOpen = onOpen,
                                        modifier = sheetModifier.testTag(BOOKMARKS_SHEET_TAG),
                                        takesBack = takesBack && !parked && sheet == LibrarySheet.Bookmarks,
                                        searchReady = searchReady && sheet == LibrarySheet.Bookmarks,
                                    )
                                }

                                LibrarySheet.History -> {
                                    HistorySheet(
                                        history = library.history,
                                        cleaner = library.cleaner,
                                        onOpen = onOpen,
                                        modifier = sheetModifier.testTag(HISTORY_SHEET_TAG),
                                        searchReady = searchReady && sheet == LibrarySheet.History,
                                    )
                                }

                                LibrarySheet.Downloads -> {
                                    if (downloads != null) {
                                        DownloadsSheet(
                                            downloads = downloads,
                                            modifier = sheetModifier.testTag(DOWNLOADS_SHEET_TAG),
                                            takesBack = takesBack && !parked && sheet == LibrarySheet.Downloads,
                                        )
                                    }
                                }

                                LibrarySheet.Site -> {
                                    shown.site?.let {
                                        SiteSheet(
                                            site = it,
                                            modifier = sheetModifier.testTag(SITE_SHEET_TAG),
                                        )
                                    }
                                }

                                LibrarySheet.Translate -> {
                                    shown.translatable?.let {
                                        TranslateSheet(
                                            page = it,
                                            onDone = { dismiss() },
                                            modifier = sheetModifier.testTag(TRANSLATE_SHEET_TAG),
                                            takesBack = takesBack && !parked && sheet == LibrarySheet.Translate,
                                        )
                                    }
                                }

                                LibrarySheet.Summary -> {
                                    if (summaries != null) {
                                        SummarySheet(
                                            summaries = summaries,
                                            onOpenSettings = onOpenAiSettings,
                                            modifier = sheetModifier.testTag(SUMMARY_SHEET_TAG),
                                        )
                                    }
                                }

                                null -> {
                                    Unit
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The room a window at the side has: under the status bar and above the browser's bar, or above the keyboard. */
@Composable
private fun Modifier.windowRoom(barRoom: Dp): Modifier {
    val margin = FetchTheme.spacing.pillMargin
    val gutter = FetchTheme.spacing.gutter
    return windowInsetsPadding(
        WindowInsets.systemBars
            .union(WindowInsets.displayCutout)
            .add(WindowInsets(bottom = barRoom))
            .union(WindowInsets.ime.add(WindowInsets(bottom = margin))),
        // In line with the bar.
    ).padding(start = gutter, top = margin, end = gutter)
}

/** The room a sheet at the bottom has, over the bar. */
@Composable
private fun Modifier.sheetRoom(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
        .padding(horizontal = FetchTheme.spacing.sm, vertical = FetchTheme.spacing.pillMargin)

/** The size of a sheet at the bottom, or, if it [wraps] its content, the most of it. */
private fun Modifier.sheetSize(wraps: Boolean): Modifier =
    layout { measurable, constraints ->
        val width = constraints.maxWidth.coerceAtMost(SHEET_MAX_WIDTH.roundToPx())
        val height = (constraints.maxHeight * SHEET_HEIGHT_FRACTION).roundToInt()
        val sheet = measurable.measure(Constraints(width, width, if (wraps) 0 else height, height))
        layout(sheet.width, sheet.height) { sheet.place(0, 0) }
    }

/** The action that opens it, whose name and icon it goes by. A summary is only in the menu. */
private val LibrarySheet.action: BarAction?
    get() =
        when (this) {
            LibrarySheet.Bookmarks -> BarAction.Bookmarks
            LibrarySheet.History -> BarAction.History
            LibrarySheet.Downloads -> BarAction.Downloads
            LibrarySheet.Site -> BarAction.SiteSettings
            LibrarySheet.Translate -> BarAction.Translate
            LibrarySheet.Summary -> null
        }

/** A plain holder, not state: it only follows the sheet passed in. */
private class LastSheet {
    var sheet: LibrarySheet? = null
    var site: ActiveSite? = null
    var translatable: TranslatablePage? = null
}

private val LISTS = setOf(LibrarySheet.Bookmarks, LibrarySheet.History, LibrarySheet.Downloads)

private val SHEET_MAX_WIDTH = 640.dp
private const val SHEET_HEIGHT_FRACTION = 0.85f

/** How far from its place a side window comes in as it fades in, and goes. */
private val SIDE_TRAVEL = 160.dp

const val BOOKMARKS_SHEET_TAG = "bookmarks_sheet"
const val HISTORY_SHEET_TAG = "history_sheet"
const val DOWNLOADS_SHEET_TAG = "downloads_sheet"
const val SITE_SHEET_TAG = "site_sheet"
const val TRANSLATE_SHEET_TAG = "translate_sheet"
const val LIBRARY_SCRIM_TAG = "library_scrim"
