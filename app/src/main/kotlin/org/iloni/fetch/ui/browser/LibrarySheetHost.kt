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
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.BackPreviewSurface
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.KeyboardPrivacy
import org.iloni.fetch.ui.SwipeAway
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.downloads.DownloadsSheet
import org.iloni.fetch.ui.drawSheetBack
import org.iloni.fetch.ui.library.BookmarksSheet
import org.iloni.fetch.ui.library.HistorySheet
import org.iloni.fetch.ui.library.LibraryRepositories
import org.iloni.fetch.ui.rememberBackPreview
import org.iloni.fetch.ui.rememberSwipeAway
import org.iloni.fetch.ui.sites.ActiveSite
import org.iloni.fetch.ui.sites.SiteSheet
import org.iloni.fetch.ui.swipeToDismiss
import org.iloni.fetch.ui.window.sideWindowSize

/** The sheets the menu opens (spec: Bookmarks and History, Downloads, Site settings). */
enum class LibrarySheet { Bookmarks, History, Downloads, Site }

/**
 * Presents the open library [sheet] over the browser: anchored to the bottom like the pill, or, with a
 * [side], as a window floating there with the page in sight beside it, on
 * the sheet spring, a tap outside or a swipe up or down ([SwipeAway]) dismissing it, or one out over its side,
 * and drawn back by a Back gesture ([back]), which its owner handles. Going from one to the other, as a fold
 * does, only lays it out anew: what it shows stays. Opening a
 * bookmark or history entry hands its address to [onOpen]. The Downloads sheet lists [downloads],
 * and keeps it in step with the system while it is open; without them it is never shown. The Site
 * sheet is for the active tab's [site], and closes when that tab no longer shows one. [isPrivate] is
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
    isPrivate: Boolean = false,
    back: BackPreview = rememberBackPreview(),
    takesBack: Boolean = true,
    searchReady: Boolean = false,
    quiet: Boolean = false,
    side: UrlPillSide? = null,
) {
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    val haptics = FetchTheme.haptics
    // The sheet that was open, so it keeps its content while it slides away.
    val shown = remember { LastSheet() }
    if (sheet != null) shown.sheet = sheet
    if (site != null) shown.site = site
    val dismiss by rememberUpdatedState(onDismiss)
    val siteGone = sheet == LibrarySheet.Site && site == null
    LaunchedEffect(siteGone) { if (siteGone) dismiss() }
    val outward =
        when (side) {
            UrlPillSide.Left -> -1f
            UrlPillSide.Right -> 1f
            null -> 0f
        }
    val swipe = rememberSwipeAway(open = sheet != null, onDismiss = { dismiss() })
    val sideways =
        rememberSwipeAway(
            open = sheet != null && side != null,
            onDismiss = { dismiss() },
            axis = Orientation.Horizontal,
            outward = outward,
        )
    // A finger that has it across a fold no longer has the sheet it took.
    LaunchedEffect(side) {
        swipe.drop()
        sideways.drop()
    }
    LaunchedEffect(sheet) {
        if (sheet != null) {
            if (!quiet) haptics.sheetOpen()
            swipe.reopen()
            sideways.reopen()
        }
    }

    val sideTravel = with(LocalDensity.current) { (SIDE_TRAVEL * outward).roundToPx() }
    Box(modifier.fillMaxSize()) {
        if (sheet != null) DismissScrim(onDismiss, Modifier.testTag(LIBRARY_SCRIM_TAG))
        AnimatedVisibility(
            visible = sheet != null || swipe.isLeaving || sideways.isLeaving,
            modifier = Modifier.fillMaxSize(),
            enter =
                fadeIn(motion.quick()) +
                    when {
                        side == null -> slideInVertically(motion.sheet()) { it / 3 }
                        motion.reducedMotion -> EnterTransition.None
                        else -> slideInHorizontally(motion.sheet()) { sideTravel }
                    },
            exit =
                when {
                    swipe.ownsExit || sideways.ownsExit -> {
                        ExitTransition.None
                    }

                    else -> {
                        fadeOut(motion.quick()) +
                            when {
                                side == null -> slideOutVertically(motion.sheet()) { it / 3 }
                                motion.reducedMotion -> ExitTransition.None
                                else -> slideOutHorizontally(motion.sheet()) { sideTravel }
                            }
                    }
                },
        ) {
            DisposableEffect(swipe, sideways) {
                onDispose {
                    swipe.reset()
                    sideways.reset()
                }
            }
            BackPreviewSurface(back, open = sheet != null)
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        // As large as the screen, so the fading layer never cuts the glass's shadow.
                        .graphicsLayer { drawSheetBack(back, motion, swipe.alpha * sideways.alpha, outward) }
                        .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
                        .padding(
                            if (side == null) {
                                PaddingValues(horizontal = spacing.sm, vertical = spacing.pillMargin)
                            } else {
                                // As far past the bar's edge below as beside: its rounder corner then covers the bar's.
                                PaddingValues(
                                    start = spacing.pillMargin,
                                    top = spacing.pillMargin,
                                    end = spacing.pillMargin,
                                    bottom = spacing.sm,
                                )
                            },
                        ),
                contentAlignment =
                    when (side) {
                        UrlPillSide.Left -> AbsoluteAlignment.BottomLeft
                        UrlPillSide.Right -> AbsoluteAlignment.BottomRight
                        null -> Alignment.BottomCenter
                    },
            ) {
                val size =
                    if (side != null) {
                        Modifier.sideWindowSize()
                    } else {
                        Modifier
                            .widthIn(max = SHEET_MAX_WIDTH)
                            .fillMaxWidth()
                            .fillMaxHeight(SHEET_HEIGHT_FRACTION)
                    }
                val swipes = Modifier.swipeToDismiss(swipe, sideways).consumeTaps()
                val sheetModifier = size.then(swipes)
                KeyboardPrivacy(isPrivate) {
                    when (shown.sheet) {
                        LibrarySheet.Bookmarks -> {
                            BookmarksSheet(
                                bookmarks = library.bookmarks,
                                shortcuts = shortcuts,
                                onOpen = onOpen,
                                modifier = sheetModifier.testTag(BOOKMARKS_SHEET_TAG),
                                takesBack = takesBack && sheet == LibrarySheet.Bookmarks,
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
                                )
                            }
                        }

                        LibrarySheet.Site -> {
                            shown.site?.let {
                                SiteSheet(
                                    site = it,
                                    // As tall as its controls, unlike the lists: the page stays in sight.
                                    modifier =
                                        size
                                            .wrapContentHeight(Alignment.Bottom)
                                            .then(swipes)
                                            .testTag(SITE_SHEET_TAG),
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

/** A plain holder, not state: it only follows the sheet passed in. */
private class LastSheet {
    var sheet: LibrarySheet? = null
    var site: ActiveSite? = null
}

private val SHEET_MAX_WIDTH = 640.dp
private const val SHEET_HEIGHT_FRACTION = 0.85f

/** How far from its place a side window comes in as it fades in, and goes. */
private val SIDE_TRAVEL = 160.dp

const val BOOKMARKS_SHEET_TAG = "bookmarks_sheet"
const val HISTORY_SHEET_TAG = "history_sheet"
const val DOWNLOADS_SHEET_TAG = "downloads_sheet"
const val SITE_SHEET_TAG = "site_sheet"
const val LIBRARY_SCRIM_TAG = "library_scrim"
