package org.iloni.fetch.ui.tabs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.browser.TabThumbnailStore
import org.iloni.fetch.core.design.FetchTheme

/** What the switcher asks of the browser. */
data class TabSwitcherCallbacks(
    val onSelect: (String) -> Unit,
    val onClose: (String) -> Unit,
    val onNewTab: (isPrivate: Boolean) -> Unit,
    val onCloseAllPrivate: () -> Unit,
    val onShowPrivate: (Boolean) -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * The [TabSwitcher] over the browser while [open]. It comes in on the hero spring and goes on
 * the sheet spring (ADR 0002), the page shrinking into its tab's card and the card growing back
 * into the page, or the tab just picked growing into its page; when that card is out of view
 * the switcher grows out of the pill instead (see [TabSwitcherTransition]). The page is never
 * moved or detached for it. It shows the set [showingPrivate] picks, which only changes what is
 * listed: the tab on screen changes when one is picked or opened.
 *
 * A regular tab closed here can be brought back for a few seconds: it stays open, hidden, and
 * really closes when the undo bar goes, another tab closes, a tab is picked or opened, the
 * switcher leaves or the app goes to the background. Keeping it open, rather than reopening it, brings it back exactly as it
 * was, history and form contents included. A private tab closes at once and never comes back.
 */
@Composable
fun TabSwitcherHost(
    open: Boolean,
    tabs: BrowserTabsState,
    showingPrivate: Boolean,
    callbacks: TabSwitcherCallbacks,
    title: (TabModel) -> String,
    host: (TabModel) -> String,
    modifier: Modifier = Modifier,
    pictures: TabPictures? = null,
    liveBlur: Boolean = true,
) {
    val haptics = FetchTheme.haptics
    val motion = FetchTheme.motion
    var pendingClose by remember { mutableStateOf<TabModel?>(null) }
    val latestCallbacks by rememberUpdatedState(callbacks)
    val latestTabs by rememberUpdatedState(tabs)
    val transition = rememberTabSwitcherTransition()
    // The tab picked in the switcher, which the hero carries back to the page.
    var picked by remember { mutableStateOf<String?>(null) }
    // A new tab has no card to grow from yet (and the tabs passed in may not show it yet).
    var openedNewTab by remember { mutableStateOf(false) }

    fun commitPendingClose() {
        val tab = pendingClose ?: return
        pendingClose = null
        latestCallbacks.onClose(tab.id)
    }

    LaunchedEffect(open) {
        val progress = transition.progress
        if (open) {
            picked = null
            openedNewTab = false
            transition.heroTabId = latestTabs.activeTabId
            // Coming in from the page: the grid lays its cards out first, so the hero knows
            // where it lands. Meanwhile nothing of the switcher shows.
            if (progress.value == 0f) {
                for (frame in 0 until LAYOUT_FRAMES) {
                    withFrameNanos { }
                    if (transition.canFly(transition.heroTabId)) break
                }
            }
            transition.flying = transition.canFly(transition.heroTabId)
            progress.animateTo(1f, motion.hero())
            transition.flying = false
            haptics.sheetOpen()
        } else {
            commitPendingClose()
            if (progress.value == 0f) return@LaunchedEffect
            val id = picked ?: latestTabs.activeTabId
            transition.heroTabId = id
            transition.flying = !openedNewTab && transition.canFly(id)
            progress.animateTo(0f, motion.sheet())
            progress.snapTo(0f)
            transition.flying = false
        }
    }
    val latestOpen by rememberUpdatedState(open)
    val present by remember { derivedStateOf { latestOpen || transition.progress.value > 0f } }
    // Android may end the process once the app is in the background, and the tabs are saved
    // then: a tab the user closed must not come back at the next launch.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { commitPendingClose() }
    LaunchedEffect(pendingClose) {
        if (pendingClose == null) return@LaunchedEffect
        delay(UNDO_TIMEOUT_MS)
        commitPendingClose()
    }
    DisposableEffect(Unit) { onDispose { commitPendingClose() } }

    if (present) {
        val hidden = pendingClose?.id

        fun TabModel.toCard(activeId: String?) = TabCard(id, title(this), host(this), isActive = id == activeId)

        // Once the switcher is leaving, its cards and buttons no longer act: the hero is already
        // on its way back to the page it was given.
        fun whileOpen(action: () -> Unit) {
            if (latestOpen) action()
        }
        TabSwitcher(
            normalTabs = tabs.normalTabs.filter { it.id != hidden }.map { it.toCard(tabs.activeNormalTabId) },
            privateTabs = tabs.privateTabs.map { it.toCard(tabs.activePrivateTabId) },
            showingPrivate = showingPrivate,
            pictures = pictures,
            undoTitle = pendingClose?.let(title),
            liveBlur = liveBlur,
            transition = transition,
            modifier = modifier,
            actions =
                TabSwitcherActions(
                    // The pick or new tab comes first, then the hidden tab closes: closing it first
                    // would show (and open) its neighbor, or leave a blank tab for the last one.
                    onSelect = { id ->
                        whileOpen {
                            haptics.tabSwitch()
                            picked = id
                            callbacks.onSelect(id)
                            commitPendingClose()
                            callbacks.onDismiss()
                        }
                    },
                    onClose = { id ->
                        whileOpen {
                            val tab = tabs.find(id)
                            if (tab?.isPrivate == true) {
                                commitPendingClose()
                                callbacks.onClose(id)
                            } else if (tab != null) {
                                commitPendingClose()
                                pendingClose = tab
                            }
                        }
                    },
                    onNewTab = {
                        whileOpen {
                            openedNewTab = true
                            callbacks.onNewTab(showingPrivate)
                            commitPendingClose()
                        }
                    },
                    onShowPrivate = { private ->
                        whileOpen {
                            if (private != showingPrivate) haptics.tabSwitch()
                            callbacks.onShowPrivate(private)
                        }
                    },
                    onCloseAllPrivate = {
                        whileOpen {
                            commitPendingClose()
                            callbacks.onCloseAllPrivate()
                            haptics.confirm()
                        }
                    },
                    onUndo = {
                        if (latestOpen && pendingClose != null) {
                            pendingClose = null
                            haptics.confirm()
                        }
                    },
                    onDismiss = {
                        commitPendingClose()
                        callbacks.onDismiss()
                    },
                ),
        )
    }
}

/** The thumbnail store's pictures for the switcher. */
fun TabThumbnailStore.asTabPictures(): TabPictures =
    object : TabPictures {
        override val changes: StateFlow<Long> get() = this@asTabPictures.changes

        override suspend fun load(tabId: String): ImageBitmap? = this@asTabPictures.load(tabId)?.asImageBitmap()
    }

/**
 * At most this many frames for the grid to lay its cards out before the switcher comes in. The
 * first is usually enough; when the card cannot be shown whole the switcher comes in from the pill.
 */
private const val LAYOUT_FRAMES = 2

/** How long a closed regular tab can be brought back. */
internal const val UNDO_TIMEOUT_MS = 4_000L
