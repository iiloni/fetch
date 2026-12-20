package org.iloni.fetch.ui.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.ui.DismissScrim
import org.iloni.fetch.ui.consumeTaps
import org.iloni.fetch.ui.downloads.DownloadsSheet
import org.iloni.fetch.ui.library.BookmarksSheet
import org.iloni.fetch.ui.library.HistorySheet
import org.iloni.fetch.ui.library.LibraryRepositories

/** The library sheets the menu opens (spec: Bookmarks and History, Downloads). */
enum class LibrarySheet { Bookmarks, History, Downloads }

/**
 * Presents the open library [sheet] over the browser: anchored to the bottom like the pill, on
 * the sheet spring, a tap outside dismissing it. Opening a bookmark or history entry hands its
 * address to [onOpen]. The Downloads sheet lists [downloads], and keeps it in step with the
 * system while it is open; without them it is never shown.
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
) {
    val motion = FetchTheme.motion
    val spacing = FetchTheme.spacing
    val haptics = FetchTheme.haptics
    // The sheet that was open, so it keeps its content while it slides away.
    val shown = remember { LastSheet() }
    if (sheet != null) shown.sheet = sheet
    LaunchedEffect(sheet) { if (sheet != null) haptics.sheetOpen() }

    Box(modifier.fillMaxSize()) {
        if (sheet != null) DismissScrim(onDismiss, Modifier.testTag(LIBRARY_SCRIM_TAG))
        AnimatedVisibility(
            visible = sheet != null,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(motion.quick()) + slideInVertically(motion.sheet()) { it / 3 },
            exit = fadeOut(motion.quick()) + slideOutVertically(motion.sheet()) { it / 3 },
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
                        .padding(horizontal = spacing.sm, vertical = spacing.pillMargin),
                contentAlignment = Alignment.BottomCenter,
            ) {
                val sheetModifier =
                    Modifier
                        .widthIn(max = SHEET_MAX_WIDTH)
                        .fillMaxWidth()
                        .fillMaxHeight(SHEET_HEIGHT_FRACTION)
                        .consumeTaps()
                when (shown.sheet) {
                    LibrarySheet.Bookmarks -> {
                        BookmarksSheet(
                            bookmarks = library.bookmarks,
                            shortcuts = shortcuts,
                            onOpen = onOpen,
                            modifier = sheetModifier.testTag(BOOKMARKS_SHEET_TAG),
                        )
                    }

                    LibrarySheet.History -> {
                        HistorySheet(
                            history = library.history,
                            cleaner = library.cleaner,
                            onOpen = onOpen,
                            modifier = sheetModifier.testTag(HISTORY_SHEET_TAG),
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

                    null -> {
                        Unit
                    }
                }
            }
        }
    }
}

/** A plain holder, not state: it only follows the sheet passed in. */
private class LastSheet {
    var sheet: LibrarySheet? = null
}

private val SHEET_MAX_WIDTH = 640.dp
private const val SHEET_HEIGHT_FRACTION = 0.85f

const val BOOKMARKS_SHEET_TAG = "bookmarks_sheet"
const val HISTORY_SHEET_TAG = "history_sheet"
const val DOWNLOADS_SHEET_TAG = "downloads_sheet"
const val LIBRARY_SCRIM_TAG = "library_scrim"
