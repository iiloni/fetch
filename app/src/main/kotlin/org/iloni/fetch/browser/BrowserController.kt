package org.iloni.fetch.browser

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.data.tabs.SavedTabRepository
import org.iloni.fetch.core.engine.AddressResolver
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.RenderBackend
import org.iloni.fetch.tier.LayoutTier
import org.iloni.fetch.tier.TierOverride
import java.util.UUID

/** Milestone 1 knobs for comparing rendering and layouts live on a device. Not persisted. */
data class DebugOptions(
    val renderBackend: RenderBackend = RenderBackend.Default,
    val tierOverride: TierOverride = TierOverride.Auto,
)

/**
 * The browser's state above any activity (ADR 0003): the tabs, their engine sessions and what
 * the chrome asked of them. `AppContainer` holds the one instance, so recreating the activity,
 * folding or resizing the window never reopens or reloads a page.
 *
 * Sessions open lazily: a tab gets one when it first loads or, for a restored tab, when it is
 * first shown, so restoring a long strip starts no engine work for tabs in the background. A
 * new tab's session (and with it the engine) opens on the address bar's first use.
 *
 * Regular tabs are saved to [savedTabs] as they change (order, the active tab, each one's
 * engine state) and restored at launch; their visits go to [history]. Private tabs touch
 * neither, and their pictures stay in memory: nothing of a private tab reaches the disk.
 *
 * Methods must be called on the main thread; [scope] runs on it too.
 */
class BrowserController(
    private val engine: BrowserEngine,
    private val savedTabs: SavedTabRepository,
    private val history: HistoryRepository,
    private val thumbnails: TabThumbnailStore,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newTabId: () -> String = { UUID.randomUUID().toString() },
    private val onError: (String, Throwable) -> Unit = ::logBrowserError,
) {
    private val mutableTabs = MutableStateFlow(BrowserTabsState())
    val tabs: StateFlow<BrowserTabsState> = mutableTabs.asStateFlow()

    private val mutableSession = MutableStateFlow<EngineSession?>(null)

    /** The active tab's session; null while the active tab is a new tab that has loaded nothing. */
    val session: StateFlow<EngineSession?> = mutableSession.asStateFlow()

    private val mutablePendingAppLink = MutableStateFlow<AppLinkRequest?>(null)

    /** A link the active tab wants opened in another app, until [finishAppLink]. */
    val pendingAppLink: StateFlow<AppLinkRequest?> = mutablePendingAppLink.asStateFlow()

    private val mutableDebug = MutableStateFlow(DebugOptions())
    val debug: StateFlow<DebugOptions> = mutableDebug.asStateFlow()

    /** The tabs' pictures, for the tab switcher to show. */
    val tabThumbnails: TabThumbnailStore get() = thumbnails

    /** Open sessions by tab id, each with the job that follows it. */
    private val live = mutableMapOf<String, LiveTab>()

    /** Saved engine state of restored tabs whose session has not opened yet. */
    private val pendingStates = mutableMapOf<String, String>()

    /** The menu's desktop or mobile choice per tab, which wins over the tier. */
    private val desktopOverrides = mutableMapOf<String, Boolean>()
    private var tierWantsDesktop = false

    /** The address each regular tab last recorded a visit to, for titles that arrive later. */
    private val visits = mutableMapOf<String, Visit>()

    // Saving: the strip's shape (order, membership, active tab) rewrites every saved tab; a
    // change inside one tab rewrites only that one.
    private val persistRequests = Channel<Unit>(Channel.CONFLATED)
    private val persistLock = Mutex()
    private var stripChanged = false
    private val changedTabs = mutableSetOf<String>()

    /**
     * The saved tabs could not be read at launch. They are still on disk, so this run only
     * adds and updates tabs and keeps every saved picture, rather than replacing what it
     * never saw.
     */
    private var savedTabsUnread = false

    /** History writes, in order, off the caller's path. */
    private val historyWrites = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (request in persistRequests) {
                delay(PERSIST_DELAY_MS)
                persist()
            }
        }
        scope.launch {
            for (write in historyWrites) {
                try {
                    write()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError("Could not record history", e)
                }
            }
        }
        scope.launch { restore() }
    }

    // Tabs

    /**
     * Opens a tab, in private mode or not, after its opener ([parentId]) or at the end, and
     * shows it if [select]. A shown tab with a [url] loads it at once; one left in the
     * background loads it when first shown, like a restored tab, so no unseen page runs.
     * Without a url it is a new tab page whose session waits for the address bar.
     */
    fun openTab(
        url: String? = null,
        isPrivate: Boolean = mutableTabs.value.isPrivate,
        parentId: String? = null,
        openedByApp: Boolean = false,
        select: Boolean = true,
    ): String {
        val tab = TabModel(newTabId(), isPrivate, url = url.orEmpty(), parentId = parentId, openedByApp = openedByApp)
        if (select) captureThumbnail(mutableTabs.value.activeTabId)
        mutableTabs.update { state ->
            val list = state.tabsOf(isPrivate)
            val position = parentId?.let { list.positionAfterChildrenOf(it) } ?: list.size
            val added = state.withTabs(isPrivate, list.toMutableList().apply { add(position, tab) })
            if (select) added.showing(tab) else added
        }
        if (select) syncActiveSession()
        if (!isPrivate) stripChanged()
        return tab.id
    }

    /**
     * A link another app sent (`ACTION_VIEW`): a new regular tab, shown even if a private one
     * was. Only web addresses are opened. Returns the tab's id, or null if refused.
     */
    fun openFromApp(url: String): String? {
        if (LinkKind.of(url) != LinkKind.Web) return null
        return openTab(url, isPrivate = false, openedByApp = true)
    }

    fun selectTab(id: String) {
        val state = mutableTabs.value
        val tab = state.find(id) ?: return
        if (id == state.activeTabId) return
        captureThumbnail(state.activeTabId)
        mutableTabs.update { it.showing(tab) }
        syncActiveSession()
        if (!tab.isPrivate) stripChanged()
    }

    /**
     * Shows the tab [delta] places away in the strip, such as the next (1) or previous (-1),
     * without wrapping. False when there is none.
     */
    fun selectAdjacentTab(delta: Int): Boolean {
        val state = mutableTabs.value
        val index = state.tabs.indexOfFirst { it.id == state.activeTabId }
        if (index < 0 || delta == 0) return false
        val target = state.tabs.getOrNull(index + delta) ?: return false
        selectTab(target.id)
        return true
    }

    /**
     * Closes a tab and its session. If it was showing, [selectInstead] or its neighbor takes
     * its place, or a new tab page if it was the last regular tab. Closing the last private
     * tab ends private browsing: Gecko discards the private context with its last session,
     * and the private pictures go with it.
     */
    fun closeTab(
        id: String,
        selectInstead: String? = null,
    ) {
        val tab = mutableTabs.value.find(id) ?: return
        release(tab)
        mutableTabs.update { it.without(tab, selectInstead) }
        keepATab()
        syncActiveSession()
        if (!tab.isPrivate) stripChanged()
    }

    /** Closes every private tab and returns to regular browsing. */
    fun closeAllPrivateTabs() {
        val privateTabs = mutableTabs.value.privateTabs
        if (privateTabs.isEmpty()) return
        privateTabs.forEach(::release)
        thumbnails.clearPrivate(privateTabs.map { it.id })
        mutableTabs.update { it.copy(privateTabs = emptyList(), activePrivateTabId = null, mode = BrowsingMode.Normal) }
        keepATab()
        syncActiveSession()
    }

    /** Shows the private set (opening a first private tab) or the regular one. */
    fun switchPrivateMode(isPrivate: Boolean) {
        val state = mutableTabs.value
        if (state.isPrivate == isPrivate) return
        val target = state.tabsOf(isPrivate)
        if (target.isEmpty()) {
            openTab(isPrivate = isPrivate)
            return
        }
        captureThumbnail(state.activeTabId)
        val active = (if (isPrivate) state.activePrivateTabId else state.activeNormalTabId) ?: target.last().id
        mutableTabs.update { it.showing(target.first { tab -> tab.id == active }) }
        syncActiveSession()
    }

    /**
     * The active tab's session, opened (and the engine started) if it was not yet. With no
     * tab at all (before saved tabs are back), a new one is opened for it.
     */
    fun openSession(): EngineSession {
        val tab = mutableTabs.value.activeTab ?: mutableTabs.value.find(openTab())!!
        return openSessionFor(tab).also { if (tab.id == mutableTabs.value.activeTabId) mutableSession.value = it }
    }

    // Navigation in the active tab

    /**
     * Loads what was typed: an address, or a search on [searchTemplate] (the search engine
     * setting's, with `%s` for the query). False when there was nothing to load.
     */
    fun submit(
        input: String,
        searchTemplate: String,
    ): Boolean {
        val url = AddressResolver.resolve(input, searchTemplate) ?: return false
        openSession().loadUrl(url)
        return true
    }

    fun reload() {
        mutableSession.value?.reload()
    }

    fun stop() {
        mutableSession.value?.stop()
    }

    /** Goes back in the page's history. False when there is nothing to go back to. */
    fun goBack(): Boolean {
        val session = mutableSession.value ?: return false
        if (!session.state.value.canGoBack) return false
        session.goBack()
        return true
    }

    fun goForward() {
        mutableSession.value?.goForward()
    }

    /**
     * Back from the active tab's first page (spec: Gestures): closes it and shows the tab
     * that opened it, or closes it for the app that sent it, which the caller then returns to.
     */
    fun backFromFirstPage(): TabBack? {
        val state = mutableTabs.value
        val tab = state.activeTab ?: return null
        val back = state.backFromFirstPage ?: return null
        closeTab(tab.id, selectInstead = tab.parentId.takeIf { back == TabBack.ReturnToOpener })
        return back
    }

    // Links for other apps

    /**
     * The screen started [request]'s app ([opened]) or did not: no app took it, or the user
     * stayed in the private tab. Then a web link, or an `intent:` link's fallback, loads in
     * the tab instead.
     */
    fun finishAppLink(
        request: AppLinkRequest,
        opened: Boolean,
    ) {
        if (mutablePendingAppLink.value == request) mutablePendingAppLink.value = null
        if (opened) return
        val fallback = request.link.fallbackUrl?.takeIf { LinkKind.of(it) == LinkKind.Web } ?: return
        live[request.tabId]?.session?.loadUrl(fallback)
    }

    // Layout and the app's lifecycle

    /**
     * The window moved to [tier]. Expanded asks for desktop sites and Compact for mobile ones,
     * from each tab's next navigation, so a fold never reloads a page (ADR 0003).
     */
    fun onTierChanged(tier: LayoutTier) {
        tierWantsDesktop = tier == LayoutTier.Expanded
        live.forEach { (id, tab) -> if (id !in desktopOverrides) tab.session.setDesktopMode(tierWantsDesktop) }
    }

    /** The menu's "Desktop site": switches the active tab's mode and reloads its page in it. */
    fun toggleDesktopMode() {
        val id = mutableTabs.value.activeTabId ?: return
        val session = live[id]?.session ?: return
        val desktop = !session.state.value.desktopMode
        desktopOverrides[id] = desktop
        session.setDesktopMode(desktop, reload = true)
    }

    /**
     * The app left the screen, where Android may end its process: saves the tabs now rather
     * than after the usual delay, then once more if a fresh picture of the page came in.
     */
    fun onBackground() {
        scope.launch {
            persist()
            val id = mutableTabs.value.activeTabId ?: return@launch
            if (captureThumbnailNow(id)) persist()
        }
    }

    fun setRenderBackend(backend: RenderBackend) {
        mutableDebug.update { it.copy(renderBackend = backend) }
    }

    fun setTierOverride(override: TierOverride) {
        mutableDebug.update { it.copy(tierOverride = override) }
    }

    // Sessions

    private class LiveTab(
        val session: EngineSession,
        val job: Job,
    )

    private class Visit(
        val url: String,
        var title: String,
    )

    /** Opens [tab]'s session if needed: restored from its saved state, or loading its address. */
    private fun openSessionFor(tab: TabModel): EngineSession {
        live[tab.id]?.let { return it.session }
        val session =
            engine.createSession(
                isPrivate = tab.isPrivate,
                desktopMode = desktopOverrides[tab.id] ?: tierWantsDesktop,
            )
        val job =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                follow(tab.id, tab.isPrivate || session.isPrivate, session)
            }
        live[tab.id] = LiveTab(session, job)
        val saved = pendingStates.remove(tab.id)
        val restored = saved != null && session.restoreState(saved)
        if (!restored && !tab.isBlank) session.loadUrl(tab.url)
        return session
    }

    /** Mirrors a session into its tab, and routes what its pages report. */
    private fun CoroutineScope.follow(
        tabId: String,
        isPrivate: Boolean,
        session: EngineSession,
    ) {
        // Every collector subscribes before the session's first load can report anything.
        launch(start = CoroutineStart.UNDISPATCHED) {
            session.state.collect { page -> onPageState(tabId, isPrivate, page) }
        }
        launch(start = CoroutineStart.UNDISPATCHED) {
            session.events.collect { event -> onEvent(tabId, isPrivate, event) }
        }
        if (!isPrivate) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                session.savedStateVersion.drop(1).collect { tabChanged(tabId) }
            }
        }
        // A picture of each page once it has loaded and painted, while it is on screen.
        launch(start = CoroutineStart.UNDISPATCHED) {
            session.state
                .map { it.isLoading to it.url }
                .distinctUntilChanged()
                .collectLatest { (loading, _) ->
                    if (loading || tabId != mutableTabs.value.activeTabId) return@collectLatest
                    delay(THUMBNAIL_SETTLE_MS)
                    captureThumbnailNow(tabId)
                }
        }
    }

    private fun onPageState(
        tabId: String,
        isPrivate: Boolean,
        page: EngineSessionState,
    ) {
        // A session reports nothing until its first page; the tab keeps what it knew.
        if (page.url.isEmpty()) return
        val before = mutableTabs.value.find(tabId) ?: return
        if (before.url != page.url || before.title != page.title) {
            mutableTabs.update { state -> state.updating(tabId) { it.copy(url = page.url, title = page.title) } }
            if (!isPrivate) tabChanged(tabId)
        }
        if (isPrivate) return
        val visit = visits[tabId]
        if (visit != null && visit.url == page.url && page.title.isNotBlank() && page.title != visit.title) {
            visit.title = page.title
            val (url, title) = page.url to page.title
            historyWrites.trySend { history.updateTitle(url, title) }
        }
    }

    private fun onEvent(
        tabId: String,
        isPrivate: Boolean,
        event: EngineEvent,
    ) {
        val active = tabId == mutableTabs.value.activeTabId
        when (event) {
            is EngineEvent.OpenInNewTab -> {
                if (mutableTabs.value.find(tabId) != null) {
                    openTab(event.url, isPrivate = isPrivate, parentId = tabId, select = active)
                }
            }

            // Only the tab on screen may send the user to another app.
            is EngineEvent.ExternalAppLink -> {
                if (active) mutablePendingAppLink.value = AppLinkRequest(tabId, isPrivate, event.link)
            }

            is EngineEvent.PageVisited -> {
                if (!isPrivate) recordVisit(tabId, event.url)
            }

            EngineEvent.ShowToolbarRequested -> {
                Unit
            }
        }
    }

    private fun recordVisit(
        tabId: String,
        url: String,
    ) {
        if (LinkKind.of(url) != LinkKind.Web) return
        val title =
            live[tabId]
                ?.session
                ?.state
                ?.value
                ?.takeIf { it.url == url }
                ?.title
                .orEmpty()
        visits[tabId] = Visit(url, title)
        val visitedAt = clock()
        historyWrites.trySend { history.recordVisit(url, title, visitedAt) }
    }

    /** Publishes the active tab's session, opening it if the tab has a page to show. */
    private fun syncActiveSession() {
        val tab = mutableTabs.value.activeTab
        mutableSession.value =
            when {
                tab == null -> null
                live[tab.id] != null -> live.getValue(tab.id).session
                !tab.isBlank || tab.id in pendingStates -> openSessionFor(tab)
                else -> null
            }
    }

    /** Closes [tab]'s session and forgets everything kept for it. */
    private fun release(tab: TabModel) {
        live.remove(tab.id)?.let {
            it.job.cancel()
            it.session.close()
        }
        pendingStates.remove(tab.id)
        desktopOverrides.remove(tab.id)
        visits.remove(tab.id)
        changedTabs.remove(tab.id)
        mutablePendingAppLink.update { pending -> pending?.takeUnless { it.tabId == tab.id } }
        if (tab.isPrivate) {
            thumbnails.clearPrivate(listOf(tab.id))
        } else {
            scope.launch { thumbnails.remove(tab.id) }
        }
    }

    /** After saved tabs are back, the set on screen always has a tab: a new tab page if empty. */
    private fun keepATab() {
        val state = mutableTabs.value
        if (!state.isRestored) return
        if (state.isPrivate && state.privateTabs.isEmpty()) {
            mutableTabs.update { it.copy(mode = BrowsingMode.Normal, activePrivateTabId = null) }
        }
        if (mutableTabs.value.normalTabs.isEmpty() && !mutableTabs.value.isPrivate) {
            val blank = TabModel(newTabId(), isPrivate = false)
            mutableTabs.update { it.copy(normalTabs = listOf(blank), activeNormalTabId = blank.id) }
            stripChanged()
        }
    }

    // Restoring and saving

    private suspend fun restore() {
        val saved =
            try {
                savedTabs.restore()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError("Could not restore tabs", e)
                savedTabsUnread = true
                emptyList()
            }
        saved.forEach { tab -> tab.sessionStateJson?.let { pendingStates[tab.id] = it } }
        val savedActive = (saved.firstOrNull { it.isActive } ?: saved.lastOrNull())?.id
        val openedMeanwhile = mutableTabs.value.normalTabs.isNotEmpty()
        mutableTabs.update { state ->
            // Tabs opened while the saved ones were read (a link from another app, typing at
            // once) stay, after them, and keep the screen.
            val opened = state.normalTabs.map { it.id }.toSet()
            val restored =
                saved
                    .filter { it.id !in opened }
                    .map { TabModel(id = it.id, isPrivate = false, url = it.url, title = it.title) }
            state.copy(
                normalTabs = restored + state.normalTabs,
                activeNormalTabId = state.activeNormalTabId ?: savedActive,
                isRestored = true,
            )
        }
        keepATab()
        syncActiveSession()
        if (openedMeanwhile) stripChanged()
        if (savedTabsUnread) return
        thumbnails.retainOnly(
            mutableTabs.value.normalTabs
                .map { it.id }
                .toSet(),
        )
    }

    private fun stripChanged() {
        stripChanged = true
        persistRequests.trySend(Unit)
    }

    private fun tabChanged(tabId: String) {
        changedTabs += tabId
        persistRequests.trySend(Unit)
    }

    /** Writes what changed in the regular tabs since the last save. Never a private tab. */
    private suspend fun persist() {
        val state = mutableTabs.value
        if (!state.isRestored) return
        val wholeStrip = stripChanged
        val changed = changedTabs.toSet()
        stripChanged = false
        changedTabs.clear()
        if (!wholeStrip && changed.isEmpty()) return
        val now = clock()
        val all =
            state.normalTabs.mapIndexed {
                index,
                tab,
                ->
                tab.toSaved(index, tab.id == state.activeNormalTabId, now)
            }
        persistLock.withLock {
            withContext(NonCancellable) {
                try {
                    when {
                        wholeStrip && !savedTabsUnread -> savedTabs.replaceAll(all)
                        wholeStrip -> all.forEach { savedTabs.save(it) }
                        else -> all.filter { it.id in changed }.forEach { savedTabs.save(it) }
                    }
                } catch (e: Exception) {
                    onError("Could not save tabs", e)
                    // Try the whole strip again with the next change.
                    stripChanged = true
                }
            }
        }
    }

    private fun TabModel.toSaved(
        position: Int,
        isActive: Boolean,
        now: Long,
    ): SavedTab {
        check(!isPrivate) { "A private tab is never saved" }
        return SavedTab(
            id = id,
            url = url,
            title = title,
            position = position,
            isActive = isActive,
            sessionStateJson = live[id]?.session?.saveState() ?: pendingStates[id],
            thumbnailPath = thumbnails.savedPath(id),
            updatedAtEpochMs = now,
        )
    }

    // Thumbnails

    /** Takes a picture of [tabId]'s page, starting at once so it is still on screen. */
    private fun captureThumbnail(tabId: String?) {
        if (tabId == null || live[tabId] == null) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) { captureThumbnailNow(tabId) }
    }

    /** True if a new picture was kept. */
    private suspend fun captureThumbnailNow(tabId: String): Boolean {
        val session = live[tabId]?.session ?: return false
        if (session.state.value.isBlank) return false
        val picture = withTimeoutOrNull(THUMBNAIL_TIMEOUT_MS) { session.captureThumbnail() } ?: return false
        // A tab closed while its picture was taken keeps nothing, private ones above all.
        val tab = mutableTabs.value.find(tabId)
        if (tab == null || live[tabId]?.session !== session) return false
        thumbnails.save(tabId, tab.isPrivate, picture)
        if (mutableTabs.value.find(tabId) == null) {
            thumbnails.remove(tabId)
            return false
        }
        if (!tab.isPrivate) tabChanged(tabId)
        return true
    }

    private companion object {
        /** How long changes gather before they are saved. */
        const val PERSIST_DELAY_MS = 1_000L

        /** How long after a page stops loading its picture is taken, so it has painted. */
        const val THUMBNAIL_SETTLE_MS = 600L
        const val THUMBNAIL_TIMEOUT_MS = 2_000L
    }
}

// State transitions, pure.

private fun BrowserTabsState.tabsOf(isPrivate: Boolean): List<TabModel> = if (isPrivate) privateTabs else normalTabs

private fun BrowserTabsState.withTabs(
    isPrivate: Boolean,
    tabs: List<TabModel>,
): BrowserTabsState = if (isPrivate) copy(privateTabs = tabs) else copy(normalTabs = tabs)

/** Shows [tab], switching to its set. */
private fun BrowserTabsState.showing(tab: TabModel): BrowserTabsState =
    if (tab.isPrivate) {
        copy(mode = BrowsingMode.Private, activePrivateTabId = tab.id)
    } else {
        copy(mode = BrowsingMode.Normal, activeNormalTabId = tab.id)
    }

private fun BrowserTabsState.updating(
    id: String,
    transform: (TabModel) -> TabModel,
): BrowserTabsState =
    copy(
        normalTabs = normalTabs.map { if (it.id == id) transform(it) else it },
        privateTabs = privateTabs.map { if (it.id == id) transform(it) else it },
    )

/** Where a tab opened from [parentId] goes: after it and the tabs it already opened. */
private fun List<TabModel>.positionAfterChildrenOf(parentId: String): Int? {
    val parent = indexOfFirst { it.id == parentId }
    if (parent < 0) return null
    var position = parent + 1
    while (position < size && this[position].parentId == parentId) position++
    return position
}

/**
 * The state without [tab]. If it was its set's active tab, [preferred] (when still open) or
 * the tab now in its place, else the one before, becomes active. Tabs it opened forget it.
 * Without private tabs left, private browsing ends.
 */
internal fun BrowserTabsState.without(
    tab: TabModel,
    preferred: String? = null,
): BrowserTabsState {
    val list = tabsOf(tab.isPrivate)
    val index = list.indexOfFirst { it.id == tab.id }
    if (index < 0) return this
    val remaining =
        list.filterNot { it.id == tab.id }.map {
            if (it.parentId ==
                tab.id
            ) {
                it.copy(parentId = null)
            } else {
                it
            }
        }
    val active = if (tab.isPrivate) activePrivateTabId else activeNormalTabId
    val nextActive =
        if (active != tab.id) {
            active
        } else {
            preferred?.takeIf { id -> remaining.any { it.id == id } }
                ?: remaining.getOrNull(index)?.id
                ?: remaining.getOrNull(index - 1)?.id
        }
    return if (tab.isPrivate) {
        copy(
            privateTabs = remaining,
            activePrivateTabId = nextActive,
            mode = if (remaining.isEmpty()) BrowsingMode.Normal else mode,
        )
    } else {
        copy(normalTabs = remaining, activeNormalTabId = nextActive)
    }
}

internal fun logBrowserError(
    message: String,
    error: Throwable,
) {
    Log.w("FetchBrowser", message, error)
}
