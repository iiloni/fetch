package org.iloni.fetch.ui.tabs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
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
 * The [TabSwitcher] over the browser while [open], growing out of the pill and settling back
 * into it on the hero spring (ADR 0002). It shows the set [showingPrivate] picks, which only
 * changes what is listed: the tab on screen changes when one is picked or opened.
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

    fun commitPendingClose() {
        val tab = pendingClose ?: return
        pendingClose = null
        latestCallbacks.onClose(tab.id)
    }

    LaunchedEffect(open) { if (!open) commitPendingClose() }
    // Android may end the process once the app is in the background, and the tabs are saved
    // then: a tab the user closed must not come back at the next launch.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { commitPendingClose() }
    LaunchedEffect(pendingClose) {
        if (pendingClose == null) return@LaunchedEffect
        delay(UNDO_TIMEOUT_MS)
        commitPendingClose()
    }
    DisposableEffect(Unit) { onDispose { commitPendingClose() } }

    AnimatedVisibility(
        visible = open,
        modifier = modifier,
        enter =
            fadeIn(motion.quick()) +
                scaleIn(motion.hero(), initialScale = HERO_SCALE, transformOrigin = FromThePill) +
                slideInVertically(motion.hero()) { it / HERO_LIFT_FRACTION },
        exit =
            fadeOut(motion.quick()) +
                scaleOut(motion.sheet(), targetScale = HERO_SCALE, transformOrigin = FromThePill) +
                slideOutVertically(motion.sheet()) { it / HERO_LIFT_FRACTION },
    ) {
        val settled = transition.currentState == EnterExitState.Visible && !transition.isRunning
        LaunchedEffect(settled) { if (settled) haptics.sheetOpen() }

        val hidden = pendingClose?.id

        fun TabModel.toCard(activeId: String?) = TabCard(id, title(this), host(this), isActive = id == activeId)
        TabSwitcher(
            normalTabs = tabs.normalTabs.filter { it.id != hidden }.map { it.toCard(tabs.activeNormalTabId) },
            privateTabs = tabs.privateTabs.map { it.toCard(tabs.activePrivateTabId) },
            showingPrivate = showingPrivate,
            pictures = pictures,
            undoTitle = pendingClose?.let(title),
            liveBlur = liveBlur,
            actions =
                TabSwitcherActions(
                    // The pick or new tab comes first, then the hidden tab closes: closing it first
                    // would show (and open) its neighbor, or leave a blank tab for the last one.
                    onSelect = { id ->
                        haptics.tabSwitch()
                        callbacks.onSelect(id)
                        commitPendingClose()
                        callbacks.onDismiss()
                    },
                    onClose = { id ->
                        val tab = tabs.find(id)
                        if (tab?.isPrivate == true) {
                            commitPendingClose()
                            callbacks.onClose(id)
                        } else if (tab != null) {
                            commitPendingClose()
                            pendingClose = tab
                        }
                    },
                    onNewTab = {
                        callbacks.onNewTab(showingPrivate)
                        commitPendingClose()
                    },
                    onShowPrivate = { private ->
                        if (private != showingPrivate) haptics.tabSwitch()
                        callbacks.onShowPrivate(private)
                    },
                    onCloseAllPrivate = {
                        commitPendingClose()
                        callbacks.onCloseAllPrivate()
                        haptics.confirm()
                    },
                    onUndo = {
                        if (pendingClose != null) {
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

/** How long a closed regular tab can be brought back. */
internal const val UNDO_TIMEOUT_MS = 4_000L

/** The pill sits at the bottom center: the switcher grows from there and returns to it. */
private val FromThePill = TransformOrigin(0.5f, 1f)
private const val HERO_SCALE = 0.88f
private const val HERO_LIFT_FRACTION = 8
