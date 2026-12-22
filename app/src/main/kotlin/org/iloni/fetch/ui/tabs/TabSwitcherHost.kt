package org.iloni.fetch.ui.tabs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.browser.TabThumbnailStore
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.bar.BarAnchor
import org.iloni.fetch.ui.rememberBackPreview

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
 * The [TabSwitcher] over the browser while [open]. It comes and goes on the zoom curve
 * (`FetchMotion.zoom`, ADR 0002), the page shrinking into its tab's card and the card growing back
 * into the page, or the tab just picked growing into its page; when that card is out of view
 * the switcher grows out of the pill instead (see [TabSwitcherTransition]). A new tab's page
 * grows out of the New tab button ([newTab]), over the grid as the user left it. Given the [bar]'s
 * pill, the dock's Tabs / Private toggle grows out of it and goes back into it, the pill's face
 * giving way to the toggle's, as Catch's dock becomes a note's toolbar. The page is never
 * moved or detached for it. It shows the set [showingPrivate] picks, which only changes what is
 * listed: the tab on screen changes when one is picked or opened. A Back gesture ([back], which the
 * switcher's owner handles) takes it part of the way back to the page, and going through or being
 * called off, it goes on from there. With reduced motion it stays put until Back goes through.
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
    bar: BarAnchor? = null,
    newTab: NewTabEntrance = rememberNewTabEntrance(),
    back: BackPreview = rememberBackPreview(),
) {
    val haptics = FetchTheme.haptics
    val motion = FetchTheme.motion
    var pendingClose by remember { mutableStateOf<TabModel?>(null) }
    val latestCallbacks by rememberUpdatedState(callbacks)
    val latestTabs by rememberUpdatedState(tabs)
    val transition = rememberTabSwitcherTransition()
    transition.bar = bar
    transition.newTab = newTab
    transition.pageIsSplit = tabs.split != null
    // The tab picked in the switcher, which the hero carries back to the page.
    var picked by remember { mutableStateOf<String?>(null) }
    // The tabs as a new tab was opened. The switcher leaves showing these: the new tab's page is
    // already growing over them, so its card has no place among them.
    var leftWith by remember { mutableStateOf<BrowserTabsState?>(null) }

    fun commitPendingClose() {
        val tab = pendingClose ?: return
        pendingClose = null
        latestCallbacks.onClose(tab.id)
    }

    LaunchedEffect(open) {
        val progress = transition.progress
        // The progress it had taken the switcher to stays, for either way on.
        back.reset()
        if (open) {
            picked = null
            leftWith = null
            val id = latestTabs.activeTabId
            // Coming in from the page: the grid lays its cards out first, so the hero knows
            // where it lands, and its card loads the picture the hero covers the page with.
            // Meanwhile nothing of the switcher shows.
            if (progress.value == 0f) {
                for (frame in 0 until LAYOUT_FRAMES) {
                    withFrameNanos { }
                    if (transition.canFly(id) && id in transition.pictures) break
                }
            }
            transition.startFlight(id, opening = true)
            var arrived = false
            var spec = motion.zoom<Float>(1f - progress.value)
            snapshotFlow { back.isEngaged && !motion.reducedMotion }.collectLatest { engaged ->
                if (engaged) {
                    val from = progress.value
                    // Still as on the way in: what the shell passes goes, and comes back behind it.
                    transition.startFlight(latestTabs.activeTabId, opening = true)
                    spec = motion.pane(FetchMotion.FRACTION_THRESHOLD)
                    snapshotFlow { back.progress }.collect { progress.snapTo(from * (1f - BACK_SHARE * it)) }
                } else {
                    progress.animateTo(1f, spec)
                    transition.endFlight()
                    if (!arrived) haptics.sheetOpen()
                    arrived = true
                }
            }
        } else {
            commitPendingClose()
            val opened = newTab.flight?.takeIf { it.fromSwitcher }
            try {
                if (progress.value == 0f) return@LaunchedEffect
                transition.startFlight(if (opened != null) null else picked ?: latestTabs.activeTabId, opening = false)
                val zoom = motion.zoom<Float>(progress.value)
                opened?.let { launch { it.progress.animateTo(1f, zoom) } }
                progress.animateTo(0f, zoom)
                transition.endFlight()
            } finally {
                newTab.end(opened)
            }
        }
    }
    val latestOpen by rememberUpdatedState(open)
    val present by remember { derivedStateOf { latestOpen || transition.progress.value > 0f } }
    // The switcher draws the bar's pill while it is here (DockShell), once it knows where the
    // pill stands. Both read this while drawing, and this runs before the frame draws, so the
    // two trade places on one frame.
    if (bar != null) {
        val lend = present && transition.shellPlaced
        SideEffect { bar.lent = lend }
        DisposableEffect(bar) { onDispose { bar.lent = false } }
    }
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
        DisposableEffect(transition) { onDispose { transition.switcherGone() } }
        val hidden = pendingClose?.id
        val listed = leftWith?.takeUnless { open } ?: tabs

        fun TabModel.toCard(activeId: String?) =
            TabCard(id, title(this), host(this), isActive = id == activeId, url = url)

        // Once the switcher is leaving, its cards and buttons no longer act: the hero is already
        // on its way back to the page it was given. Nor once it makes way for a new tab, which a
        // second quick tap can find before the switcher knows that it is closed.
        fun whileOpen(action: () -> Unit) {
            if (latestOpen && !newTab.leavesSwitcher) action()
        }
        TabSwitcher(
            normalTabs = listed.normalTabs.filter { it.id != hidden }.map { it.toCard(listed.activeNormalTabId) },
            privateTabs = listed.privateTabs.map { it.toCard(listed.activePrivateTabId) },
            showingPrivate = showingPrivate,
            pictures = pictures,
            undoTitle = pendingClose?.let(title),
            liveBlur = liveBlur,
            transition = transition,
            leaving = !open,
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
                            haptics.tabSwitch()
                            leftWith = tabs.copy(normalTabs = tabs.normalTabs.filter { it.id != pendingClose?.id })
                            newTab.beginFromSwitcher(transition.newTabButton)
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
 * At most this many frames for the grid to lay its cards out, and the hero's picture to load,
 * before the switcher comes in. The first is usually enough; when the card cannot be shown whole
 * the switcher comes in from the pill, and a tab with no picture yet shows its stand-in.
 */
private const val LAYOUT_FRAMES = 2

/** How much of the way back to the page a Back gesture takes the switcher before it goes through. */
private const val BACK_SHARE = 0.4f

/** How long a closed regular tab can be brought back. */
internal const val UNDO_TIMEOUT_MS = 4_000L
