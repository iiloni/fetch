package org.iloni.fetch.ui.tabs

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.iloni.fetch.R
import org.iloni.fetch.browser.BrowserTabsState
import org.iloni.fetch.browser.SplitSlot
import org.iloni.fetch.browser.TabModel
import org.iloni.fetch.browser.TabThumbnailStore
import org.iloni.fetch.browser.closedByCloseAll
import org.iloni.fetch.browser.groupsOf
import org.iloni.fetch.browser.isFloating
import org.iloni.fetch.browser.tabsOf
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.design.FetchMotion
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.ui.BackPreview
import org.iloni.fetch.ui.bar.BarAnchor
import org.iloni.fetch.ui.rememberBackPreview
import kotlin.math.abs
import kotlin.math.sqrt

/** What the switcher asks of the browser. */
data class TabSwitcherCallbacks(
    val onSelect: (String) -> Unit,
    /** Closes tabs of one set, together. */
    val onClose: (List<String>) -> Unit,
    /** Shows a new tab page, but none of the tabs [closing]: those are hidden, about to close. */
    val onNewTab: (isPrivate: Boolean, closing: Set<String>) -> Unit,
    val onShowPrivate: (Boolean) -> Unit,
    val onDismiss: () -> Unit,
    /** Gathers tabs of one set into a new group. */
    val onGroup: (tabIds: List<String>, name: String, color: TabGroupColor) -> Unit = { _, _, _ -> },
    val onAddToGroup: (tabIds: List<String>, groupId: String) -> Unit = { _, _ -> },
    val onRemoveFromGroup: (tabIds: List<String>) -> Unit = {},
    /** Pins tabs of one set, or has pinned ones be ordinary ones again, the last of all: next to the pinned ones in the grid. */
    val onPin: (tabIds: List<String>, pin: Boolean) -> Unit = { _, _ -> },
    val onToggleGroup: (groupId: String) -> Unit = {},
    /** Opens a group's name and color. */
    val onEditGroup: (groupId: String) -> Unit = {},
    val onBookmark: (tabIds: List<String>) -> Unit = {},
    /** Shows two tabs of one set in split view; null where there is no room for it. */
    val onSplit: ((first: String, second: String) -> Unit)? = null,
    /** Has a tab's page stand in a floating window; null where there is no room for one. */
    val onFloat: ((tabId: String) -> Unit)? = null,
    /** Shows a tab beside the one on screen or behind it, as [TabPicker] asked. False if it could not. */
    val onPick: (tabId: String) -> Boolean = { false },
    /** Shows a new tab page there. */
    val onPickNewTab: () -> Unit = {},
    /**
     * Has the page that [TabPicker] is about float where it says, over the tab shown last, or a new one if there is no
     * other. The tab that comes up, or null for a new one.
     */
    val onTakeLast: () -> String? = { null },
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
 * Regular tabs closed here, one or many at once, can be brought back for a few seconds: they stay open,
 * hidden, and really close when the undo bar goes, others close, a tab is picked or opened, the
 * switcher leaves or the app goes to the background. Keeping them open, rather than reopening them, brings
 * them back exactly as they were: place, group, history and form contents included. Private tabs close at
 * once and never come back, so closing several asks first. So does closing a selection with pinned tabs in it, which
 * Close all leaves open. Once really closed, the regular ones are the
 * menu's to reopen, from their state.
 *
 * A [pull], up from the bar, brings the switcher in under the finger, the page in the finger's hold, and hands it
 * over as it is let go: on into the switcher once [open], or back to the page. In split view both pages go, from
 * and to where [panes] has them at rest, in the switcher's pixels, and so they do without a finger.
 *
 * The [selection] is the caller's, who has Back end it ([selectionBack]) before it closes the switcher.
 *
 * While the [picker] has a tab to choose for split view the same cards show around the page on screen, but for its own,
 * whether or not the switcher is [open]: only to choose from, as nothing changes among the tabs until then. A [pull]
 * let go over the upper half goes on into that, its cards where they were. Without any other tab it is a new one at once.
 * A tab for the page to float over is chosen in the same way, unless it is to be the one shown last.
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
    selection: TabSelection = rememberTabSelection(),
    selectionBack: BackPreview? = null,
    pull: SwitcherPull = rememberSwitcherPull(),
    panes: (SplitSlot) -> Rect? = { null },
    picker: TabPicker = rememberTabPicker(),
) {
    val haptics = FetchTheme.haptics
    val motion = FetchTheme.motion
    val context = LocalContext.current
    // The regular tabs that were closed and can still come back.
    var pendingClose by remember { mutableStateOf(emptyList<TabModel>()) }
    // The pinned ones that Close all left open meanwhile.
    var pendingKept by remember { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf<SwitcherDialog?>(null) }
    val latestCallbacks by rememberUpdatedState(callbacks)
    val latestTabs by rememberUpdatedState(tabs)
    val transition = rememberTabSwitcherTransition()
    transition.bar = bar
    transition.newTab = newTab
    transition.pull = pull
    transition.panes = panes
    transition.picker = picker
    picker.fraction = { transition.fraction }
    transition.onScreen = setOfNotNull(tabs.stageTabId, tabs.pairedTab?.id)
    transition.navigationFades = motion.reducedMotion
    // The tab picked in the switcher, which the hero carries back to the page.
    var picked by remember { mutableStateOf<String?>(null) }
    // The tabs as a new tab was opened. The switcher leaves showing these: the new tab's page is
    // already growing over them, so its card has no place among them, and one open before keeps its own.
    var leftWith by remember { mutableStateOf<BrowserTabsState?>(null) }

    fun commitPendingClose() {
        val tabs = pendingClose.ifEmpty { return }
        pendingClose = emptyList()
        latestCallbacks.onClose(tabs.map { it.id })
    }

    fun close(
        ids: List<String>,
        kept: Int = 0,
    ) {
        val closing = ids.mapNotNull(latestTabs::find)
        if (closing.isEmpty()) return
        commitPendingClose()
        pendingKept = kept
        if (closing.any { it.isPrivate }) latestCallbacks.onClose(ids) else pendingClose = closing
    }

    fun pairOf(tabId: String?) = latestTabs.split?.takeIf { tabId != null && tabId in it }

    /** The tabs that one can be chosen from to go beside the page of [pageTabId]. */
    fun choices(pageTabId: String?) = latestTabs.tabsOf(showingPrivate).filter { it.id != pageTabId }

    /** The pane for the tab that comes up, in the root's pixels; null where it fills the screen. */
    fun paneForTab(): Rect? =
        picker.slot.opposite
            .takeIf { picker.place == TabPickPlace.Pane }
            ?.let(transition.panes)
            ?.let(transition::inRoot)

    fun pickNewTab(from: Rect?) {
        leftWith = latestTabs
        if (picker.place == TabPickPlace.Behind) pull.freeze()
        newTab.beginFromSwitcher(from, pane = paneForTab())
        latestCallbacks.onPickNewTab()
        picker.choose(TabPicker.Choice.NewTab)
    }

    fun takeLast() {
        val before = latestTabs
        pull.freeze()
        val shown = latestCallbacks.onTakeLast()
        if (shown == null) {
            leftWith = before
            newTab.beginFromSwitcher(transition.shellBounds()?.let(transition::inRoot))
        }
        picker.choose(shown?.let(TabPicker.Choice::Tab) ?: TabPicker.Choice.NewTab)
    }

    LaunchedEffect(open, picker.isPicking) {
        val progress = transition.progress
        // The progress it had taken the switcher to stays, for either way on.
        back.reset()
        if (picker.isPicking) {
            leftWith = null
            // Out of a finger's hold the page goes on to its half from where it was.
            val lands = pull.phase == SwitcherPull.Phase.Landing && pull.isLeading && transition.flying
            val hasChoice = !picker.takesLast && choices(picker.pageTabId).isNotEmpty()
            val goesAtOnce = picker.takesLast || (picker.place == TabPickPlace.Behind && !hasChoice)
            var velocity =
                if (lands) {
                    takeOver(transition, pull, target = 1f, motion, lands = true, isThere = goesAtOnce)
                } else {
                    0f
                }
            pull.finish()
            if (!lands) {
                transition.startPicking()
                if (progress.value == 0f) repeat(LAYOUT_FRAMES) { withFrameNanos { } }
            }
            if (!hasChoice) {
                if (lands) haptics.confirm()
                if (goesAtOnce) {
                    takeLast()
                    return@LaunchedEffect
                }
                pickNewTab(transition.shellBounds()?.let(transition::inRoot))
                return@LaunchedEffect
            }
            var arrived = false
            snapshotFlow { back.isEngaged && !motion.reducedMotion }.collectLatest { engaged ->
                if (engaged) {
                    val from = progress.value
                    snapshotFlow { back.progress }.collect { progress.snapTo(from * (1f - BACK_SHARE * it)) }
                } else {
                    val started = velocity.also { velocity = 0f }
                    progress.animateTo(1f, motion.pane(FetchMotion.FRACTION_THRESHOLD), started)
                    transition.awaitDrift()
                    if (!arrived) {
                        if (lands) {
                            haptics.confirm()
                        } else {
                            haptics.sheetOpen()
                        }
                    }
                    arrived = true
                    transition.uncover(motion)
                    transition.endFlight()
                }
            }
        } else if (open) {
            picker.end()
            picked = null
            leftWith = null
            var arrived = false
            // Out of a finger's hold: on from where it was, as fast as it was.
            val led = pull.isLeading
            var velocity = if (led) takeOver(transition, pull, target = 1f, motion) else 0f
            pull.finish()
            if (!led) {
                val id = latestTabs.stageTabId
                // Coming in from the page: the grid lays its cards out first, so the hero knows
                // where it lands, and its card loads the picture the hero covers the page with.
                // Meanwhile nothing of the switcher shows.
                if (progress.value == 0f) transition.awaitCard(id)
                transition.startFlight(id, opening = true, pair = pairOf(id))
            }
            var spec = if (led) motion.pane(FetchMotion.FRACTION_THRESHOLD) else motion.zoom(1f - progress.value)
            snapshotFlow { back.isEngaged && !motion.reducedMotion }.collectLatest { engaged ->
                if (engaged) {
                    val from = progress.value
                    // Still as on the way in: what the shell passes goes, and comes back behind it.
                    val id = latestTabs.stageTabId
                    transition.startFlight(id, opening = true, pair = pairOf(id))
                    spec = motion.pane(FetchMotion.FRACTION_THRESHOLD)
                    snapshotFlow { back.progress }.collect { progress.snapTo(from * (1f - BACK_SHARE * it)) }
                } else {
                    val started = velocity.also { velocity = 0f }
                    progress.animateTo(1f, spec, started)
                    transition.awaitDrift()
                    transition.endFlight()
                    if (!arrived) haptics.sheetOpen()
                    arrived = true
                }
            }
        } else {
            commitPendingClose()
            selection.end()
            dialog = null
            val opened = newTab.flight?.takeIf { it.fromSwitcher }
            try {
                if (progress.value == 0f) return@LaunchedEffect
                if (picker.isShown) {
                    transition.endPicking((picker.choice as? TabPicker.Choice.Tab)?.id)
                } else {
                    // A floating tab has its window come in over the stage, which the switcher goes back to.
                    val shown = picked?.takeUnless(latestTabs::isFloating) ?: latestTabs.stageTabId
                    val id = if (opened != null) null else shown
                    transition.startFlight(id, opening = false, pair = pairOf(id))
                }
                val zoom = motion.zoom<Float>(progress.value)
                opened?.let { launch { it.progress.animateTo(1f, zoom) } }
                // Turned back before it was all the way out of a finger's hold.
                for (hero in transition.heroes) {
                    launch { hero.drift.animateTo(Rect.Zero, motion.zoom(progress.value)) }
                }
                progress.animateTo(0f, zoom)
                transition.endFlight()
            } finally {
                newTab.end(opened)
                // Unless one is to be chosen again.
                if (!picker.isPicking) picker.end()
            }
        }
    }
    val latestOpen by rememberUpdatedState(open)
    val latestMotion by rememberUpdatedState(motion)
    LaunchedEffect(pull, transition) {
        val progress = transition.progress
        // Letting it finish is no reason to stop what goes on from there.
        snapshotFlow { pull.phase }.filter { it != SwitcherPull.Phase.Idle }.collectLatest { phase ->
            when (phase) {
                SwitcherPull.Phase.Held -> {
                    // It goes back to the tabs as they are now, too.
                    leftWith = null
                    if (latestMotion.reducedMotion) return@collectLatest
                    val id = latestTabs.stageTabId
                    transition.awaitHeldCard(id, showsPicture = !pull.canRecord)
                    transition.startFlight(id, opening = true, byFinger = true, pair = pairOf(id))
                    pull.lead(latestMotion)
                }

                SwitcherPull.Phase.Returning -> {
                    if (pull.isLeading && !pull.isDropped) {
                        val velocity = takeOver(transition, pull, target = 0f, latestMotion)
                        val id = transition.heroTabId
                        transition.startFlight(id, opening = false, pair = pairOf(id))
                        pull.finish()
                        pull.goesOnWith(progress)
                        progress.animateTo(0f, latestMotion.pane(FetchMotion.FRACTION_THRESHOLD), velocity)
                        transition.awaitDrift()
                    }
                    transition.endFlight()
                    pull.finish()
                }

                // By the effect above, once the switcher is open or a tab is to be chosen.
                else -> {
                    Unit
                }
            }
        }
    }
    // While [pull] has it, before anything of it shows: the cards are laid out for the page to go to. With
    // reduced motion nothing follows the finger, and the switcher comes once it is let go.
    val present by remember(pull, picker) {
        derivedStateOf {
            val pullShows = pull.phase != SwitcherPull.Phase.Idle && !latestMotion.reducedMotion
            latestOpen || picker.isShown || transition.progress.value > 0f || pullShows
        }
    }
    // The switcher draws the bar's pill while it is here (DockShell), once it knows where the
    // pill stands. Both read this while drawing, and this runs before the frame draws, so the
    // two trade places on one frame.
    if (bar != null) {
        val lend = present && transition.shellPlaced
        SideEffect { bar.lent = lend }
        DisposableEffect(bar, transition) {
            bar.navigationHeld = transition::navigationHeld
            onDispose {
                bar.lent = false
                bar.navigationHeld = { null }
            }
        }
    }
    // Android may end the process once the app is in the background, and the tabs are saved
    // then: a tab the user closed must not come back at the next launch.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { commitPendingClose() }
    LaunchedEffect(pendingClose) {
        if (pendingClose.isEmpty()) return@LaunchedEffect
        delay(UNDO_TIMEOUT_MS)
        commitPendingClose()
    }
    DisposableEffect(Unit) { onDispose { commitPendingClose() } }

    if (present) {
        DisposableEffect(transition) { onDispose { transition.switcherGone() } }
        val hidden = pendingClose.mapTo(mutableSetOf()) { it.id }
        // A pull brings the switcher in anew, though it is not open yet.
        val leaves = !open && !picker.isPicking && pull.phase == SwitcherPull.Phase.Idle
        val listed = leftWith?.takeIf { leaves } ?: tabs

        // A collapsed group shows its tabs on screen, and goes on showing them when another comes on
        // screen, until it is folded again: picking a tab must not move the cards the hero flies over.
        val pageTabId = picker.pageTabId?.takeUnless { picker.takesLast }
        val onScreen =
            if (pageTabId !=
                null
            ) {
                emptySet()
            } else {
                listOfNotNull(listed.stageTabId, listed.pairedTab?.id, listed.floating?.tabId).toSet()
            }
        var keptInSight by remember { mutableStateOf(onScreen) }
        val shownTabs = keptInSight + onScreen
        SideEffect { if (open) keptInSight = shownTabs }

        val set = listed.tabsOf(showingPrivate).filter { it.id !in hidden }
        // Nothing left to choose from: the last of them closed elsewhere.
        LaunchedEffect(set.isEmpty()) { if (set.isEmpty()) selection.end() }

        fun TabModel.toCard(activeId: String?) =
            TabCard(
                id,
                title(this),
                host(this),
                isActive = id == activeId,
                url = url,
                groupId = groupId,
                isFloating = listed.isFloating(id),
                isPinned = isPinned,
            )

        // Once the switcher is leaving, its cards and buttons no longer act: the hero is already
        // on its way back to the page it was given. Nor once it makes way for a new tab, which a
        // second quick tap can find before the switcher knows that it is closed.
        fun whileOpen(action: () -> Unit) {
            if ((latestOpen || picker.isPicking) && !newTab.leavesSwitcher) action()
        }

        fun closeSelected(ids: List<String>) =
            whileOpen {
                val asks = (showingPrivate && ids.size > 1) || set.any { it.isPinned && it.id in ids }
                if (asks) {
                    dialog = SwitcherDialog.Close(ids)
                } else {
                    close(ids)
                    haptics.confirm()
                    selection.end()
                }
            }

        fun closeAll() {
            val closing = set.closedByCloseAll(showingPrivate).map { it.id }
            when {
                showingPrivate -> {
                    closeSelected(closing)
                }

                closing.isEmpty() -> {
                    whileOpen {
                        haptics.reject()
                        Toast.makeText(context, R.string.tabs_pinned_stay, Toast.LENGTH_SHORT).show()
                    }
                }

                else -> {
                    whileOpen {
                        close(closing, kept = set.size - closing.size)
                        haptics.confirm()
                    }
                }
            }
        }

        fun settle(change: () -> Unit) =
            whileOpen {
                dialog = null
                change()
                haptics.confirm()
                selection.end()
            }
        val pick =
            pageTabId?.let { id ->
                val index = set.indexOfFirst { it.id == id }
                val page = remember(id) { listed.find(id)?.toCard(activeId = null) }
                val near = (set.getOrNull(index - 1) ?: set.getOrNull(index + 1))?.id
                page?.let { TabPick(it, near, picker.place) }
            }

        // None of them is on screen as one is chosen to go beside the page there, whose own is not among them.
        fun cards(
            tabs: List<TabModel>,
            activeId: String?,
        ) = tabs.filter { it.id !in hidden && it.id != pageTabId }.map { it.toCard(activeId.takeIf { pick == null }) }
        TabSwitcher(
            normalTabs = cards(listed.normalTabs, listed.activeNormalTabId),
            privateTabs = cards(listed.privateTabs, listed.activePrivateTabId),
            showingPrivate = showingPrivate,
            pictures = pictures,
            undoTabs = pendingClose.map { it.toCard(activeId = null) },
            undoKept = pendingKept,
            liveBlur = liveBlur,
            transition = transition,
            leaving = !open && !picker.isPicking,
            pick = pick,
            normalGroups = listed.normalGroups,
            privateGroups = listed.privateGroups,
            shownTabs = shownTabs,
            selection = selection,
            selectionBack = selectionBack,
            modifier = if (pull.isHeld) modifier.callsOff(pull) else modifier,
            actions =
                TabSwitcherActions(
                    // The pick or new tab comes first, then the hidden tab closes: closing it first
                    // would show (and open) its neighbor, or leave a blank tab for the last one.
                    onSelect = { id ->
                        whileOpen {
                            haptics.tabSwitch()
                            if (picker.isPicking) {
                                if (picker.place == TabPickPlace.Behind) pull.freeze()
                                if (callbacks.onPick(id)) {
                                    picker.choose(TabPicker.Choice.Tab(id))
                                } else {
                                    picker.callOff()
                                }
                                return@whileOpen
                            }
                            picked = id
                            callbacks.onSelect(id)
                            commitPendingClose()
                            callbacks.onDismiss()
                        }
                    },
                    onClose = { id -> whileOpen { close(listOf(id)) } },
                    onFloat =
                        callbacks.onFloat?.let { float ->
                            { id: String ->
                                whileOpen {
                                    float(id)
                                    commitPendingClose()
                                    callbacks.onDismiss()
                                }
                            }
                        },
                    onNewTab = {
                        whileOpen {
                            haptics.tabSwitch()
                            if (picker.isPicking) {
                                pickNewTab(transition.newTabButton)
                                return@whileOpen
                            }
                            leftWith = tabs.copy(normalTabs = tabs.normalTabs.filter { it.id !in hidden })
                            newTab.beginFromSwitcher(transition.newTabButton)
                            callbacks.onNewTab(showingPrivate, hidden)
                            commitPendingClose()
                        }
                    },
                    onShowPrivate = { private ->
                        whileOpen {
                            if (private != showingPrivate) haptics.tabSwitch()
                            callbacks.onShowPrivate(private)
                        }
                    },
                    onCloseAll = ::closeAll,
                    onCloseSelected = ::closeSelected,
                    onPin = { ids, pin -> settle { callbacks.onPin(ids, pin) } },
                    onGroupSelected = { ids ->
                        whileOpen {
                            val any =
                                listed.groupsOf(showingPrivate).any { group ->
                                    set.any { it.groupId == group.id }
                                }
                            dialog = if (any) SwitcherDialog.PickGroup(ids) else SwitcherDialog.NewGroup(ids)
                        }
                    },
                    onBookmarkSelected = { ids ->
                        whileOpen {
                            callbacks.onBookmark(ids)
                            haptics.confirm()
                            selection.end()
                        }
                    },
                    onSplitSelected =
                        callbacks.onSplit?.let { split ->
                            { first, second ->
                                whileOpen {
                                    haptics.confirm()
                                    split(first, second)
                                    commitPendingClose()
                                    callbacks.onDismiss()
                                }
                            }
                        },
                    onToggleGroup = { id ->
                        whileOpen {
                            haptics.tabSwitch()
                            keptInSight = onScreen
                            callbacks.onToggleGroup(id)
                        }
                    },
                    onEditGroup = { id -> whileOpen { callbacks.onEditGroup(id) } },
                    onUndo = {
                        if (latestOpen && pendingClose.isNotEmpty()) {
                            pendingClose = emptyList()
                            haptics.confirm()
                        }
                    },
                    onDismiss = {
                        if (picker.isShown) {
                            picker.callOff()
                        } else {
                            commitPendingClose()
                            callbacks.onDismiss()
                        }
                    },
                ),
        )

        // A page may have closed its own tab since the dialog asked about it.
        fun List<String>.stillOpen() = filter { id -> set.any { it.id == id } }
        when (val asked = dialog) {
            is SwitcherDialog.Close -> {
                val pinned = set.filter { it.isPinned && it.id in asked.tabIds }.map { it.id }
                if (pinned.isEmpty()) {
                    ClosePrivateTabsDialog(
                        count = asked.tabIds.size,
                        onClose = { settle { close(asked.tabIds.stillOpen()) } },
                        onDismiss = { dialog = null },
                    )
                } else {
                    ClosePinnedTabsDialog(
                        count = asked.tabIds.stillOpen().size,
                        pinned = pinned.size,
                        isPrivate = showingPrivate,
                        onClose = { settle { close(asked.tabIds.stillOpen()) } },
                        onCloseOthers = { settle { close(asked.tabIds.stillOpen() - pinned.toSet()) } },
                        onDismiss = { dialog = null },
                    )
                }
            }

            is SwitcherDialog.PickGroup -> {
                TabGroupPicker(
                    groups =
                        listed.groupsOf(showingPrivate).mapNotNull { group ->
                            val count = set.count { it.groupId == group.id }
                            (group to count).takeIf { count > 0 }
                        },
                    canRemove = set.any { it.id in asked.tabIds && it.groupId != null },
                    onNew = { dialog = SwitcherDialog.NewGroup(asked.tabIds) },
                    onPick = { id -> settle { callbacks.onAddToGroup(asked.tabIds.stillOpen(), id) } },
                    onRemove = { settle { callbacks.onRemoveFromGroup(asked.tabIds.stillOpen()) } },
                    onDismiss = { dialog = null },
                )
            }

            is SwitcherDialog.NewGroup -> {
                TabGroupDialog(
                    group = null,
                    color = nextGroupColor(listed.groupsOf(showingPrivate)),
                    isPrivate = showingPrivate,
                    onSave = { name, color -> settle { callbacks.onGroup(asked.tabIds.stillOpen(), name, color) } },
                    onDismiss = { dialog = null },
                )
            }

            null -> {
                Unit
            }
        }
    }
}

/**
 * Waits for [tabId]'s card to be laid out and its picture loaded, but not for long. In split view for those of both
 * pages, which are laid out together if they are in sight at all.
 */
private suspend fun TabSwitcherTransition.awaitCard(tabId: String?) {
    val shown = onScreen + setOfNotNull(tabId)
    for (frame in 0 until LAYOUT_FRAMES) {
        withFrameNanos { }
        if (canFly(shown) && shown.all { it in pictures }) break
    }
}

/**
 * Waits for [tabId]'s card for a finger that has its page: longer, as the finger is still there after a slow
 * first frame, and growing the switcher from the pill instead would take the page out of its hold. Only a page
 * drawn from its picture needs that, and not for long.
 */
private suspend fun TabSwitcherTransition.awaitHeldCard(
    tabId: String?,
    showsPicture: Boolean,
) {
    val shown = onScreen + setOfNotNull(tabId)
    for (frame in 1..HELD_LAYOUT_FRAMES) {
        withFrameNanos { }
        val isReady = !showsPicture || frame >= LAYOUT_FRAMES || shown.all { it in pictures }
        if (isReady && canFly(shown)) break
    }
}

/**
 * Has [transition] go on from where the finger lets go of [pull], each page drifting back onto its way at
 * the speed it had: to its card or the whole screen, or if it [lands] to its half or its window's place, where it
 * [is][isThere] by itself if no tab is to be chosen first. Returns how fast the switcher itself
 * goes, toward or away from its [target].
 */
private suspend fun CoroutineScope.takeOver(
    transition: TabSwitcherTransition,
    pull: SwitcherPull,
    target: Float,
    motion: FetchMotion,
    lands: Boolean = false,
    isThere: Boolean = false,
): Float {
    val from = transition.letGo(pull, lands, isThere)
    transition.progress.snapTo(from.fraction)
    for (dropped in from.pages) {
        val drift = dropped.page.drift
        drift.snapTo(dropped.offset)
        // The faster of the two would throw the page far off its way.
        val speed = dropped.velocity.getDistance()
        val drifts = if (speed > MAX_DRIFT_SPEED) dropped.velocity * (MAX_DRIFT_SPEED / speed) else dropped.velocity
        launch { drift.animateTo(Rect.Zero, motion.pane(), with(drifts) { Rect(x, y, x, y) }) }
    }
    // Any faster, and even a critically damped spring swings past its end.
    val fastest = sqrt(motion.pane.stiffness) * abs(target - from.fraction)
    return from.velocity.coerceIn(-fastest, fastest)
}

/** Waits until every page is back on its way. */
private suspend fun TabSwitcherTransition.awaitDrift() {
    snapshotFlow { heroes.any { it.drift.isRunning } }.first { !it }
}

/** Another finger on the switcher lets go of what the first one holds, and does nothing else. */
private fun Modifier.callsOff(pull: SwitcherPull): Modifier =
    pointerInput(pull) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                pull.callOff()
            }
        }
    }

/** What the switcher asks before it does something with the chosen tabs. */
private sealed interface SwitcherDialog {
    data class Close(
        val tabIds: List<String>,
    ) : SwitcherDialog

    data class PickGroup(
        val tabIds: List<String>,
    ) : SwitcherDialog

    data class NewGroup(
        val tabIds: List<String>,
    ) : SwitcherDialog
}

/** The thumbnail store's pictures for the switcher. */
fun TabThumbnailStore.asTabPictures(): TabPictures =
    object : TabPictures {
        override val changes: StateFlow<Long> get() = this@asTabPictures.changes

        override fun has(tabId: String): Boolean = this@asTabPictures.has(tabId)

        override fun cached(tabId: String): ImageBitmap? = this@asTabPictures.cached(tabId)?.asImageBitmap()

        override suspend fun load(tabId: String): ImageBitmap? = this@asTabPictures.load(tabId)?.asImageBitmap()
    }

/**
 * At most this many frames for the grid to lay its cards out, and the hero's picture to load,
 * before the switcher comes in. The first is usually enough; when nothing of the card shows
 * the switcher comes in from the pill, and a tab with no picture yet shows its stand-in.
 */
private const val LAYOUT_FRAMES = 2

/** The same under a finger, where only a card that never comes into view takes them all. */
private const val HELD_LAYOUT_FRAMES = 8

/** The fastest the page drifts back onto its way, in pixels a second. */
private const val MAX_DRIFT_SPEED = 4_000f

/** How much of the way back to the page a Back gesture takes the switcher before it goes through. */
private const val BACK_SHARE = 0.4f

/** How long closed regular tabs can be brought back. */
internal const val UNDO_TIMEOUT_MS = 4_000L
