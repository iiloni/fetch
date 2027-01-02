package org.iloni.fetch.browser

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.geometry.Rect
import androidx.core.graphics.scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.sites.SiteOverride
import org.iloni.fetch.core.data.sites.SiteOverrideRepository
import org.iloni.fetch.core.data.sites.siteOrigin
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.data.tabs.SavedTabGroup
import org.iloni.fetch.core.data.tabs.SavedTabRepository
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.iloni.fetch.core.engine.AddressResolver
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.DesktopModePolicy
import org.iloni.fetch.core.engine.DevConsoleBridge
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.EngineEvent
import org.iloni.fetch.core.engine.EngineHistoryPage
import org.iloni.fetch.core.engine.EngineNavigation
import org.iloni.fetch.core.engine.EngineSession
import org.iloni.fetch.core.engine.EngineSessionSnapshot
import org.iloni.fetch.core.engine.EngineSessionState
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.core.engine.LinkTap
import org.iloni.fetch.core.engine.PagePlace
import org.iloni.fetch.core.engine.PageTranslator
import org.iloni.fetch.core.engine.extensions.ExtensionManager
import org.iloni.fetch.tier.LayoutTier
import java.lang.ref.WeakReference
import java.util.UUID

/**
 * Whether the active tab's site asks for desktop or mobile pages, for the menu and Settings.
 * [effectiveDesktopMode] is what its next navigation will request: the site's override when
 * [isOverridden], otherwise the tier's choice. The page on screen may still be in the other
 * layout after a fold, until it navigates (ADR 0003).
 */
data class DesktopSiteState(
    /** The active page's [siteOrigin], or null for a new tab or a page without a host. */
    val origin: String? = null,
    val effectiveDesktopMode: Boolean = false,
    val isOverridden: Boolean = false,
)

/**
 * The browser's state above any activity (ADR 0003): the tabs, their engine sessions and what
 * the chrome asked of them. `AppContainer` holds the one instance, so recreating the activity,
 * folding or resizing the window never reopens or reloads a page.
 *
 * Sessions open lazily: a tab gets one when it first loads or, for a restored tab, when it is
 * first shown, so restoring a long strip starts no engine work for tabs in the background. A
 * new tab's session (and with it the engine) opens on the address bar's first use. When Android
 * wants memory back ([onTrimMemory]), tabs in the background close theirs and keep its state, to
 * open again the same way.
 *
 * Regular tabs are saved to [savedTabs] as they change (order, the active tab, their groups, each one's
 * engine state) and restored at launch; their visits go to [history]. Private tabs touch
 * neither, and their groups, their pictures, their sites' [favicons] and the state of a suspended one stay in
 * memory: nothing of a private tab reaches the disk.
 *
 * Each tab requests desktop pages in the Expanded tier and mobile ones in Compact, unless its
 * site has an override from the menu: regular tabs keep theirs in [siteOverrides], private
 * tabs in memory until private browsing ends (they still read the regular ones). Darkened pages
 * ([DarkSites]) keep to the same.
 *
 * A regular tab the user closes stays at hand while the process lives, to come back as it was ([reopenTab]).
 *
 * Methods must be called on the main thread; [scope] runs on it too.
 */
class BrowserController(
    private val engine: BrowserEngine,
    private val savedTabs: SavedTabRepository,
    private val history: HistoryRepository,
    private val siteOverrides: SiteOverrideRepository,
    private val thumbnails: TabThumbnailStore,
    /** Sites' icons, kept as pages report them. */
    val favicons: FaviconStore,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newTabId: () -> String = { UUID.randomUUID().toString() },
    private val onError: (String, Throwable) -> Unit = ::logBrowserError,
    /**
     * A tab's page asked to download a file, now the callee's to close; private tabs' requests say so. The callee
     * tells once the download has started, or will not.
     */
    private val onDownload: (DownloadRequest, onSettled: () -> Unit) -> Unit = { request, _ -> request.close() },
    /** The Dark web pages setting; the engine is given it elsewhere (`bindDarkPages`). */
    darkPages: Flow<Boolean> = flowOf(false),
    /** Whether Fetch draws dark; while it does not, darkened pages are paused, there as here. */
    isAppDark: StateFlow<Boolean> = MutableStateFlow(true),
    uptime: () -> Long = SystemClock::elapsedRealtime,
) {
    private val mutableTabs = MutableStateFlow(BrowserTabsState())
    val tabs: StateFlow<BrowserTabsState> = mutableTabs.asStateFlow()

    private val mutableSession = MutableStateFlow<EngineSession?>(null)

    /**
     * The active tab's session, of the page touched last; null while the active tab is a new tab that has loaded
     * nothing. It is also one of the three below.
     */
    val session: StateFlow<EngineSession?> = mutableSession.asStateFlow()

    private val mutableStageSession = MutableStateFlow<EngineSession?>(null)

    /** The session of the stage's tab, which has the focus unless a floating tab does; null for a new tab. */
    val stageSession: StateFlow<EngineSession?> = mutableStageSession.asStateFlow()

    private val mutablePairedSession = MutableStateFlow<EngineSession?>(null)

    /** The session of the other pane than the stage's tab in split view; null without one, or for a new tab there. */
    val pairedSession: StateFlow<EngineSession?> = mutablePairedSession.asStateFlow()

    private val mutableFloatingSession = MutableStateFlow<EngineSession?>(null)

    /** The session of the floating tab while its window is out; null without one. */
    val floatingSession: StateFlow<EngineSession?> = mutableFloatingSession.asStateFlow()

    private val links =
        LinkPeeks(
            engine = engine,
            scope = scope,
            desktopMode = { isPrivate, url -> desktopModeFor(isPrivate, siteOrigin(url)) },
            desktopModePolicy = { isPrivate ->
                val pages = SiteModeNavigation()
                DesktopModePolicy { navigation ->
                    val choice = desktopChoices.of(siteOrigin(navigation.url), isPrivate)
                    pages.decide(navigation, choice, tierWantsDesktop.value)
                }
            },
            onDownload = ::requestDownload,
            onWindow = ::openWindowOfPeek,
        )

    /** A link or an image the user holds in the active tab, waiting for the screen to offer what to do with it. */
    val linkMenu: StateFlow<LinkMenuRequest?> get() = links.menu

    /** The link being previewed over the page, if any. */
    val peek: StateFlow<LinkPeek?> get() = links.peek

    /** The preview put aside for later in the browsing mode on screen, if any ([parkPeek]). */
    val parkedPeek: StateFlow<LinkPeek?> get() = links.parked

    private val mutablePendingAppLink = MutableStateFlow<AppLinkRequest?>(null)

    /** A link the active tab wants opened in another app, until [finishAppLink]. */
    val pendingAppLink: StateFlow<AppLinkRequest?> = mutablePendingAppLink.asStateFlow()

    private val mutableAppArrivals = Channel<Unit>(Channel.CONFLATED)

    /** A link from another app ([openFromApp]) or an icon on the home screen ([showPage]) has its tab showing, which is to be seen. Kept until a screen takes it. */
    val appArrivals: Flow<Unit> = mutableAppArrivals.receiveAsFlow()

    private val calls = WindowCalls(uptime)

    private val mutableWindowCalls = MutableSharedFlow<WindowCall>(extraBufferCapacity = 1)

    /**
     * The page on screen wants a window it opened back in front. A screen that shows the page and nothing over it
     * answers with [showCalledWindow]; otherwise the call is lost, as it is without a screen.
     */
    val windowCalls: SharedFlow<WindowCall> = mutableWindowCalls.asSharedFlow()

    private val mutableGoogleFailures = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Google could not be reached to translate the page on screen, which is coming back. */
    val googleFailures: SharedFlow<Unit> = mutableGoogleFailures.asSharedFlow()

    /** The tabs' pictures, for the tab switcher to show. */
    val tabThumbnails: TabThumbnailStore get() = thumbnails

    /** The engine's add-ons (uBlock Origin), for the ad blocker banner over the page. */
    val extensions: ExtensionManager get() = engine.extensions

    /** What translates pages, for the sheet that asks for it. */
    val translator: PageTranslator get() = engine.translator

    /** Which sites' pages a translation was offered for already. */
    internal val translationOffers = TranslationOffers()

    /** What pages log, for the dev console. */
    val devConsole: DevConsoleBridge get() = engine.devConsole

    /** Open sessions by tab id, each with the job that follows it. */
    private val live = mutableMapOf<String, LiveTab>()

    /** What the engine says now of the page in the tab with [id], or null while the tab has no open session. */
    fun pageOf(id: String): EngineSessionState? = live[id]?.session?.state?.value

    /** The tab whose page [session] is, or null for none (a link preview's). */
    fun tabOf(session: EngineSession): String? = live.entries.firstOrNull { it.value.session === session }?.key

    /** Saved engine state of regular tabs, restored or suspended, whose session is not open. */
    private val pendingStates = mutableMapOf<String, String>()

    /** The same for suspended private tabs, in the engine's own form, which has no way to disk. */
    private val privateSnapshots = mutableMapOf<String, PrivateSnapshot>()

    /** The regular tabs the user closed last, which can still come back, the latest at the end. See [closeTab]. */
    private val closedTabs = mutableListOf<ClosedTab>()

    private val mutableReopenable = MutableStateFlow<TabModel?>(null)

    /** The tab [reopenTab] would bring back: the last one the user closed. Never a private tab. */
    val reopenable: StateFlow<TabModel?> = mutableReopenable.asStateFlow()

    private val mutableReopenOffer = MutableStateFlow<TabModel?>(null)

    /**
     * The same tab while it is offered over the page, as one just closed with [closeTab] is until
     * [endReopenOffer]. The screen decides for how long.
     */
    val reopenOffer: StateFlow<TabModel?> = mutableReopenOffer.asStateFlow()

    /** Tabs in the order they were last shown, the latest at the end. */
    private val shownOrder = LinkedHashSet<String>()

    /** What [showPage] is to show once the saved tabs are back. */
    private var awaitedPage: String? = null

    /** Site override writes, in order, off the caller's path. Never for a private tab. */
    private val overrideWrites = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    // Desktop or mobile pages: the tier's choice, and the sites that override it. Stored
    // overrides are read once into memory and followed, so a navigation never waits on Room.
    private val tierWantsDesktop = MutableStateFlow(false)
    private val storedOverridesRead = CompletableDeferred<Unit>()
    private val desktopChoices =
        siteChoices("desktop", siteOverrides::setDesktopMode, onTakenBack = { applySiteModes() })

    /** The active tab's desktop or mobile choice, and whether its site overrides the tier. */
    val desktopSite: StateFlow<DesktopSiteState> =
        combine(mutableTabs, tierWantsDesktop, desktopChoices.sites) { state, _, _ ->
            val tab = state.activeTab
            val origin = tab?.url?.let(::siteOrigin)
            val isPrivate = tab?.isPrivate ?: state.isPrivate
            DesktopSiteState(
                origin = origin,
                effectiveDesktopMode = desktopModeFor(isPrivate, origin),
                isOverridden = desktopChoices.of(origin, isPrivate) != null,
            )
        }.stateIn(scope, SharingStarted.Eagerly, DesktopSiteState())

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

    private val darkChoices = siteChoices("dark pages", siteOverrides::setDarkPages)

    private val darkSites = DarkSites(engine, darkChoices, tabs, darkPages, isAppDark, scope)

    // The engine keeps every other permission apart for private browsing, so these are too.
    private val cameraChoices =
        siteChoices("camera", siteOverrides::setCamera, privateFollowsRegular = false)
    private val microphoneChoices =
        siteChoices("microphone", siteOverrides::setMicrophone, privateFollowsRegular = false)

    /** Every site's layout, dark page and permission choices, for the site sheet and Settings. */
    val siteSettings =
        SiteSettings(
            engine,
            desktopChoices,
            darkChoices,
            cameraChoices,
            microphoneChoices,
            scope,
            onDesktopChanged = ::onDesktopChoiceChanged,
            onError = onError,
        )

    /** What sites keep in regular browsing, for the site sheet and Settings to show and clear. */
    val siteData =
        SiteDataManager(
            engine.siteData,
            history,
            sitesWithChoices = {
                siteSettings
                    .sites()
                    .first()
                    .map { it.origin }
            },
            scope,
            onCleared = ::reloadClearedPage,
            onError = onError,
        )

    /** Whether the active tab's site has its pages darkened, and whether that is the site's own choice. */
    val darkSite: StateFlow<DarkSiteState> get() = darkSites.state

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
        scope.launch {
            for (write in overrideWrites) write()
        }
        scope.launch {
            try {
                siteOverrides.overrides().collect(::onStoredOverrides)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError("Could not read site overrides", e)
            } finally {
                storedOverridesRead.complete(Unit)
            }
        }
        scope.launch { restore() }
    }

    // Tabs

    /**
     * Opens a tab, in private mode or not, after its opener ([parentId]) or at the end, and
     * shows it if [select]. A shown tab with a [url] loads it at once; one left in the
     * background loads it when first shown, like a restored tab, so no unseen page runs.
     * Without a url it is a new tab page whose session waits for the address bar. A [url] that is a
     * page's, not the user's, comes with its [link].
     */
    fun openTab(
        url: String? = null,
        isPrivate: Boolean = mutableTabs.value.isPrivate,
        parentId: String? = null,
        openedByApp: Boolean = false,
        select: Boolean = true,
        link: LinkSource? = null,
    ): String {
        // Asked for later, it is what the user wants to see.
        if (select) awaitedPage = null
        val tab =
            TabModel(
                newTabId(),
                isPrivate,
                url = url.orEmpty(),
                parentId = parentId,
                openedByApp = openedByApp,
                link = link,
            )
        captureLeaving { add(tab, select) }
        if (select) syncActiveSession()
        if (!isPrivate) stripChanged()
        return tab.id
    }

    /**
     * Shows a new tab page, in private mode or not, for the address bar to use: the one that is open
     * already ([newTabToReuse]), or else a new one. Never one of the tabs [closing], which are only still
     * open for the user to bring back. Returns the tab's id.
     */
    fun openNewTabPage(
        isPrivate: Boolean = mutableTabs.value.isPrivate,
        closing: Set<String> = emptySet(),
    ): String {
        val tab =
            mutableTabs.value.newTabToReuse(isPrivate) { it.id !in closing && isUnused(it) }
                ?: return openTab(isPrivate = isPrivate)
        captureLeaving { mutableTabs.update { it.reusing(tab) } }
        syncActiveSession()
        if (!isPrivate) stripChanged()
        return tab.id
    }

    /** Whether [tab] is a new tab page that nothing was ever done with: no page before or after it, none on its way. */
    private fun isUnused(tab: TabModel): Boolean {
        if (!tab.isBlank || tab.id in pendingStates) return false
        privateSnapshots[tab.id]?.let { return it.isUnused }
        val liveTab = live[tab.id] ?: return true
        return !liveTab.wasAskedToLoad && liveTab.session.state.value.isUnused
    }

    /** Puts a new [tab] in its set, after its opener and in its group, or at the end. */
    private fun add(
        tab: TabModel,
        select: Boolean,
    ) {
        mutableTabs.update { state ->
            val list = state.tabsOf(tab.isPrivate)
            val position = tab.parentId?.let { list.positionAfterChildrenOf(it) } ?: list.size
            val placed = tab.copy(groupId = list.firstOrNull { it.id == tab.parentId }?.groupId)
            val added = state.withTabs(tab.isPrivate, list.toMutableList().apply { add(position, placed) })
            if (select) added.showing(tab) else added
        }
    }

    /**
     * A link another app sent (`ACTION_VIEW`): a new regular tab, shown even if a private one
     * was, by a screen that clears the way for it ([appArrivals]). Only web addresses are opened.
     * Returns the tab's id, or null if refused.
     */
    fun openFromApp(url: String): String? {
        if (LinkKind.of(url) != LinkKind.Web) return null
        return openTab(url, isPrivate = false, openedByApp = true).also { mutableAppArrivals.trySend(Unit) }
    }

    /**
     * Shows the page at [url] for its icon on the home screen: in the regular tab that has it open
     * ([BrowserTabsState.tabShowing]), or else in a new one, as [openFromApp] does. Until the saved tabs are back,
     * it waits for them.
     */
    fun showPage(url: String) {
        if (LinkKind.of(url) != LinkKind.Web) return
        if (!mutableTabs.value.isRestored) {
            awaitedPage = url
            return
        }
        val tab = mutableTabs.value.tabShowing(url, shownOrder.toList())
        if (tab == null) {
            openFromApp(url)
            return
        }
        selectTab(tab.id)
        // Of a tab that was showing already, they are still there.
        dismissLinkMenu()
        closePeek()
        mutableAppArrivals.trySend(Unit)
    }

    /** Shows the tab with [id] and gives it the focus: on the stage, or in its window if it floats. */
    fun selectTab(id: String) {
        val state = mutableTabs.value
        val tab = state.find(id) ?: return
        if (id == state.activeTabId) return
        captureLeaving { mutableTabs.update { it.showing(tab) } }
        syncActiveSession()
        if (!tab.isPrivate) stripChanged()
    }

    /**
     * Shows the tab [delta] places away from the stage's in the strip, such as the next (1) or previous (-1),
     * without wrapping. False when there is none.
     */
    fun selectAdjacentTab(delta: Int): Boolean {
        val target = mutableTabs.value.adjacentTab(delta) ?: return false
        selectTab(target.id)
        return true
    }

    /**
     * Closes a tab, as the user asked. If it was showing, its neighbor takes its place, or a new tab
     * page if it was the last regular tab. With only a floating tab left, that one fills the screen. Closing the last private tab ends private browsing: Gecko
     * discards the private context with its last session, and the private pictures and icons go with it.
     *
     * A regular tab can come back with [reopenTab], and is offered for that ([reopenOffer]). It is closed all
     * the same: it is no longer among the [tabs] nor saved, and its page is silent and hidden. Its session is
     * only kept open until [endReopenOffer], so that nothing on the page is lost if it comes back at once;
     * from then on only its state is. A new tab page nothing was done with is just gone.
     */
    fun closeTab(id: String) {
        val state = mutableTabs.value
        val tab = state.find(id) ?: return
        // As it was left: what its page comes back behind.
        if (canReturn(tab) && state.isOnScreen(id)) captureThumbnail(id, asShown = state.isFloating(id))
        close(listOf(tab), returning = Returning.Offered)
    }

    /**
     * Closes the tabs with [ids] together: whatever shows in the end, none of them opens on the way
     * there. A group left without tabs is gone. Regular ones can come back with [reopenTab], one by one, but
     * are not offered for it: whoever closes several has an undo of their own.
     */
    fun closeTabs(ids: Collection<String>) {
        val closing = ids.toSet()
        val state = mutableTabs.value
        close((state.normalTabs + state.privateTabs).filter { it.id in closing }, returning = Returning.OnRequest)
    }

    private fun canReturn(tab: TabModel): Boolean = !tab.isPrivate && !isUnused(tab)

    private fun close(
        tabs: List<TabModel>,
        selectInstead: String? = null,
        returning: Returning = Returning.Never,
    ) {
        if (tabs.isEmpty()) return
        val closed = mutableListOf<ClosedTab>()
        // Each as it stood once those before it had closed: they come back in the opposite order.
        mutableTabs.value =
            tabs.fold(mutableTabs.value) { left, tab ->
                if (returning != Returning.Never && canReturn(tab)) {
                    closed += ClosedTab(left.placeOf(left.find(tab.id) ?: tab), returning == Returning.Offered)
                }
                left.without(tab, selectInstead, shownOrder)
            }
        if (tabs.any { it.isPrivate }) holdPrivateContext()
        closed.forEach(::setAside)
        val kept = closed.mapTo(mutableSetOf()) { it.tab.id }
        tabs.filter { it.id !in kept }.forEach(::release)
        val replacement = keepATab()
        closed.lastOrNull()?.replacement = replacement
        if (mutableTabs.value.privateTabs.isEmpty()) endPrivateBrowsing()
        syncActiveSession()
        if (tabs.any { !it.isPrivate }) stripChanged()
        if (closed.isEmpty()) return
        while (closedTabs.size > MAX_CLOSED_TABS) forget(closedTabs.removeAt(0))
        // The offer is of the tab closed last, and that is now one of these.
        if (returning == Returning.OnRequest) endReopenOffer() else closedTabsChanged()
    }

    /**
     * Brings back the tab the user closed last ([reopenable]) as it was: its page, its place, its group
     * and split view, and on screen if it was or is to [show]. The one closed before it can then follow. A
     * new tab page that only took the place of the last tab goes again. False when there is none.
     */
    fun reopenTab(show: Boolean = false): Boolean =
        reopen { state, closed ->
            val back = state.reopening(closed.place.copy(wasActive = closed.place.wasActive || show))
            standInFor(closed)?.let(back::without) ?: back
        }

    /**
     * Brings that tab back at [place] at once, with the focus: beside the page on screen or in a window over it, which
     * then first stands on [side] ([floatTab]). Where it can't be there ([canReopenIn]), it fills the screen.
     */
    fun reopenTabIn(
        place: ReopenPlace,
        side: ScreenSide = ScreenSide.Left,
    ): Boolean {
        if (!canReopenIn(place)) return reopenTab(show = true)
        return reopen { state, closed -> checkNotNull(state.reopeningIn(place, closed, side)) }
    }

    /**
     * Whether [reopenTabIn] has [place] for the tab the user closed last. The new tab page that only took the place of
     * the last tab goes as that comes back, so there is nothing to be beside or over.
     */
    fun canReopenIn(place: ReopenPlace): Boolean {
        val closed = closedTabs.lastOrNull() ?: return false
        return mutableTabs.value.reopeningIn(place, closed, ScreenSide.Left) != null
    }

    private fun BrowserTabsState.reopeningIn(
        place: ReopenPlace,
        closed: ClosedTab,
        side: ScreenSide,
    ): BrowserTabsState? {
        val blank = standInFor(closed)
        if (blank != null && blank.id == stageTabId) return null
        val state = if (blank != null) without(blank) else this
        return when (place) {
            ReopenPlace.Beside -> state.reopeningBeside(closed.place)
            ReopenPlace.Floating -> state.reopeningInWindow(closed.place, side)
        }
    }

    /** The new tab page that took the place of [closed], the last tab, if nothing was done with it. */
    private fun standInFor(closed: ClosedTab): TabModel? =
        closed.replacement?.let(mutableTabs.value::find)?.takeIf { isUnused(it) && !it.isPinned }

    /** Brings back the tab closed last to where [placed] has it, which leaves out what stood in for it. */
    private inline fun reopen(placed: (BrowserTabsState, ClosedTab) -> BrowserTabsState): Boolean {
        val closed = closedTabs.removeLastOrNull() ?: return false
        closed.watch?.cancel()
        val tab = closed.tab
        closed.savedState?.let { pendingStates[tab.id] = it }
        closed.live?.let {
            live[tab.id] = it
            it.session.setShelved(false)
        }
        val blank = standInFor(closed)
        captureLeaving { mutableTabs.value = placed(mutableTabs.value, closed) }
        blank?.let(::release)
        closed.live?.let { catchUp(tab.id, isPrivate = false, it) }
        closed.visited?.let { recordVisit(tab.id, it) }
        syncActiveSession()
        stripChanged()
        closedTabsChanged()
        return true
    }

    /** What happened to a page set aside is told now that it is a tab again. */
    private fun catchUp(
        id: String,
        isPrivate: Boolean,
        liveTab: LiveTab,
    ) {
        val page = liveTab.session.state.value
        // The window may have folded, or the site been given another layout.
        if (liveTab.choice == null) {
            liveTab.session.setDesktopMode(desktopModeFor(isPrivate, siteOrigin(page.url)))
        }
        onPageState(id, isPrivate, page)
    }

    /**
     * The tabs the user closed are no longer offered ([reopenOffer]). They can still come back with
     * [reopenTab], but no page stays open for it, nor any picture: each keeps its state, in memory alone.
     */
    fun endReopenOffer() {
        for (closed in closedTabs.toList()) {
            if (closed.isOffered) {
                closed.isOffered = false
                scope.launch { if (closed in closedTabs) thumbnails.remove(closed.tab.id) }
            }
            scope.launch { keepStateOnly(closed) }
        }
        closedTabsChanged()
    }

    /** The tabs the user closed are gone for good: none of them can come back from here on. */
    fun forgetClosedTabs() {
        val gone = closedTabs.toList()
        closedTabs.clear()
        gone.forEach(::forget)
        closedTabsChanged()
    }

    private fun forget(closed: ClosedTab) {
        closed.watch?.cancel()
        closed.live?.let(::close)
        visits.remove(closed.tab.id)
        scope.launch { thumbnails.remove(closed.tab.id) }
    }

    /** Closes every private tab and returns to regular browsing. */
    fun closeAllPrivateTabs() {
        val privateTabs = mutableTabs.value.privateTabs
        if (privateTabs.isEmpty()) return
        privateTabs.forEach(::release)
        thumbnails.clearPrivate(privateTabs.map { it.id })
        endPrivateBrowsing()
        mutableTabs.update {
            it.copy(
                privateTabs = emptyList(),
                activePrivateTabId = null,
                mode = BrowsingMode.Normal,
                privateSplit = null,
                privateGroups = emptyList(),
                privateFloating = null,
            )
        }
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
        val active = (if (isPrivate) state.activePrivateTabId else state.activeNormalTabId) ?: target.last().id
        captureLeaving { mutableTabs.update { it.showing(target.first { tab -> tab.id == active }) } }
        syncActiveSession()
    }

    // Groups (ADR 0007). They only arrange the tabs: none of these changes which tab shows.

    /**
     * Gathers the tabs with [ids], all of one set, into a new group where the first of them stands,
     * out of any group they were in. Returns its id, or null when there is nothing to group.
     */
    fun groupTabs(
        ids: Collection<String>,
        name: String,
        color: TabGroupColor,
    ): String? {
        val group = TabGroup(UUID.randomUUID().toString(), name.trim(), color)
        return group.id.takeIf { regroup(mutableTabs.value.grouping(ids.toSet(), group)) }
    }

    /** Moves the tabs with [ids] to the end of the group [groupId], of the same set. */
    fun addToGroup(
        ids: Collection<String>,
        groupId: String,
    ): Boolean = regroup(mutableTabs.value.addingToGroup(ids.toSet(), groupId))

    /** Takes the tabs with [ids] out of their groups. They stay open, right after the group they left. */
    fun removeFromGroup(ids: Collection<String>): Boolean = regroup(mutableTabs.value.removingFromGroups(ids.toSet()))

    /** Dissolves the group [groupId]; its tabs stay open where they are. */
    fun ungroup(groupId: String): Boolean = regroup(mutableTabs.value.ungrouping(groupId))

    fun updateGroup(
        groupId: String,
        name: String,
        color: TabGroupColor,
    ): Boolean = regroup(mutableTabs.value.changingGroup(groupId) { it.copy(name = name.trim(), color = color) })

    /** Folds the group [groupId] away, or unfolds it. */
    fun toggleGroup(groupId: String): Boolean =
        regroup(mutableTabs.value.changingGroup(groupId) { it.copy(isCollapsed = !it.isCollapsed) })

    /** Pins the tabs with [ids], all of one set, after those pinned already (ADR 0009). They leave their groups. */
    fun pinTabs(ids: Collection<String>): Boolean = regroup(mutableTabs.value.pinning(ids.toSet()))

    /**
     * Has the tabs with [ids], all of one set, be ordinary ones again: right after those that stay pinned, or [asLast]
     * of all.
     */
    fun unpinTabs(
        ids: Collection<String>,
        asLast: Boolean = false,
    ): Boolean = regroup(mutableTabs.value.unpinning(ids.toSet(), asLast))

    /** False when there is nothing to change. A change to private groups alone is not one to save. */
    private fun regroup(state: BrowserTabsState?): Boolean {
        val before = mutableTabs.value
        if (state == null || state == before) return false
        mutableTabs.value = state
        if (state.normalTabs != before.normalTabs || state.normalGroups != before.normalGroups) stripChanged()
        return true
    }

    // Split view (ADR 0003): two tabs of the set showing, side by side or one above the other. The
    // focused pane is the stage's tab, so selecting the other one moves the focus.

    /**
     * Puts [tabId] in [slot], focused: beside the stage's tab, or in the place of the pane already
     * there. The stage's tab itself goes there beside the tab shown last before it, or a new one.
     * False when nothing changes: without room for two panes, or for a tab of the other set.
     */
    fun openInSplit(
        tabId: String,
        slot: SplitSlot,
    ): Boolean {
        val state = mutableTabs.value
        if (!state.hasRoomForTwo) return false
        val companion =
            if (tabId == state.stageTabId && state.split == null) {
                tabBehind(tabId, state.isPrivate)
            } else {
                null
            }
        return show(mutableTabs.value.splitWith(tabId, slot, companion) ?: return false)
    }

    /**
     * Shows the tabs [firstId] and [secondId], of one set, in the two panes with the first one focused. They
     * take the place of the pair that set had. False when nothing changes: without room for two panes, or
     * for tabs that are not of one set.
     */
    fun openPair(
        firstId: String,
        secondId: String,
    ): Boolean {
        val state = mutableTabs.value
        if (!state.hasRoomForTwo) return false
        return show(state.pairing(firstId, secondId) ?: return false)
    }

    /**
     * Opens [url], a link in the active tab's page at [pageUrl], in a new tab beside it, which keeps the focus.
     * See [showBeside].
     */
    fun openLinkInSplit(
        url: String,
        pageUrl: String? = null,
    ): Boolean {
        val active = mutableTabs.value.activeTab ?: return false
        if (!mutableTabs.value.hasRoomForTwo || LinkKind.of(url) != LinkKind.Web) return false
        val link = LinkSource(active.id, pageUrl)
        return showBeside(openTab(url, active.isPrivate, parentId = active.id, select = false, link = link))
    }

    /**
     * Shows [tabId] in the other pane, opening the second one if there is none. A tab it takes the
     * place of stays in the strip. The focus stays where it is, on the stage or in a window over it.
     */
    private fun showBeside(tabId: String): Boolean {
        val state = mutableTabs.value
        val stage = state.stageTabId ?: return false
        val shown = state.splitWith(tabId, state.slotBeside)?.focusing(stage) ?: return false
        val focused = state.activeTabId?.let(shown::find)?.takeIf { shown.isFloating(it.id) }
        return show(if (focused != null) shown.showing(focused) else shown)
    }

    /** The tab to come up in the place of [tabId], on the stage: the one shown last before it, or a new one. */
    private fun tabBehind(
        tabId: String,
        isPrivate: Boolean,
    ): String {
        val state = mutableTabs.value
        return state.lastShown(isPrivate, shownOrder, except = tabId)
            ?: state.stageTabsOf(isPrivate).lastOrNull { it.id != tabId }?.id
            ?: openTab(isPrivate = isPrivate, select = false)
    }

    /** The two panes trade places, each keeping its size. */
    fun swapSplit() {
        val state = mutableTabs.value
        mutableTabs.value = state.withSplit(state.isPrivate, state.split?.swapped() ?: return)
    }

    /** The first pane takes [ratio] of the width or height. */
    fun setSplitRatio(ratio: Float) {
        val state = mutableTabs.value
        val pair = state.split ?: return
        mutableTabs.value = state.withSplit(state.isPrivate, pair.copy(ratio = ratio.coerceIn(0f, 1f)))
    }

    /** Ends split view with [keep], one of its two tabs, on screen alone. The other one stays open. */
    fun exitSplit(keep: String? = mutableTabs.value.stageTabId) {
        val state = mutableTabs.value
        val pair = state.split ?: return
        if (keep == null || keep !in pair) return
        show(state.withSplit(state.isPrivate, null).focusing(keep))
    }

    // Floating tabs (ADR 0008): one tab of a set in a window over the stage. Selecting it brings its window out.

    /**
     * Has the tab with [id] float over the stage, with the focus: its window comes out if it floats already. The
     * window stands on [side] where it stands at a side, or on that of the one it takes the place of. If the tab was
     * on the stage, the pane beside it or the tab shown last before it takes that over. False when it can't float.
     */
    fun floatTab(
        id: String,
        side: ScreenSide,
    ): Boolean {
        val state = mutableTabs.value
        if (state.isFloating(id)) {
            selectTab(id)
            return true
        }
        val tab = state.find(id) ?: return false
        return float(id, state.floatingOf(tab.isPrivate)?.side ?: side)
    }

    private fun float(
        id: String,
        side: ScreenSide,
    ): Boolean {
        val state = mutableTabs.value
        val tab = state.find(id)?.takeIf { state.canFloat(id) } ?: return false
        val behind = if (id == state.stageOf(tab.isPrivate)) tabBehind(id, tab.isPrivate) else null
        return show(mutableTabs.value.floatingWith(id, side, behind) ?: return false)
    }

    /**
     * Has the tab with [id], alone on the stage, float at [side] over [over], the tab chosen to come up there: that has
     * the focus, as any tab that is chosen. It may be the one that floated until now. False when nothing changes.
     */
    fun floatOver(
        id: String,
        over: String,
        side: ScreenSide,
    ): Boolean {
        val state = mutableTabs.value
        if (!state.leavesStage(id)) return false
        return show(state.floatingWith(id, side, behind = over, hasFocus = false) ?: return false)
    }

    /**
     * Has the tab with [id] float at [side], wherever the one it takes the place of stood, with the focus: where a finger
     * let go of it. One that floats already goes over there, its window out. False when it can't float.
     */
    fun dropInWindow(
        id: String,
        side: ScreenSide,
    ): Boolean {
        val floating = mutableTabs.value.floating?.takeIf { it.tabId == id } ?: return float(id, side)
        if (floating.side != side) flipFloating()
        selectTab(id)
        return true
    }

    /** Puts the floating tab's window away at its edge. Its page is one in the background from now on. */
    fun parkFloating() {
        val state = mutableTabs.value
        if (state.floating?.isParked == false) show(state.parkingFloating())
    }

    /** Brings the floating tab's window out, parked or not, with the focus. */
    fun showFloating() {
        mutableTabs.value.floating?.let { selectTab(it.tabId) }
    }

    /** Has the floating tab's window stand at the other side of the screen. */
    fun flipFloating() {
        mutableTabs.update { it.flippingFloating() }
    }

    /** The floating tab fills the screen, alone, over what it floated over. */
    fun fillWithFloating() {
        val state = mutableTabs.value
        if (state.floating != null) show(state.fillingWithFloating(state.isPrivate))
    }

    /** The floating tab is an ordinary one again, in its place among the others. */
    fun unfloat() {
        val state = mutableTabs.value
        if (state.floating != null) show(state.withFloating(state.isPrivate, null))
    }

    /**
     * The window has room for a floating tab over the stage, or not. Without it one whose window is out waits in the
     * background, and is back as soon as there is room again.
     */
    fun onRoomToFloat(hasRoom: Boolean) {
        val state = mutableTabs.value
        if (state.hasRoomToFloat != hasRoom) show(state.copy(hasRoomToFloat = hasRoom))
    }

    private fun show(state: BrowserTabsState): Boolean {
        captureLeaving { mutableTabs.value = state }
        syncActiveSession()
        if (!state.isPrivate) stripChanged()
        return true
    }

    // Links held in a page, and peeks at them

    fun dismissLinkMenu() = links.dismissMenu()

    /**
     * Opens [url], a link or an image in the active tab's page at [pageUrl], in the background after it. Without
     * a [pageUrl], the page cannot be named, and the site is told nothing.
     */
    fun openLinkInNewTab(
        url: String,
        pageUrl: String? = null,
    ) {
        val active = mutableTabs.value.activeTab ?: return
        if (LinkKind.of(url) != LinkKind.Web) return
        val link = LinkSource(active.id, pageUrl)
        openTab(url, active.isPrivate, parentId = active.id, select = false, link = link)
    }

    /**
     * Searches for [text] from the active tab's page in a new tab after it, in the same browsing mode, and
     * shows it. False when there was nothing to search for.
     */
    fun searchInNewTab(
        text: String,
        searchTemplate: String,
    ): Boolean {
        val active = mutableTabs.value.activeTab ?: return false
        val url = AddressResolver.searchFor(text, searchTemplate) ?: return false
        openTab(url, active.isPrivate, parentId = active.id)
        return true
    }

    /** Follows [url], a link in the active tab's page at [pageUrl], in that tab, whatever tapping it would do. */
    fun followLink(
        url: String,
        pageUrl: String? = null,
    ) {
        val active = mutableTabs.value.activeTab ?: return
        val session = mutableSession.value ?: return
        if (LinkKind.of(url) == LinkKind.Web) session.loadLink(url, LinkSource(active.id, pageUrl).sessionFor(url))
    }

    /**
     * Previews [url], a link in the active tab's page at [pageUrl], over that tab, in its browsing mode, in a
     * session of its own. The link is at [origin], in the window's pixels.
     */
    fun peekAt(
        url: String,
        origin: Rect? = null,
        pageUrl: String? = null,
    ) {
        val active = mutableTabs.value.activeTab ?: return
        val from = LinkSource(active.id, pageUrl).sessionFor(url)
        links.open(url, active.id, active.isPrivate, origin, from)
    }

    /** The session to follow a link to [url] from here in, while it shows a page the link may count as one of. */
    private fun LinkSource.sessionFor(url: String): EngineSession? =
        live[tabId]?.session?.takeIf { it.state.value.hasPage && isStillAt(it.state.value.url, url) }

    /** The user tapped [tap] in [tabId]'s page, which has left it to Fetch. */
    private fun onLinkTapped(
        tabId: String,
        isPrivate: Boolean,
        tap: LinkTap,
    ) {
        val session = live[tabId]?.session ?: return
        when {
            tabId == mutableTabs.value.activeTabId -> {
                // A second tap before the preview has covered the page changes nothing.
                if (links.peek.value == null) {
                    links.open(tap.url, tabId, isPrivate, tap.bounds, session, tap.sendsReferrer, tap.opensNewTab)
                }
            }

            // The user has gone on to another tab, but the page is waiting for the link to be followed.
            tap.opensNewTab -> {
                val pageUrl = session.state.value.url
                val link = LinkSource(tabId, pageUrl.takeIf { tap.sendsReferrer })
                openTab(tap.url, isPrivate = isPrivate, parentId = tabId, select = false, link = link)
            }

            else -> {
                session.loadLink(tap.url, session, tap.sendsReferrer)
            }
        }
    }

    fun closePeek() = links.close()

    /** The user is done with the peek: as [closePeek], but its page can be seen leaving. */
    fun dismissPeek() = links.dismiss()

    /** Puts the peek aside with its page as it is, until the user brings it back or closes it. */
    fun parkPeek() = links.park()

    /** Has the parked peek be open again, over the active tab. */
    fun unparkPeek() {
        links.unpark(mutableTabs.value.activeTab?.id ?: return)
    }

    fun dismissParkedPeek() = links.dismissParked()

    /** Has the parked peek's page be a tab's at once, as if it had been brought back first ([unparkPeek], [promotePeek]). */
    fun promoteParkedPeek(
        place: PeekPlace,
        side: ScreenSide = ScreenSide.Left,
    ): String? {
        if (links.peek.value != null) return null
        unparkPeek()
        return promotePeek(place, side)
    }

    /**
     * Has the peek's page be a tab's from now on, live and as it is: nothing loads again. Which tab is up to
     * [place]; it shows at once, beside the active tab in split view or in the floating window, which then first stands on
     * [side] ([floatTab]). Without room for either it fills the screen. Returns the tab's id.
     */
    fun promotePeek(
        place: PeekPlace = PeekPlace.NewTab,
        side: ScreenSide = ScreenSide.Left,
    ): String? {
        val taken = links.take() ?: return null
        val source = mutableTabs.value.find(taken.sourceTabId)
        if (place == PeekPlace.ThisTab && source != null) {
            replacePage(source, taken.session, taken.pageUrl, taken.session.state.value.title)
            return source.id
        }
        val state = mutableTabs.value
        val inSplit = place == PeekPlace.Beside && state.hasRoomForTwo
        val floats = place == PeekPlace.Floating && state.hasRoomToFloat
        val tab = addTabOf(taken, select = !inSplit && !floats)
        val isPlaced = (inSplit && showBeside(tab.id)) || (floats && floatTab(tab.id, side))
        if (!isPlaced) selectTab(tab.id)
        syncActiveSession()
        if (!tab.isPrivate) stripChanged()
        return tab.id
    }

    private val LinkPeek.pageUrl: String
        get() = session.state.value.let { page -> page.url.takeUnless { page.isBlank } ?: url }

    /** Adds a tab for the page of [taken], after the one its link is in. */
    private fun addTabOf(
        taken: LinkPeek,
        select: Boolean,
    ): TabModel {
        val url = taken.pageUrl
        val tab =
            TabModel(
                newTabId(),
                taken.isPrivate,
                url = url,
                title = taken.session.state.value.title,
                parentId = mutableTabs.value.find(taken.sourceTabId)?.id,
                link = LinkSource.Unknown,
            )
        adopt(tab, taken.session)
        captureLeaving { add(tab, select) }
        // A peek leaves no trace in history; a page that is kept is a visit like any other.
        if (!tab.isPrivate) recordVisit(tab.id, url)
        return tab
    }

    /**
     * The peek's page has opened [window], through which a sign-in reports back to it. For that the page has to stay, so
     * it becomes a tab of its own, whatever the user has chosen for keeping one: the page under the peek stays too. The
     * window opens from there as from any tab, both at once, so that nothing it does goes unheard.
     */
    private fun openWindowOfPeek(
        event: EngineEvent.OpenInNewTab,
        window: EngineSession,
    ) {
        // Done before it could be shown.
        if (window.state.value.isCloseRequested) return window.close()
        val taken = links.take() ?: return window.close()
        // Never shown itself: the peek has its surface until the window is there (PeekWindow).
        val opener = addTabOf(taken, select = false)
        taken.opened = PeekOpened(opener.id, window)
        openWindow(event.url, window, parentId = opener.id, select = true, LinkSource(opener.id, event.pageUrl))
    }

    // A page in the place of another. A session's history cannot take in another's while its page stays live, so
    // the tab changes sessions, and the last one is put aside for Back.

    /** Has [session] take the place of the page of [tab], which Back from its first page then returns to. */
    private fun replacePage(
        tab: TabModel,
        session: EngineSession,
        url: String,
        title: String,
    ) {
        val left = live.remove(tab.id)
        adopt(tab, session)
        forgetPicture(tab)
        if (left != null) {
            session.setHistoryBefore(left.session)
            live.getValue(tab.id).before = PageBefore(tab, left, visits[tab.id]).also { putAside(tab.id, it) }
        }
        mutableTabs.update { state ->
            state.updating(tab.id) {
                it.copy(url = url, title = title, link = LinkSource.Unknown, hasPageBefore = left != null)
            }
        }
        if (!tab.isPrivate) {
            recordVisit(tab.id, url)
            tabChanged(tab.id)
        }
        syncActiveSession()
    }

    /** The picture of [tab] is of a page it no longer shows, and nothing for another one to wait behind. */
    private fun forgetPicture(tab: TabModel) {
        if (tab.isPrivate) thumbnails.clearPrivate(listOf(tab.id)) else scope.launch { thumbnails.remove(tab.id) }
    }

    /**
     * The page [before] is silent and hidden from now on, though still open: a tab has one of those at most, but for
     * those [mayBeInTouch].
     */
    private fun putAside(
        tabId: String,
        before: PageBefore,
    ) {
        val left = before.live ?: return
        left.job.cancel()
        left.session.setShelved(true)
        left.before?.takeUnless { mayBeInTouch(tabId, it) }?.let { scope.launch { keepStateOnly(it) } }
        left.job =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                // What it still asks for is nobody's to answer.
                launch(start = CoroutineStart.UNDISPATCHED) {
                    left.session.events.collect { event ->
                        when (event) {
                            is EngineEvent.OpenInNewTab -> event.session?.close()
                            is EngineEvent.DownloadRequested -> event.request.close()
                            is EngineEvent.PageVisited -> before.visited = event.url
                            else -> Unit
                        }
                    }
                }
                // Up to date from here on, for the tab to be saved with.
                left.session.snapshot()
                // What it plays is paused as it is, but nothing records out of sight.
                left.session.state.first { it.isCapturing || (it.media.isActive && !mayBeInTouch(tabId, before)) }
                scope.launch { keepStateOnly(before) }
            }
        if (!before.tab.isPrivate) tabChanged(tabId)
    }

    /** Whether the page [before] in the tab [tabId] is a window that a page opened, or may have opened one that is there. */
    private fun mayBeInTouch(
        tabId: String,
        before: PageBefore,
    ): Boolean =
        before.live?.hasPagesWindow == true ||
            live.any { (id, liveTab) -> liveTab.hasPagesWindow && mutableTabs.value.find(id)?.parentId == tabId }

    /** Closes the page [before], which then comes back from its state, those before it included. */
    private suspend fun keepStateOnly(before: PageBefore) {
        val left = before.live ?: return
        val state = left.session.snapshot()
        // Gone back to in the meantime, or closed with its tab.
        if (before.live !== left || state == null) return
        before.state = state
        before.live = null
        close(left)
    }

    /** Back from the first page of [tab] to the one it took the place of, whose own history goes on from there. */
    private fun returnToPageBefore(tab: TabModel) {
        val left = live[tab.id] ?: return
        val before = left.before ?: return
        val open = before.live
        before.live = null
        left.before = null
        live.remove(tab.id)
        if (open != null) {
            open.job.cancel()
            open.job = followed(tab, open.session)
            live[tab.id] = open
            open.session.setShelved(false)
        } else {
            val session = engine.createSession(tab.isPrivate, desktopModeFor(tab.isPrivate, siteOrigin(before.tab.url)))
            adopt(tab, session)
            before.state?.let(session::restore)
        }
        forgetPicture(tab)
        mutableTabs.update { state ->
            state.updating(tab.id) {
                it.copy(
                    url = before.tab.url,
                    title = before.tab.title,
                    link = before.tab.link,
                    // Without its session, all that was before it is in its own history now.
                    hasPageBefore = open?.before != null,
                )
            }
        }
        // The last visit is the page's own again, whose title may still change.
        before.visit?.let { visits[tab.id] = it } ?: visits.remove(tab.id)
        open?.let { catchUp(tab.id, tab.isPrivate, it) }
        if (!tab.isPrivate) {
            before.visited?.let { recordVisit(tab.id, it) }
            tabChanged(tab.id)
        }
        syncActiveSession()
        // Last: private browsing would end with its last session.
        close(left)
        // A window that was done while it was out of sight.
        if (open != null && open.session.state.value.isCloseRequested) onCloseRequested(tab.id)
    }

    /**
     * The active tab's session, opened (and the engine started) if it was not yet. With no
     * tab at all (before saved tabs are back), a new one is opened for it.
     */
    fun openSession(): EngineSession {
        // The tab is looked up after it opens: a state read before `openTab` would not have it.
        val tab = mutableTabs.value.activeTab ?: openTab().let { id -> mutableTabs.value.find(id)!! }
        val session = openSessionFor(tab)
        publishSessions()
        return session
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
        val session = openSession()
        // Whatever link it opened with, this address is the user's own, and so is the tab from here on.
        mutableTabs.value.activeTabId?.let { id ->
            live[id]?.isPagesWindow = false
            mutableTabs.update { it.updating(id) { tab -> tab.copy(link = null) } }
        }
        session.loadInSiteMode(mutableTabs.value.activeTab?.isPrivate ?: session.isPrivate, url)
        return true
    }

    /** Reloads the active tab's page; with [bypassCache], a hard refresh. */
    fun reload(bypassCache: Boolean = false) {
        pointAtCurrentSite()
        mutableSession.value?.reload(bypassCache)
    }

    fun stop() {
        mutableSession.value?.stop()
    }

    /** Goes back in the page's history. False when there is nothing to go back to. */
    fun goBack(): Boolean {
        val session = mutableSession.value ?: return false
        if (!session.state.value.canGoBack) return false
        pointAtCurrentSite()
        session.goBack()
        return true
    }

    fun goForward() {
        pointAtCurrentSite()
        mutableSession.value?.goForward()
    }

    /** Goes straight to [page], one of the [EngineSession.historyPages] of the active tab. */
    fun goToHistoryPage(page: EngineHistoryPage) {
        pointAtCurrentSite()
        mutableSession.value?.goToHistoryPage(page)
    }

    /** The page that [backFromFirstPage] shows, as the tab it is or was. Null where it leads to another app, or nowhere. */
    fun pageBeforeFirst(): TabModel? {
        val state = mutableTabs.value
        val tab = state.activeTab ?: return null
        return when (state.backFromFirstPage) {
            TabBack.ReturnToPage -> live[tab.id]?.before?.tab
            TabBack.ReturnToOpener -> tab.parentId?.let(state::find)
            TabBack.ReturnToApp, null -> null
        }
    }

    /**
     * Shows the new tab page in the active tab (spec: New tab page), whose page is then a step back. Not from a new tab
     * page, which it is already.
     */
    fun goHome() {
        val liveTab = mutableTabs.value.activeTabId?.let(live::get) ?: return
        if (liveTab.session.state.value.isBlank) return
        // As with an address of the user's own, the tab is theirs from here on, and nothing is on its way to it.
        liveTab.isPagesWindow = false
        liveTab.choice = null
        liveTab.wasAskedToLoad = false
        liveTab.session.loadBlank()
    }

    /**
     * Back from the active tab's first page (spec: Gestures): shows the page it took the place of in the tab, or
     * closes the tab and shows the one that opened it, or closes it for the app that sent it, which the caller then returns to.
     */
    fun backFromFirstPage(): TabBack? {
        val state = mutableTabs.value
        val tab = state.activeTab ?: return null
        val back = state.backFromFirstPage ?: return null
        if (back == TabBack.ReturnToPage) {
            returnToPageBefore(tab)
            return back
        }
        // Back is a way through the pages, not a tab closed by mistake: it is not offered again.
        close(listOf(tab), selectInstead = tab.parentId.takeIf { back == TabBack.ReturnToOpener })
        return back
    }

    // Google's translated copies of pages

    /**
     * Has Google translate the page of [session] to [language]: the tab goes on to Google's copy of it, from which Back
     * leads to the page. This sends the page's address to Google, so the user has asked for just that. False where there is
     * no web page.
     */
    fun translateWithGoogle(
        session: EngineSession,
        language: String,
    ): Boolean {
        val liveTab = live.values.firstOrNull { it.session === session } ?: return false
        val page = session.state.value.url
        val address = GoogleTranslate.addressFor(page, language) ?: return false
        liveTab.googleCopy = GoogleCopy(page)
        session.loadInSiteMode(session.isPrivate, address)
        if (!session.isPrivate) scope.launch { translator.noteTarget(language) }
        return true
    }

    /**
     * Shows the page that [session] has Google's copy of: a step back, if that is all there is between them, which finds
     * the page as it was. Otherwise its address is the word of a page, and loads as a link does.
     */
    fun showOriginalOfGoogle(session: EngineSession) {
        val state = session.state.value
        val original = GoogleTranslate.originalOf(state.url) ?: return
        val copy = live.values.firstOrNull { it.session === session }?.googleCopy
        if (state.hasPage && state.canGoBack && copy?.isRightAfterItsPage(state.url) == true) {
            session.goBack()
        } else {
            session.loadInSiteMode(session.isPrivate, original) { loadLink(original, from = null) }
        }
    }

    /**
     * A copy that could not even be asked for leaves nothing on screen, and the page before it is gone, but still the one the
     * engine's history is at. So that is loaded again, and the user told.
     */
    private fun followGoogleCopy(
        tabId: String,
        liveTab: LiveTab,
        page: EngineSessionState,
    ) {
        val copy = liveTab.googleCopy ?: return
        val hasFailed = copy.isStillAt(page.url) && copy.url != null && page.isAwaited && !page.isLoading
        if (copy.isStillAt(page.url) && !hasFailed) return
        liveTab.googleCopy = null
        if (!hasFailed) return
        if (mutableTabs.value.isOnScreen(tabId)) mutableGoogleFailures.tryEmit(Unit)
        scope.launch { liveTab.session.reload() }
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
        val fallback =
            request.link.fallbackUrl
                ?.takeIf { !opened && LinkKind.of(it) == LinkKind.Web }
        // A window that asked to be closed has something to show after all.
        if (fallback != null) {
            live[request.tabId]?.let { if (it.session.state.value.isCloseRequested) it.isPagesWindow = false }
        }
        if (mutablePendingAppLink.value == request) mutablePendingAppLink.value = null
        if (fallback == null) return
        val from = LinkSource(request.tabId, request.pageUrl).sessionFor(fallback)
        live[request.tabId]?.session?.loadInSiteMode(request.isPrivate, fallback) { loadLink(fallback, from) }
    }

    // Layout and the app's lifecycle

    /**
     * The window moved to [tier]. Expanded asks for desktop sites and Compact for mobile ones,
     * from each tab's next navigation, so a fold never reloads a page (ADR 0003). Sites with
     * an override keep it.
     */
    fun onTierChanged(tier: LayoutTier) {
        tierWantsDesktop.value = tier == LayoutTier.Expanded
        applySiteModes()
    }

    /** A page alone on the screen is at [place]: a tab's page has that size before the screen shows it. */
    fun onPagePlace(place: PagePlace) = engine.expectPagesAt(place)

    /**
     * The window has room for two panes, or not. Without it the focused tab of a pair is on screen alone and
     * the other one stays open; the pair is back as soon as there is room again.
     */
    fun onRoomForTwo(hasRoom: Boolean) {
        val state = mutableTabs.value
        if (state.hasRoomForTwo == hasRoom) return
        captureLeaving { mutableTabs.value = state.copy(hasRoomForTwo = hasRoom) }
        syncActiveSession()
    }

    /**
     * The menu's "Desktop site": reloads the active page in the other layout and remembers
     * the choice for its site. Choosing what the tier would pick removes the site's override,
     * so it follows the tier again; anything else overrides it, in Room for a regular tab and
     * in memory for a private one.
     */
    fun toggleDesktopMode() {
        val tab = mutableTabs.value.activeTab ?: return
        val liveTab = live[tab.id] ?: return
        val page = liveTab.session.state.value
        val desktop = !page.desktopMode
        val origin = siteOrigin(page.url)
        liveTab.origin = origin
        liveTab.choice = LayoutChoice(desktop)
        // Reload first: a failed write points the tab back at the tier, for its next page.
        liveTab.session.setDesktopMode(desktop, reload = true)
        if (origin != null) rememberSiteMode(tab.isPrivate || liveTab.session.isPrivate, origin, desktop)
        // Other tabs on the site take the choice from their next navigation.
        applySiteModes(except = tab.id)
    }

    /**
     * The menu's "Dark page": darkens the active page's site or stops, at once and without
     * reloading, and remembers it as [toggleDesktopMode] does. Nothing while the app is light.
     */
    fun toggleDarkPage() {
        val tab = mutableTabs.value.activeTab ?: return
        darkSites.toggle(darkSite.value.origin ?: return, tab.isPrivate)
    }

    /**
     * Takes a fresh picture of the tab on screen, as the tab switcher opens: the one taken when
     * its page settled may be from before it scrolled. Its card, and the hero carrying the page
     * into it, take the picture up when it comes in.
     */
    fun refreshActiveThumbnail() {
        val state = mutableTabs.value
        captureThumbnail(state.stageTabId)
        captureThumbnail(state.pairedTab?.id)
        captureThumbnail(state.floatingOut?.tabId, asShown = true)
    }

    /**
     * The app is about to leave the screen: keeps the page as it was left, to come back to. Its
     * picture has to be taken now, since the page's surface goes with the window, and its
     * scroll position asked for.
     */
    fun onLeaving() {
        mutableStageSession.value?.flushState()
        mutablePairedSession.value?.flushState()
        mutableFloatingSession.value?.flushState()
        refreshActiveThumbnail()
    }

    /**
     * The app left the screen, where Android may end its process: saves the tabs now rather
     * than after the usual delay, then once more for what [onLeaving] asked for. A closed tab is
     * no longer offered by the time the user is back, and its page need not stay open meanwhile.
     */
    fun onBackground() {
        endReopenOffer()
        scope.launch {
            persist()
            delay(LEAVING_GRACE_MS)
            persist()
        }
    }

    /**
     * Android wants memory back, [level] being `onTrimMemory`'s: background tabs close their
     * pages, which is where a browser's memory is, but for as many of the last shown as
     * [MemoryPressure] keeps. Each keeps its history, scroll position, form contents and
     * picture, and opens again from them when it is next shown. So does a closed tab that can come back.
     */
    fun onTrimMemory(level: Int) {
        val pressure = MemoryPressure.of(level) ?: return
        favicons.trimMemory()
        thumbnails.trimMemory()
        closedTabs.toList().forEach { closed -> scope.launch { keepStateOnly(closed) } }
        for ((id, liveTab) in live) {
            val before = liveTab.before?.takeUnless { mayBeInTouch(id, it) } ?: continue
            scope.launch { keepStateOnly(before) }
        }
        scope.launch { suspendBackgroundTabs(pressure.sessionsKept) }
        // The user has it in sight, so it stays for longer than any tab in the background.
        if (pressure.sessionsKept == 0) scope.launch { links.giveMemoryBack() }
    }

    // Sessions

    private class LiveTab(
        val session: EngineSession,
        var job: Job,
    ) {
        /** The page this one took the place of, for as long as this one is open. */
        var before: PageBefore? = null

        /** The site of the last page whose mode was settled. */
        var origin: String? = null

        /** The user's choice, while the reload it started may still redirect to another site. */
        var choice: LayoutChoice? = null

        /** An address was sent to it: until the engine reports that page, the tab only looks blank. */
        var wasAskedToLoad = false

        /**
         * The engine opened it for a page ([openWindow]), so its pages may close it and may be in touch with the
         * one that did. Neither outlives this session, nor the user typing an address of their own.
         */
        var isPagesWindow = false

        /** The page that opened it, while [isPagesWindow]. */
        var openedBy: WeakReference<EngineSession>? = null

        /** Whether this page, or one before it that is still open, [isPagesWindow]. */
        val hasPagesWindow: Boolean get() = isPagesWindow || before?.live?.hasPagesWindow == true

        /** Chooses each page's mode as the engine is about to request it. */
        val navigation = SiteModeNavigation()

        /** It has drawn a page, or came back from the state of one. */
        var hasShownPage = false

        /** The file that is all this tab leads to, which came while it was out of sight, until it can ask. */
        var heldDownload: DownloadRequest? = null

        /** Nothing but an address that has led to no page yet. */
        val isEmpty: Boolean
            get() =
                !hasShownPage && before == null &&
                    session.state.value.run { !hasPainted && !canGoBack && !canGoForward }

        /** The copy that Google was last asked for, until the tab goes on from it. */
        var googleCopy: GoogleCopy? = null

        /** What brings the tab back later: nothing for a new tab page that was never used, which has none before it. */
        fun stateToSave(): String? = if (before == null && session.state.value.isUnused) null else session.saveState()
    }

    /** Google's copy that the page at [before] was left for, itself perhaps one. It is on its way until it has a [url]. */
    private class GoogleCopy(
        private val before: String,
    ) {
        var url: String? = null
            private set

        /** The tab shows [page] now. Any step from the copy, even within it, is one more in the history. */
        fun isStillAt(page: String): Boolean {
            if (url == null && page != before && GoogleTranslate.originalOf(page) != null) url = page
            return page == (url ?: before)
        }

        /** Whether a step back from [page] leads to the original, and not to a copy in another language. */
        fun isRightAfterItsPage(page: String): Boolean = page == url && GoogleTranslate.originalOf(before) == null
    }

    /** A page that another took the place of in its tab ([replacePage]). */
    private class PageBefore(
        /** The tab as it was with this page. */
        val tab: TabModel,
        /** The page, still open but shelved; null once only its [state] is kept, or it is back. */
        var live: LiveTab?,
        /** Its last visit in history. */
        val visit: Visit?,
    ) {
        var state: EngineSessionSnapshot? = null

        /** A page that finished opening here out of sight: a visit only if the user comes back to it. */
        var visited: String? = null
    }

    /** Whether closing tabs can come back, and how the user gets to that. */
    private enum class Returning { Never, OnRequest, Offered }

    /** A regular tab the user closed, with what brings it back. */
    private class ClosedTab(
        var place: ClosedPlace,
        /** Until then its page stays open, and its picture with it. */
        var isOffered: Boolean,
    ) {
        val tab: TabModel get() = place.tab

        /** Its page, still open but shelved, if it had one. */
        var live: LiveTab? = null

        /** What its page is rebuilt from instead, without an open one. */
        var savedState: String? = null

        /** The new tab page that took the place of the last tab. */
        var replacement: String? = null

        /** A page that finished opening after the tab had closed: a visit only if the tab comes back. */
        var visited: String? = null

        var watch: Job? = null
    }

    private class PrivateSnapshot(
        val state: EngineSessionSnapshot,
        /** Of a new tab page that nothing was done with: the engine has a state for those too. */
        val isUnused: Boolean,
    )

    private class LayoutChoice(
        val desktop: Boolean,
        /** Made in the site's settings, so kept even where the tier would choose the same. */
        val isPinned: Boolean = false,
    ) {
        var sawLoading = false
    }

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
                desktopMode = desktopModeFor(tab.isPrivate, siteOrigin(tab.url)),
            )
        adopt(tab, session)
        val snapshot = privateSnapshots.remove(tab.id)
        val saved = pendingStates.remove(tab.id)
        val restored =
            (snapshot != null && session.restore(snapshot.state)) || (saved != null && session.restoreState(saved))
        if (restored && !tab.isBlank) live.getValue(tab.id).hasShownPage = true
        if (!restored && !tab.isBlank) {
            val link = tab.link
            if (link == null) session.loadUrl(tab.url) else session.loadLink(tab.url, link.sessionFor(tab.url))
        }
        return session
    }

    /** Makes [session] the one of [tab], and follows it from now on. */
    private fun adopt(
        tab: TabModel,
        session: EngineSession,
    ): LiveTab {
        val liveTab = LiveTab(session, followed(tab, session))
        live[tab.id] = liveTab
        session.setDesktopModePolicy { navigation -> wantsDesktop(liveTab, tab.isPrivate, navigation) }
        session.setKeepsTabLinks(false)
        session.setOffersLinkPreviews(true)
        session.setOpensWindows(true)
        return liveTab
    }

    private fun followed(
        tab: TabModel,
        session: EngineSession,
    ): Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            follow(tab.id, tab.isPrivate || session.isPrivate, session)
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
            session.state.first { it.isCloseRequested }
            // A window may be there just to open an app, which is not to be cut short.
            mutablePendingAppLink.first { it?.tabId != tabId }
            onCloseRequested(tabId)
        }
        launch(start = CoroutineStart.UNDISPATCHED) {
            session.events.collect { event -> onEvent(tabId, isPrivate, event) }
        }
        if (!isPrivate) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                session.savedStateVersion.drop(1).collect { tabChanged(tabId) }
            }
        }
        launch(start = CoroutineStart.UNDISPATCHED) {
            session.favicon.filterNotNull().collect { favicons.save(it.pageUrl, isPrivate, it.icon) }
        }
        // A picture of each page once it has loaded and painted, while it is on screen.
        launch(start = CoroutineStart.UNDISPATCHED) {
            session.state
                .map { Triple(it.isLoading, it.url, it.hasPainted) }
                .distinctUntilChanged()
                .collectLatest { (loading, _, _) ->
                    if (loading || !mutableTabs.value.isOnScreen(tabId)) return@collectLatest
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
        if (page.hasPainted) live[tabId]?.hasShownPage = true
        live[tabId]?.let { followGoogleCopy(tabId, it, page) }
        followSiteMode(tabId, isPrivate, page)
        val before = mutableTabs.value.find(tabId) ?: return
        if (before.url != page.url || before.title != page.title) {
            mutableTabs.update { state -> state.updating(tabId) { it.copy(url = page.url, title = page.title) } }
            if (!isPrivate) tabChanged(tabId)
            // Its picture is of a page that is gone, and must not stand for one that is still to come.
            if (before.url != page.url && !page.hasPage) {
                scope.launch(start = CoroutineStart.UNDISPATCHED) { thumbnails.remove(tabId) }
            }
        }
        if (isPrivate) return
        val visit = visits[tabId]
        if (visit != null && visit.url == page.url && page.title.isNotBlank() && page.title != visit.title) {
            visit.title = page.title
            val (url, title) = page.url to page.title
            historyWrites.trySend { history.updateTitle(url, title) }
        }
    }

    /**
     * The page in [tabId] closes itself, as a sign-in does once it has told the page that opened it. Only a
     * window that a page opened goes, as Back from its first page would have it: to its opener, if it was showing.
     * No page closes a tab of the user's own.
     */
    private fun onCloseRequested(tabId: String) {
        if (live[tabId]?.isPagesWindow != true) return
        val tab = mutableTabs.value.find(tabId) ?: return
        // Pinned, it is one of those.
        if (tab.isPinned) return
        close(listOf(tab), selectInstead = tab.parentId)
    }

    private fun onEvent(
        tabId: String,
        isPrivate: Boolean,
        event: EngineEvent,
    ) {
        val active = tabId == mutableTabs.value.activeTabId
        // The user may have gone on to the other pane by the time a page answers.
        val onScreen = mutableTabs.value.isOnScreen(tabId)
        when (event) {
            is EngineEvent.OpenInNewTab -> {
                val link = LinkSource(tabId, event.pageUrl)
                val window = event.session
                when {
                    mutableTabs.value.find(tabId) == null -> window?.close()
                    window != null -> openWindow(event.url, window, parentId = tabId, select = active, link)
                    else -> openTab(event.url, isPrivate, parentId = tabId, select = active, link = link)
                }
            }

            // Only a tab on screen may send the user to another app.
            is EngineEvent.ExternalAppLink -> {
                if (onScreen) mutablePendingAppLink.value = AppLinkRequest(tabId, isPrivate, event.link, event.pageUrl)
            }

            is EngineEvent.PageVisited -> {
                val closed = closedTab(tabId)
                if (closed != null) {
                    closed.visited = event.url
                } else if (!isPrivate) {
                    recordVisit(tabId, event.url)
                }
            }

            // Only a tab on screen may ask, so a background page cannot put a dialog over another site.
            is EngineEvent.DownloadRequested -> {
                val liveTab = live[tabId]
                when {
                    liveTab == null -> {
                        event.request.close()
                    }

                    onScreen -> {
                        requestTabsDownload(tabId, liveTab, event.request, isPrivate)
                    }

                    // The tab would stay empty for good. It asks once it is shown.
                    liveTab.isEmpty && liveTab.heldDownload == null -> {
                        liveTab.heldDownload = event.request
                    }

                    else -> {
                        event.request.close()
                    }
                }
            }

            is EngineEvent.LinkTapped -> {
                onLinkTapped(tabId, isPrivate, event.tap)
            }

            is EngineEvent.LongPressed -> {
                if (active) links.offer(tabId, isPrivate, event.hold)
            }

            EngineEvent.ShowToolbarRequested -> {
                Unit
            }

            EngineEvent.PageTapped -> {
                calls.onTap(tabId)
            }

            is EngineEvent.WindowCalled -> {
                onWindowCalled(tabId, event.sentFrom)
            }
        }
    }

    /** Makes [window], which the engine is loading a page's [link] to [url] in, a tab beside that page's. */
    private fun openWindow(
        url: String,
        window: EngineSession,
        parentId: String,
        select: Boolean,
        link: LinkSource,
    ) {
        // Done before it could be shown.
        if (window.state.value.isCloseRequested) return window.close()
        val tab = TabModel(newTabId(), window.isPrivate, url = url, parentId = parentId, link = link)
        // The mode it was made in is its opener's; the engine asks again before it requests the page.
        window.setDesktopMode(desktopModeFor(tab.isPrivate, siteOrigin(url)))
        adopt(tab, window).let {
            it.isPagesWindow = true
            it.openedBy = live[parentId]?.session?.let(::WeakReference)
        }
        captureLeaving { add(tab, select) }
        if (select) syncActiveSession()
        if (!tab.isPrivate) stripChanged()
    }

    /**
     * The window in [tabId] is to come to the front. Only the page that opened it may ask, while it is the one the user
     * is looking at and right after their tap ([WindowCalls]). A window cannot call its page, but closing leads back there.
     */
    private fun onWindowCalled(
        tabId: String,
        sentFrom: String?,
    ) {
        val window = live[tabId]?.takeIf { it.isPagesWindow } ?: return
        val openerId = mutableTabs.value.find(tabId)?.parentId ?: return
        // Another page may have taken its place in the tab.
        val opener = live[openerId]?.session?.takeIf { it === window.openedBy?.get() } ?: return
        if (calls.isFromOpener(openerId, opener.state.value.url, window.session.state.value.url, sentFrom)) {
            mutableWindowCalls.tryEmit(WindowCall(tabId, openerId))
        }
    }

    /** Shows the window of [call], in its pane if it has one, unless the user has gone on from the page that called it. */
    fun showCalledWindow(call: WindowCall) {
        if (mutableTabs.value.activeTabId == call.openerId) selectTab(call.windowId)
    }

    private fun requestDownload(
        request: DownloadRequest,
        isPrivate: Boolean,
    ) {
        askToDownload(request, isPrivate) {}
    }

    private fun askToDownload(
        request: DownloadRequest,
        isPrivate: Boolean,
        onSettled: () -> Unit,
    ) = onDownload(if (isPrivate) request.copy(isPrivate = true) else request, onSettled)

    /**
     * The page of [liveTab], or the address it has led to a file from, asks for [request]. A tab that has nothing else
     * goes once the user has answered, whatever they said: not before, as they would see another site under the question.
     */
    private fun requestTabsDownload(
        tabId: String,
        liveTab: LiveTab,
        request: DownloadRequest,
        isPrivate: Boolean,
    ) {
        // Of a session's first load the engine can tell of the file before it does of the address.
        val url =
            liveTab.session.state.value
                .takeUnless { it.isBlank }
                ?.url
        askToDownload(request, isPrivate) {
            // It may have been sent on to a page meanwhile, or be another tab's by now.
            val isAsItWas = live[tabId] === liveTab && (url == null || liveTab.session.state.value.url == url)
            if (isAsItWas && liveTab.isEmpty) closeEmptied(tabId)
        }
    }

    /**
     * Closes the tab with [tabId], which only led to a file. If it was showing, the tab it came from is back, or else the
     * one shown last. Its download goes on: private browsing, which would end it, stays open on a new tab page.
     */
    private fun closeEmptied(tabId: String) {
        val tab = mutableTabs.value.find(tabId) ?: return
        // The user's own.
        if (tab.isPinned) return
        if (tab.isPrivate && mutableTabs.value.privateTabs.size == 1) {
            val blank = TabModel(newTabId(), isPrivate = true)
            add(blank, select = false)
            // Before the other one's closes: Gecko drops private browsing's cookies with its last session.
            openSessionFor(blank)
        }
        val opener = tab.parentId?.takeIf { mutableTabs.value.find(it) != null }
        close(listOf(tab), selectInstead = opener ?: mutableTabs.value.lastShown(tab.isPrivate, shownOrder, tabId))
    }

    /** The tabs on screen ask for the files that they were led to out of sight. */
    private fun askForHeldDownloads() {
        val state = mutableTabs.value
        for ((id, liveTab) in live.filterKeys(state::isOnScreen)) {
            val request = liveTab.heldDownload ?: continue
            liveTab.heldDownload = null
            requestTabsDownload(id, liveTab, request, isPrivate = state.isPrivate)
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

    /** Publishes the sessions of the pages on screen, opening those with a page to show. */
    private fun syncActiveSession() {
        val state = mutableTabs.value
        val active = state.activeTabId
        // The one with the focus comes last.
        val shown = listOfNotNull(state.pairedTab?.id, state.floatingOut?.tabId, state.stageTabId)
        for (id in shown.sortedBy { it == active }) {
            shownOrder -= id
            shownOrder += id
        }
        links.onShown(active, state.isPrivate)
        calls.onShown(active)
        publishSessions()
        // Last: it may close them.
        askForHeldDownloads()
    }

    private fun publishSessions() {
        val state = mutableTabs.value
        val stage = state.stageTab?.let(::sessionToShow)
        val floating = state.floatingOut?.let { state.find(it.tabId) }?.let(::sessionToShow)
        mutableSession.value = if (state.activeTabId == state.stageTabId) stage else floating
        mutableStageSession.value = stage
        mutablePairedSession.value = state.pairedTab?.let(::sessionToShow)
        mutableFloatingSession.value = floating
    }

    private fun sessionToShow(tab: TabModel): EngineSession? =
        when {
            live[tab.id] != null -> live.getValue(tab.id).session
            !tab.isBlank || tab.id in pendingStates || tab.id in privateSnapshots -> openSessionFor(tab)
            else -> null
        }

    /** Closes [tab]'s session and forgets everything kept for it. */
    private fun release(tab: TabModel) {
        live.remove(tab.id)?.let(::close)
        pendingStates.remove(tab.id)
        privateSnapshots.remove(tab.id)
        visits.remove(tab.id)
        leaveScreen(tab.id)
        forgetPicture(tab)
    }

    private fun close(liveTab: LiveTab) {
        liveTab.job.cancel()
        liveTab.heldDownload?.close()
        liveTab.heldDownload = null
        liveTab.session.close()
        val before = liveTab.before ?: return
        liveTab.before = null
        before.live?.let(::close)
        before.live = null
    }

    /** Nothing on screen or waiting to be saved is of the tab with [id] any more. */
    private fun leaveScreen(id: String) {
        shownOrder.remove(id)
        changedTabs.remove(id)
        links.onTabClosed(id)
        mutablePendingAppLink.update { pending -> pending?.takeUnless { it.tabId == id } }
    }

    // Closed tabs that can come back

    private fun closedTab(id: String): ClosedTab? = closedTabs.lastOrNull { it.tab.id == id }

    /** Keeps what [closed] needs to come back, its page silent from now on. */
    private fun setAside(closed: ClosedTab) {
        val id = closed.tab.id
        leaveScreen(id)
        closed.savedState = pendingStates.remove(id)
        closed.live = live.remove(id)
        closedTabs += closed
        val session = closed.live?.session ?: return
        session.setShelved(true)
        closed.watch =
            scope.launch {
                // Neither the system's media controls nor a camera may go on for a tab that is closed.
                session.state.first { it.media.isActive || it.isCapturing }
                keepStateOnly(closed)
            }
    }

    /** [closedTabs] are others now, or say something else. */
    private fun closedTabsChanged() {
        val last = closedTabs.lastOrNull()
        mutableReopenable.value = last?.tab
        mutableReopenOffer.value = last?.takeIf { it.isOffered }?.tab
    }

    /** Closes the page of [closed], which then comes back from its state, as a suspended tab does. */
    private suspend fun keepStateOnly(closed: ClosedTab) {
        val liveTab = closed.live ?: return
        // Its latest scroll position and form contents, if the engine is quick to tell.
        withTimeoutOrNull(LEAVING_GRACE_MS) { liveTab.session.snapshot() }
        // Brought back, forgotten or done already in the meantime.
        if (closed !in closedTabs || closed.live !== liveTab) return
        closed.savedState = liveTab.stateToSave()
        closed.live = null
        close(liveTab)
        // The page before it is in that state, if there was one.
        closed.place = closed.place.copy(tab = closed.tab.copy(hasPageBefore = false))
        val page = liveTab.session.state.value
        // It may have gone on since it closed.
        if (page.url.isNotEmpty()) {
            closed.place = closed.place.copy(tab = closed.tab.copy(url = page.url, title = page.title))
        }
        // Closed before its first page came: there is nothing to bring back.
        if (closed.savedState == null && closed.tab.isBlank) closedTabs -= closed
        closedTabsChanged()
        // Last, as this may be running in it.
        closed.watch?.cancel()
    }

    /** The last private tab closed: what private browsing kept in memory goes. */
    private fun endPrivateBrowsing() {
        listOf(desktopChoices, darkChoices, cameraChoices, microphoneChoices).forEach { it.endPrivateBrowsing() }
        favicons.clearPrivate()
        links.endPrivateBrowsing()
        translationOffers.endPrivateBrowsing()
    }

    // Suspending background tabs

    /**
     * Suspends every tab that may be, but for the [kept] shown last and the pages that opened those: a sign-in
     * has to find the page it is for, also after a trip to a password manager. A floating tab that is parked counts
     * as shown last, as its handle is there to bring it back at any moment.
     */
    private suspend fun suspendBackgroundTabs(kept: Int) {
        val state = mutableTabs.value
        val floating = listOf(state.isPrivate, !state.isPrivate).mapNotNull { state.floatingOf(it)?.tabId }
        val recent =
            (floating + shownOrder.toList().asReversed())
                .distinct()
                .filter { it in live && !state.isOnScreen(it) }
                .take(kept)
        // Of the tabs that stay for other reasons, maySuspend knows.
        val openers = recent.flatMapTo(mutableSetOf(), ::openersOf)
        val candidates = live.filterKeys { it !in recent && it !in openers && maySuspend(it) }
        if (candidates.isEmpty()) return
        // Side by side: each waits a moment for its page's latest state, and Android may freeze
        // or end the process soon.
        coroutineScope { candidates.forEach { (id, liveTab) -> launch { suspendTab(id, liveTab) } } }
        persist()
    }

    /**
     * Closes [liveTab]'s session, keeping its state for [openSessionFor]. While the engine
     * gathers that state the tab may be shown, close, or start something that must not be cut
     * short, so everything is checked again once it is in; from there on nothing can come between.
     */
    private suspend fun suspendTab(
        id: String,
        liveTab: LiveTab,
    ) {
        val session = liveTab.session
        val snapshot = session.snapshot()
        if (live[id] !== liveTab || !maySuspend(id)) return
        val tab = mutableTabs.value.find(id) ?: return
        val isUnused = isUnused(tab)
        if (tab.isPrivate) {
            // Without a state there is only the address to go back to: better left open.
            if (snapshot == null && !tab.isBlank) return
            if (snapshot != null) privateSnapshots[id] = PrivateSnapshot(snapshot, isUnused)
        } else {
            val saved = liveTab.stateToSave()
            if (saved == null && !tab.isBlank) return
            if (saved != null) pendingStates[id] = saved
            changedTabs += id
        }
        live.remove(id)
        close(liveTab)
        // It is in the tab's own history from here on.
        if (tab.hasPageBefore) mutableTabs.update { it.updating(id) { open -> open.copy(hasPageBefore = false) } }
    }

    /**
     * Whether [id]'s session can close without the user losing anything: never a tab on
     * screen, one with media the system's controls hold or a call, one still loading (a form
     * may be on its way), one waiting for an answer, the one that [keepsPrivateContext], or one that opened
     * a window any of this is true of.
     */
    private fun maySuspend(id: String): Boolean {
        val session = live[id]?.session ?: return false
        val page = session.state.value
        return !mutableTabs.value.isOnScreen(id) &&
            !page.isLoading &&
            !page.media.isActive &&
            !page.isCapturing &&
            session.prompt.value == null &&
            session.permissionRequest.value == null &&
            live[id]?.heldDownload == null &&
            mutablePendingAppLink.value?.tabId != id &&
            id != keepsPrivateContext() &&
            live.keys.none { it != id && openersOf(it).firstOrNull() == id && !maySuspend(it) }
    }

    /** The page that opened the window in tab [id], the one that opened that, and so on. */
    private fun openersOf(id: String): List<String> =
        generateSequence(id) { window ->
            if (live[window]?.hasPagesWindow == true) mutableTabs.value.find(window)?.parentId else null
        }.drop(1).toList()

    /**
     * The private tab whose session stays open for the rest: Gecko forgets private browsing's
     * cookies and sign-ins with its last session, which would sign the user out of every
     * private tab. The active private tab, or the one shown last.
     */
    private fun keepsPrivateContext(): String? {
        val state = mutableTabs.value
        val open = state.privateTabs.map { it.id }.filter { it in live }
        return open.firstOrNull { it == state.activePrivateTabId } ?: open.maxByOrNull { shownOrder.indexOf(it) }
    }

    /**
     * Before a closing private tab's session goes: if it was the last one open and suspended
     * tabs remain, one of them opens first, so their private context never ends in between.
     */
    private fun holdPrivateContext() {
        val state = mutableTabs.value
        if (state.privateTabs.any { it.id in live }) return
        val suspended = state.privateTabs.filter { it.id in privateSnapshots }
        val next = suspended.firstOrNull { it.id == state.activePrivateTabId } ?: suspended.lastOrNull() ?: return
        openSessionFor(next)
    }

    /**
     * After saved tabs are back, the set on screen always has a tab: a new tab page if empty, whose id
     * this returns.
     */
    private fun keepATab(): String? {
        val state = mutableTabs.value
        if (!state.isRestored) return null
        if (state.isPrivate && state.privateTabs.isEmpty()) {
            mutableTabs.update { it.copy(mode = BrowsingMode.Normal, activePrivateTabId = null) }
        }
        if (mutableTabs.value.normalTabs.isEmpty() && !mutableTabs.value.isPrivate) {
            val blank = TabModel(newTabId(), isPrivate = false)
            mutableTabs.update { it.copy(normalTabs = listOf(blank), activeNormalTabId = blank.id) }
            stripChanged()
            return blank.id
        }
        return null
    }

    // Desktop or mobile sites

    /** One kind of per-site choice, written with the others and called [name] if that fails. */
    private fun siteChoices(
        name: String,
        save: suspend (origin: String, choice: Boolean?) -> Unit,
        privateFollowsRegular: Boolean = true,
        onTakenBack: () -> Unit = {},
    ) = SiteChoices(
        privateFollowsRegular = privateFollowsRegular,
        write = { overrideWrites.trySend(it) },
        save = save,
        onSaveFailed = {
            onError("Could not save the site's $name setting", it)
            onTakenBack()
        },
    )

    private fun desktopModeFor(
        isPrivate: Boolean,
        origin: String?,
    ): Boolean = desktopChoices.of(origin, isPrivate) ?: tierWantsDesktop.value

    /** Loads [url] in its site's mode, so a known address never needs a second load. The user's own, but for [load]. */
    private fun EngineSession.loadInSiteMode(
        isPrivate: Boolean,
        url: String,
        load: EngineSession.() -> Unit = { loadUrl(url) },
    ) {
        live.values.firstOrNull { it.session === this }?.let {
            it.choice = null
            it.wasAskedToLoad = true
        }
        setDesktopMode(desktopModeFor(isPrivate, siteOrigin(url)))
        load()
    }

    /**
     * The mode [navigation] is requested in, asked by the engine before it sends the request
     * (ADR 0003). The reload a choice in the menu started, and whatever it is redirected to, keep
     * that choice; a link the user follows meanwhile ends it.
     */
    private fun wantsDesktop(
        liveTab: LiveTab,
        isPrivate: Boolean,
        navigation: EngineNavigation,
    ): Boolean {
        val origin = siteOrigin(navigation.url)
        liveTab.choice?.let { choice ->
            if (origin == liveTab.origin || !navigation.isUserStarted) {
                return liveTab.navigation.hold(navigation.url, choice.desktop)
            }
            liveTab.choice = null
        }
        return liveTab.navigation.decide(navigation, desktopChoices.of(origin, isPrivate), tierWantsDesktop.value)
    }

    /**
     * Before a reload, Back or Forward: the last mode asked for may be that of a link that turned out
     * to be a download, and the engine cannot always tell which page its history leads to.
     */
    private fun pointAtCurrentSite() {
        val tab = mutableTabs.value.activeTab ?: return
        val liveTab = live[tab.id] ?: return
        val page = liveTab.session.state.value
        if (page.isBlank || liveTab.choice != null) return
        liveTab.navigation.reset()
        liveTab.session.setDesktopMode(desktopModeFor(tab.isPrivate, siteOrigin(page.url)))
    }

    /**
     * A site's choice changed in its settings. Every tab takes it from its next navigation, but
     * for the page on screen if it is of the site [reload] names, which reloads if its layout differs.
     * If that leads to another host, a [choice] goes with it; without one, that host's own holds.
     */
    private fun onDesktopChoiceChanged(
        reload: SiteInfo?,
        choice: Boolean?,
    ) {
        val tab = mutableTabs.value.activeTab
        val liveTab = tab?.let { live[it.id] }
        val page = liveTab?.session?.state?.value
        val wanted = reload?.let { desktopModeFor(it.isPrivate, it.origin) }
        val reloads =
            wanted != null && page != null && tab.isPrivate == reload.isPrivate &&
                siteOrigin(page.url) == reload.origin && page.desktopMode != wanted
        if (reloads) {
            liveTab.origin = reload.origin
            liveTab.choice = choice?.let { LayoutChoice(it, isPinned = true) }
            liveTab.navigation.hold(page.url, wanted)
            liveTab.session.setDesktopMode(wanted, reload = true)
        }
        applySiteModes(except = tab?.id.takeIf { reloads })
    }

    /** The page on screen still shows what was cleared, such as a signed-in account. */
    private fun reloadClearedPage(origin: String) {
        val tab = mutableTabs.value.activeTab?.takeIf { !it.isPrivate } ?: return
        val session = live[tab.id]?.session ?: return
        if (siteOrigin(session.state.value.url) == origin) session.reload()
    }

    /**
     * Points a tab's next navigation at its site's mode as it moves between sites, for the ones the
     * engine does not ask about ([wantsDesktop]). The page itself is never reloaded: one that
     * arrived in another layout (from history, or sent on between a site's hosts) keeps it, since
     * reloading could repeat a form or a one-time address, or loop between a site's mobile and
     * desktop hosts.
     *
     * When the reload a choice started lands on another site (`m.` redirecting to `www.`),
     * the choice is remembered for that site too, as the user asked for it there.
     */
    private fun followSiteMode(
        tabId: String,
        isPrivate: Boolean,
        page: EngineSessionState,
    ) {
        val liveTab = live[tabId] ?: return
        if (page.isBlank) return
        val choice = liveTab.choice
        val origin = siteOrigin(page.url)
        if (origin != liveTab.origin) {
            liveTab.origin = origin
            liveTab.choice = null
            if (choice != null && origin != null) {
                if (choice.isPinned) {
                    desktopChoices.set(origin, isPrivate, choice.desktop)
                } else {
                    rememberSiteMode(isPrivate, origin, choice.desktop)
                }
                applySiteModes(except = tabId)
            } else {
                liveTab.session.setDesktopMode(liveTab.navigation.modeFor(origin) ?: desktopModeFor(isPrivate, origin))
            }
            return
        }
        when {
            choice == null -> Unit
            page.isLoading -> choice.sawLoading = true
            choice.sawLoading -> liveTab.choice = null
        }
    }

    /**
     * Points every open tab (but [except]) at its site's current mode for its next
     * navigation. Nothing reloads, unless [correctOverridden]: then a page that opened before
     * its site's override was read reloads in it.
     */
    private fun applySiteModes(
        except: String? = null,
        correctOverridden: Boolean = false,
    ) {
        val tabs = mutableTabs.value
        live.forEach { (id, liveTab) ->
            if (id == except) return@forEach
            liveTab.navigation.reset()
            val isPrivate = tabs.find(id)?.isPrivate ?: liveTab.session.isPrivate
            val page = liveTab.session.state.value
            val origin = siteOrigin(page.url)
            val wanted = desktopModeFor(isPrivate, origin)
            val reload =
                correctOverridden && !page.isBlank && page.desktopMode != wanted &&
                    desktopChoices.of(origin, isPrivate) != null
            liveTab.session.setDesktopMode(wanted, reload)
        }
    }

    /** Records [desktop] for [origin]: an override, or none when it is what the tab would get anyway. */
    private fun rememberSiteMode(
        isPrivate: Boolean,
        origin: String,
        desktop: Boolean,
    ) = desktopChoices.remember(origin, isPrivate, wanted = desktop, otherwise = tierWantsDesktop.value)

    /** Room reported the overrides: they replace the copies in memory, but for changes still being written. */
    private fun onStoredOverrides(rows: List<SiteOverride>) {
        desktopChoices.onStored(rows.choices { it.desktopMode })
        darkChoices.onStored(rows.choices { it.darkPages })
        cameraChoices.onStored(rows.choices { it.camera })
        microphoneChoices.onStored(rows.choices { it.microphone })
        // Pages opened before the first read (a link from another app at launch) may have
        // missed their site's override; they reload in it, early in their first load.
        val firstRead = storedOverridesRead.complete(Unit)
        applySiteModes(correctOverridden = firstRead)
    }

    // Restoring and saving

    private suspend fun restore() {
        var savedGroups = emptyList<TabGroup>()
        val saved =
            try {
                savedGroups =
                    savedTabs.restoreGroups().map { TabGroup(it.id, it.name, it.color, it.isCollapsed) }
                savedTabs.restore()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError("Could not restore tabs", e)
                savedTabsUnread = true
                emptyList()
            }
        // Restored pages open in their site's mode, so the overrides are needed first.
        withTimeoutOrNull(OVERRIDES_READ_TIMEOUT_MS) { storedOverridesRead.await() }
        // Their pictures too: the active one covers its page until the engine has drawn it.
        if (!savedTabsUnread) {
            thumbnails.retainOnly((saved.map { it.id } + mutableTabs.value.normalTabs.map { it.id }).toSet())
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
                    .map {
                        TabModel(
                            id = it.id,
                            isPrivate = false,
                            url = it.url,
                            title = it.title,
                            groupId = it.groupId,
                            isPinned = it.isPinned,
                            // One saved without a state, such as a link opened in the background and never
                            // looked at, no longer says whose address it has.
                            link = LinkSource.Unknown,
                        )
                    }
            val groups = savedGroups + state.normalGroups
            state
                .withTabs(isPrivate = false, (restored + state.normalTabs).tidied(groups), groups)
                .copy(activeNormalTabId = state.activeNormalTabId ?: savedActive, isRestored = true)
        }
        // Before the tab that was open last time opens its session.
        awaitedPage?.let(::showPage)
        awaitedPage = null
        keepATab()
        // The tab the user had last, for one opened meanwhile to lead back to.
        if (openedMeanwhile && savedActive != null) {
            val opened = shownOrder.toList()
            shownOrder.clear()
            shownOrder += savedActive
            shownOrder += opened
        }
        syncActiveSession()
        if (openedMeanwhile) stripChanged()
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
        val groups = state.normalGroups.map { SavedTabGroup(it.id, it.name, it.color, it.isCollapsed, now) }
        persistLock.withLock {
            withContext(NonCancellable) {
                try {
                    when {
                        wholeStrip && !savedTabsUnread -> {
                            savedTabs.replaceAll(all, groups)
                        }

                        wholeStrip -> {
                            groups.forEach { savedTabs.saveGroup(it) }
                            all.forEach { savedTabs.save(it) }
                        }

                        else -> {
                            all.filter { it.id in changed }.forEach { savedTabs.save(it) }
                        }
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
            sessionStateJson = live[id]?.stateToSave() ?: pendingStates[id],
            thumbnailPath = thumbnails.savedPath(id),
            updatedAtEpochMs = now,
            groupId = groupId,
            isPinned = isPinned,
        )
    }

    // Thumbnails

    /**
     * Makes [change] to the tabs and takes a picture of every page that leaves the screen with it, from
     * either pane or a floating tab's window: at once, while the page still has the surface the screen is about to take away.
     */
    private inline fun captureLeaving(change: () -> Unit) {
        val before = mutableTabs.value
        change()
        val after = mutableTabs.value
        listOfNotNull(before.stageTabId, before.pairedTab?.id)
            .filterNot(after::isOnScreen)
            .forEach { captureThumbnail(it) }
        before.floatingOut
            ?.tabId
            ?.takeUnless(after::isOnScreen)
            ?.let { captureThumbnail(it, asShown = true) }
    }

    /** Takes a picture of [tabId]'s page, starting at once so it is still on screen. See [captureThumbnailNow]. */
    private fun captureThumbnail(
        tabId: String?,
        asShown: Boolean = false,
    ) {
        if (tabId == null || live[tabId] == null) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) { captureThumbnailNow(tabId, asShown) }
    }

    /**
     * True if a new picture was kept. [asShown], it is a copy of what is on screen instead of one the engine draws,
     * for which the page can be blank for a moment: a window is still in sight on its way out (ADR 0001).
     */
    private suspend fun captureThumbnailNow(
        tabId: String,
        asShown: Boolean = false,
    ): Boolean {
        val session = live[tabId]?.session ?: return false
        // Until the page paints, the picture kept from last time is the better one.
        if (session.state.value.isBlank || !session.state.value.hasPainted) return false
        val picture =
            withTimeoutOrNull(THUMBNAIL_TIMEOUT_MS) {
                if (asShown) session.captureFrame()?.asThumbnail() else session.captureThumbnail()
            } ?: return false
        // A tab closed for good while its picture was taken keeps nothing, private ones above all.
        val tab = mutableTabs.value.find(tabId) ?: closedTab(tabId)?.tab ?: return false
        if ((live[tabId] ?: closedTab(tabId)?.live)?.session !== session) return false
        thumbnails.save(tabId, tab.isPrivate, picture)
        // The page went while its picture was taken, and with it the picture that was there.
        if (!session.state.value.hasPage) {
            thumbnails.remove(tabId)
            return false
        }
        if (mutableTabs.value.find(tabId) == null && closedTab(tabId)?.isOffered != true) {
            thumbnails.remove(tabId)
            return false
        }
        if (!tab.isPrivate) tabChanged(tabId)
        return true
    }

    private companion object {
        /** How long changes gather before they are saved. */
        const val PERSIST_DELAY_MS = 1_000L

        /** How long the page's last picture and state may take to come in once the app has left. */
        const val LEAVING_GRACE_MS = 300L

        /** How long after a page stops loading its picture is taken, so it has painted. */
        const val THUMBNAIL_SETTLE_MS = 600L
        const val THUMBNAIL_TIMEOUT_MS = 2_000L

        /** How many closed tabs can come back. Their states take little memory, but not none. */
        const val MAX_CLOSED_TABS = 25

        /** How long restoring tabs waits for the site overrides before opening pages without them. */
        const val OVERRIDES_READ_TIMEOUT_MS = 2_000L
    }
}

/** A blank page with none before or after it. */
private val EngineSessionState.isUnused: Boolean get() = isBlank && !canGoBack && !canGoForward

// State transitions, pure.

/**
 * Shows [tab] with the focus, switching to its set: on the stage, or in its window if it floats. Where that has no
 * room, the tab fills the screen instead.
 */
internal fun BrowserTabsState.showing(tab: TabModel): BrowserTabsState {
    val shown = copy(mode = if (tab.isPrivate) BrowsingMode.Private else BrowsingMode.Normal)
    val floating = floatingOf(tab.isPrivate)
    return when {
        floating?.tabId != tab.id -> {
            val left = shown.withFloating(tab.isPrivate, floating?.copy(hasFocus = false))
            if (tab.isPrivate) left.copy(activePrivateTabId = tab.id) else left.copy(activeNormalTabId = tab.id)
        }

        hasRoomToFloat -> {
            shown.withFloating(tab.isPrivate, floating.copy(isParked = false, hasFocus = true))
        }

        else -> {
            shown.fillingWithFloating(tab.isPrivate)
        }
    }
}

/**
 * The regular tab with the page at [url] open, whatever part of it (`#`) either names: of several, the one latest in
 * [shownOrder], then the one its set shows, then the last. Never says anything of private tabs.
 */
internal fun BrowserTabsState.tabShowing(
    url: String,
    shownOrder: List<String>,
): TabModel? {
    val page = url.substringBefore('#')
    return normalTabs
        .filter { it.url.substringBefore('#') == page }
        .withIndex()
        .maxWithOrNull(
            compareBy({ shownOrder.indexOf(it.value.id) }, { it.value.id == activeNormalTabId }, { it.index }),
        )?.value
}

private fun BrowserTabsState.updating(
    id: String,
    transform: (TabModel) -> TabModel,
): BrowserTabsState =
    copy(
        normalTabs = normalTabs.map { if (it.id == id) transform(it) else it },
        privateTabs = privateTabs.map { if (it.id == id) transform(it) else it },
    )

/**
 * The state without [tab], which ends a split view it was in. If it was its set's active tab,
 * [preferred] (when still open), the tab beside it in split view or its [neighborOf] becomes active. A floating
 * [preferred] tab stays in its window, which comes out with the focus, and the tab of the set that was shown last
 * by [shownOrder] takes the stage. No other way leads a floating tab there but being the only one left.
 * Tabs it opened forget it, and a group it was the last of is gone.
 * Without private tabs left, private browsing ends.
 */
internal fun BrowserTabsState.without(
    tab: TabModel,
    preferred: String? = null,
    shownOrder: Collection<String> = emptyList(),
): BrowserTabsState {
    if (floatingOf(tab.isPrivate)?.tabId == tab.id) {
        return withFloating(tab.isPrivate, null).without(tab)
    }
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
    val isActive = tab.id == stageOf(tab.isPrivate)
    val pair = splitOf(tab.isPrivate)
    val split = pair?.takeUnless { tab.id in it }
    val floating = floatingOf(tab.isPrivate)
    val returnsToWindow = isActive && floating != null && preferred == floating.tabId
    // Those that can take the stage, and where the closed one stood among them.
    val others = remaining.filterNot { it.id == floating?.tabId }
    val place = list.take(index).count { it.id != floating?.tabId }
    val nextActive =
        if (!isActive) {
            stageOf(tab.isPrivate)
        } else {
            val beside = pair?.other(tab.id)
            val behind =
                if (returnsToWindow) {
                    beside ?: lastShown(tab.isPrivate, shownOrder, tab.id)
                } else {
                    preferred
                        ?: beside
                }
            behind?.takeIf { id -> others.any { it.id == id } }
                ?: others.neighborOf(place, tab.groupId, groupsOf(tab.isPrivate))?.id
        }
    val left = withTabs(tab.isPrivate, remaining).withSplit(tab.isPrivate, split)
    val next =
        if (tab.isPrivate) {
            left.copy(
                activePrivateTabId = nextActive,
                mode = if (remaining.isEmpty()) BrowsingMode.Normal else mode,
            )
        } else {
            left.copy(activeNormalTabId = nextActive)
        }
    return when {
        floating == null -> next

        // A window never floats over nothing.
        others.isEmpty() -> next.fillingWithFloating(tab.isPrivate)

        returnsToWindow -> next.withFloating(tab.isPrivate, floating.copy(isParked = false, hasFocus = true))

        else -> next
    }
}

/** The picture kept of a page, of a [captureFrame][EngineSession.captureFrame] as large as the screen's. */
private fun Bitmap.asThumbnail(): Bitmap {
    val width = EngineSession.THUMBNAIL_MAX_WIDTH_PX
    return if (this.width <= width) this else scale(width, (height * width / this.width).coerceAtLeast(1))
}

internal fun logBrowserError(
    message: String,
    error: Throwable,
) {
    Log.w("FetchBrowser", message, error)
}
