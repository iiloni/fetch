package org.iloni.fetch.ui.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.iloni.fetch.R
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.ui.RecentsCover

/**
 * Whether anything of private browsing is on screen: its tabs, which their panes, windows and previews go with
 * ([isPrivate]), the tab switcher's list of them ([listsPrivateTabs]), or over a regular tab the name of a private file, in the
 * Downloads sheet ([listsPrivateFiles]) or in the question before a download ([asksForPrivateFile]).
 */
internal fun showsPrivateBrowsing(
    isPrivate: Boolean,
    listsPrivateTabs: Boolean,
    listsPrivateFiles: Boolean,
    asksForPrivateFile: Boolean,
): Boolean = isPrivate || listsPrivateTabs || listsPrivateFiles || asksForPrivateFile

/**
 * Has [cover] keep Fetch out of Android's app switcher while private browsing shows ([showsPrivateBrowsing]). It is told
 * with the frame that first shows it, and of its end only when that has left the screen, animations included.
 */
@Composable
internal fun RecentsPrivacy(
    cover: RecentsCover,
    isPrivate: Boolean,
    listsPrivateTabs: Boolean,
    listsDownloads: Boolean,
    downloads: FetchDownloadManager?,
) {
    val hasPrivateFiles by
        remember(downloads, listsDownloads) {
            if (listsDownloads && downloads != null) downloads.hasPrivateFiles() else flowOf(false)
        }.collectAsStateWithLifecycle(initialValue = false)
    val asked by (downloads?.pending ?: NothingAsked).collectAsStateWithLifecycle()
    val hides =
        showsPrivateBrowsing(
            isPrivate = isPrivate,
            listsPrivateTabs = listsPrivateTabs,
            listsPrivateFiles = listsDownloads && hasPrivateFiles,
            asksForPrivateFile = asked?.isPrivate == true,
        )
    val privateColor = FetchTheme.colors.privateSurface.toArgb()
    val background = FetchTheme.colors.background.toArgb()
    val text = stringResource(R.string.new_tab_private_title)
    val style = FetchTheme.typography.title.copy(color = FetchTheme.colors.content)
    val measurer = rememberTextMeasurer()
    val label = remember(measurer, text, style) { measurer.measure(text, style) }
    DisposableEffect(cover, hides, privateColor, label) {
        if (hides) cover.hide(privateColor, label)
        onDispose {}
    }
    LaunchedEffect(cover, hides, background) {
        if (hides) return@LaunchedEffect
        delay(PRIVATE_LEAVES_MS)
        cover.show(background)
    }
}

private fun FetchDownloadManager.hasPrivateFiles(): Flow<Boolean> =
    items.map { items -> items.any { it.isPrivate } }.distinctUntilChanged()

private val NothingAsked: StateFlow<DownloadRequest?> = MutableStateFlow(null)

/** Longer than the tab switcher, a sheet or a page takes to leave. */
internal const val PRIVATE_LEAVES_MS = 1_000L
