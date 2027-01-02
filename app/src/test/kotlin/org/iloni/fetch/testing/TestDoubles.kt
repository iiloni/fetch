package org.iloni.fetch.testing

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.iloni.fetch.AppContainer
import org.iloni.fetch.FetchApplication
import org.iloni.fetch.appicon.AppIcon
import org.iloni.fetch.appicon.LauncherEntries
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.FaviconStore
import org.iloni.fetch.browser.TabThumbnailStore
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.settings.BarButtons
import org.iloni.fetch.core.data.settings.BarForm
import org.iloni.fetch.core.data.settings.BarGestures
import org.iloni.fetch.core.data.settings.BrowserSettings
import org.iloni.fetch.core.data.settings.CollapseStrategy
import org.iloni.fetch.core.data.settings.CompactBarStyle
import org.iloni.fetch.core.data.settings.ExpandedBarStyle
import org.iloni.fetch.core.data.settings.FloatedPageChoice
import org.iloni.fetch.core.data.settings.FloatingSide
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.data.settings.PreviewExpansion
import org.iloni.fetch.core.data.settings.SearchEngine
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.settings.TrackingProtectionLevel
import org.iloni.fetch.core.data.settings.TranslationOfferSettings
import org.iloni.fetch.core.data.settings.TranslationService
import org.iloni.fetch.core.data.settings.UrlPillSide
import org.iloni.fetch.core.data.settings.VideoControlsMode
import org.iloni.fetch.core.data.sites.SiteOverride
import org.iloni.fetch.core.data.sites.SiteOverrideRepository
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.data.tabs.SavedTabGroup
import org.iloni.fetch.core.data.tabs.SavedTabRepository
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.DownloadRequest
import org.iloni.fetch.core.engine.testing.FakeBrowserEngine
import org.iloni.fetch.downloads.FakeDownloadStorage
import org.iloni.fetch.downloads.FakeSystemDownloadManager
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.downloads.InMemoryDownloadRepository
import org.iloni.fetch.downloads.TestFileTypes
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.iloni.fetch.updates.UpdateClient
import org.iloni.fetch.updates.UpdateException
import org.iloni.fetch.updates.UpdateProblem
import java.io.File
import java.nio.file.Files

/** Settings in memory, readable at once by the test. */
class FakeSettingsRepository(
    initial: BrowserSettings = BrowserSettings(),
) : SettingsRepository {
    val current = MutableStateFlow(initial)

    /** Holds back writes of the bar's buttons until it completes. */
    var barButtonsGate: CompletableDeferred<Unit>? = null

    override val settings: Flow<BrowserSettings> = current

    override suspend fun setCollapseStrategy(strategy: CollapseStrategy) {
        current.update { it.copy(collapseStrategy = strategy) }
    }

    override suspend fun setUrlPillSide(side: UrlPillSide) {
        current.update { it.copy(urlPillSide = side) }
    }

    override suspend fun setSearchEngine(engine: SearchEngine) {
        current.update { it.copy(searchEngineId = engine.id) }
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        current.update { it.copy(themeMode = mode) }
    }

    override suspend fun setTrackingProtectionLevel(level: TrackingProtectionLevel) {
        current.update { it.copy(trackingProtectionLevel = level) }
    }

    override suspend fun setPreferLiveBlur(enabled: Boolean) {
        current.update { it.copy(preferLiveBlur = enabled) }
    }

    override suspend fun setExpandOnlyOnTap(enabled: Boolean) {
        current.update { it.copy(expandOnlyOnTap = enabled) }
    }

    override suspend fun setPinnedTabsAsIcons(enabled: Boolean) {
        current.update { it.copy(pinnedTabsAsIcons = enabled) }
    }

    override suspend fun setDarkPages(enabled: Boolean) {
        current.update { it.copy(darkPages = enabled) }
    }

    override suspend fun setPureBlack(enabled: Boolean) {
        current.update { it.copy(pureBlack = enabled) }
    }

    override suspend fun setSiteTint(enabled: Boolean) {
        current.update { it.copy(siteTint = enabled) }
    }

    override suspend fun setLinkPreviews(mode: LinkPreviewMode) {
        current.update { it.copy(linkPreviews = mode) }
    }

    override suspend fun setPreviewExpansion(expansion: PreviewExpansion) {
        current.update { it.copy(previewExpansion = expansion) }
    }

    override suspend fun setVideoControls(mode: VideoControlsMode) {
        current.update { it.copy(videoControls = mode) }
    }

    override suspend fun setTranslationService(service: TranslationService) {
        current.update { it.copy(translationService = service) }
    }

    override suspend fun setFloatedPage(choice: FloatedPageChoice) {
        current.update { it.copy(floatedPage = choice) }
    }

    override suspend fun setFloatingSide(side: FloatingSide) {
        current.update { it.copy(floatingSide = side) }
    }

    override suspend fun setDeveloperMode(enabled: Boolean) {
        current.update { it.copy(developerMode = enabled) }
    }

    override suspend fun setDevConsoleEnabled(enabled: Boolean) {
        current.update { it.copy(devConsoleEnabled = enabled) }
    }

    override suspend fun setExpandedBarStyle(style: ExpandedBarStyle) {
        current.update { it.copy(expandedBarStyle = style) }
    }

    override suspend fun setCompactBarStyle(style: CompactBarStyle) {
        current.update { it.copy(compactBarStyle = style) }
    }

    override suspend fun setBarButtons(
        form: BarForm,
        buttons: BarButtons,
    ) {
        barButtonsGate?.await()
        current.update {
            val custom = it.customBarButtons - form
            it.copy(customBarButtons = if (buttons == form.defaultButtons) custom else custom + (form to buttons))
        }
    }

    override suspend fun changeGestures(change: (BarGestures) -> BarGestures) {
        current.update { it.copy(gestures = change(it.gestures)) }
    }

    override suspend fun changeTranslationOffers(change: (TranslationOfferSettings) -> TranslationOfferSettings) {
        current.update { it.copy(translationOffers = change(it.translationOffers)) }
    }
}

/** The app on [FakeBrowserEngine], for tests that launch `MainActivity`. */
class TestFetchApplication : FetchApplication() {
    val engine = FakeBrowserEngine()

    // Offline: whatever channel a test runs on, the self-updater never reaches GitHub.
    override fun createContainer(): AppContainer =
        AppContainer(this, updateClientFactory = ::OfflineUpdateClient) {
            engine
        }
}

/** An [UpdateClient] with no connection. */
class OfflineUpdateClient : UpdateClient {
    override fun text(
        url: String,
        maxBytes: Int,
    ): String = throw UpdateException(UpdateProblem.Network, "offline")

    override fun download(
        url: String,
        destination: File,
        maxBytes: Long,
        onProgress: (bytes: Long) -> Unit,
    ): Unit = throw UpdateException(UpdateProblem.Network, "offline")
}

/**
 * Saved tabs in memory. [writes] keeps each write's tabs, so a test can check that no private
 * tab was ever among them.
 */
class FakeSavedTabRepository(
    initial: List<SavedTab> = emptyList(),
) : SavedTabRepository {
    val state = MutableStateFlow(initial)
    val writes = mutableListOf<List<SavedTab>>()
    var restores = 0
        private set

    /** Thrown by [restore] instead of reading, like a database that cannot be opened. */
    var restoreFailure: Exception? = null

    override fun tabs(): Flow<List<SavedTab>> = state

    override suspend fun restore(): List<SavedTab> {
        restores++
        restoreFailure?.let { throw it }
        return state.value
    }

    val groups = MutableStateFlow(emptyList<SavedTabGroup>())

    /** Each write's groups, as [writes] has its tabs. */
    val groupWrites = mutableListOf<List<SavedTabGroup>>()

    override fun groups(): Flow<List<SavedTabGroup>> = groups

    override suspend fun restoreGroups(): List<SavedTabGroup> = groups.value

    override suspend fun saveGroup(group: SavedTabGroup) {
        groupWrites += listOf(group)
        groups.update { all -> all.filterNot { it.id == group.id } + group }
    }

    override suspend fun replaceAll(
        tabs: List<SavedTab>,
        groups: List<SavedTabGroup>,
    ) {
        require(tabs.count { it.isActive } <= 1)
        require(tabs.all { tab -> tab.groupId == null || groups.any { it.id == tab.groupId } })
        writes += tabs
        groupWrites += groups
        this.groups.value = groups
        state.value = tabs.mapIndexed { index, tab -> tab.copy(position = index) }
    }

    override suspend fun save(tab: SavedTab) {
        writes += listOf(tab)
        val others =
            state.value.filterNot { it.id == tab.id }.map {
                if (tab.isActive) {
                    it.copy(
                        isActive = false,
                    )
                } else {
                    it
                }
            }
        state.value = (others + tab).sortedBy { it.position }
    }

    override suspend fun remove(id: String) {
        state.value = state.value.filterNot { it.id == id }
    }

    override suspend fun clear() {
        state.value = emptyList()
        groups.value = emptyList()
    }
}

/**
 * Site overrides in memory. [writes] keeps every call that would reach the disk, so a test
 * can check that a private tab never made one; [failWrites] makes them throw. [readDelayMs]
 * holds back the first read of [overrides], like a database still opening.
 */
class MemorySiteOverrideRepository(
    initial: Map<String, Boolean> = emptyMap(),
    private val readDelayMs: Long = 0,
) : SiteOverrideRepository {
    val state = MutableStateFlow(initial.map { (origin, desktop) -> SiteOverride(origin, desktop, 0) })
    val writes = mutableListOf<Pair<String, Boolean?>>()
    var failWrites: Exception? = null

    /** The stored desktop choice per origin. */
    val desktopModes: Map<String, Boolean>
        get() = state.value.mapNotNull { row -> row.desktopMode?.let { row.origin to it } }.toMap()

    override fun overrides(): Flow<List<SiteOverride>> =
        flow {
            delay(readDelayMs)
            emitAll(state)
        }

    override fun override(origin: String): Flow<SiteOverride?> =
        state.map { rows ->
            rows.firstOrNull {
                it.origin ==
                    origin
            }
        }

    override suspend fun setDesktopMode(
        origin: String,
        desktopMode: Boolean?,
    ) {
        writes += origin to desktopMode
        failWrites?.let { throw it }
        change(origin) { it.copy(desktopMode = desktopMode) }
    }

    /** Every [setDarkPages] call, as [writes] has the desktop ones. */
    val darkWrites = mutableListOf<Pair<String, Boolean?>>()

    override suspend fun setDarkPages(
        origin: String,
        darkPages: Boolean?,
    ) {
        darkWrites += origin to darkPages
        failWrites?.let { throw it }
        change(origin) { it.copy(darkPages = darkPages) }
    }

    /** Every [setCamera] and [setMicrophone] call, as [writes] has the desktop ones. */
    val captureWrites = mutableListOf<Pair<String, Boolean?>>()

    override suspend fun setCamera(
        origin: String,
        allowed: Boolean?,
    ) {
        captureWrites += origin to allowed
        failWrites?.let { throw it }
        change(origin) { it.copy(camera = allowed) }
    }

    override suspend fun setMicrophone(
        origin: String,
        allowed: Boolean?,
    ) {
        captureWrites += origin to allowed
        failWrites?.let { throw it }
        change(origin) { it.copy(microphone = allowed) }
    }

    private fun change(
        origin: String,
        change: (SiteOverride) -> SiteOverride,
    ) {
        val (before, others) = state.value.partition { it.origin == origin }
        val after = change(before.firstOrNull() ?: SiteOverride(origin, desktopMode = null, updatedAtEpochMs = 0))
        val isEmpty = listOf(after.desktopMode, after.darkPages, after.camera, after.microphone).all { it == null }
        state.value = if (isEmpty) others else listOf(after) + others
    }

    override suspend fun clear(origin: String) {
        state.update { rows -> rows.filterNot { it.origin == origin } }
    }

    override suspend fun clearAll() {
        state.value = emptyList()
    }
}

/** A [BrowserController] on fakes, with its thumbnails in a fresh temporary directory. */
fun testBrowserController(
    engine: BrowserEngine,
    scope: CoroutineScope,
    savedTabs: SavedTabRepository = FakeSavedTabRepository(),
    history: HistoryRepository = FakeHistoryRepository(),
    // Reads its files at once: restoring waits for them, and must not resume on another thread.
    thumbnails: TabThumbnailStore = TabThumbnailStore(temporaryDirectory(), io = Dispatchers.Unconfined),
    favicons: FaviconStore = FaviconStore(temporaryDirectory(), io = Dispatchers.Unconfined),
    siteOverrides: SiteOverrideRepository = MemorySiteOverrideRepository(),
    onError: (String, Throwable) -> Unit = { message, error -> throw AssertionError(message, error) },
    onDownload: (DownloadRequest, onSettled: () -> Unit) -> Unit = { _, _ -> },
    darkPages: Flow<Boolean> = flowOf(false),
    isAppDark: StateFlow<Boolean> = MutableStateFlow(true),
    uptime: () -> Long = SystemClock::elapsedRealtime,
): BrowserController =
    BrowserController(
        engine = engine,
        savedTabs = savedTabs,
        history = history,
        siteOverrides = siteOverrides,
        thumbnails = thumbnails,
        favicons = favicons,
        scope = scope,
        onError = onError,
        onDownload = onDownload,
        darkPages = darkPages,
        isAppDark = isAppDark,
        uptime = uptime,
    )

/**
 * Downloads on fakes: the Downloads folder, the system's download manager and the list in memory,
 * with [system] and [repository] exposed for the test to set states and records.
 */
fun testDownloadManager(
    scope: CoroutineScope,
    system: FakeSystemDownloadManager = FakeSystemDownloadManager(),
    repository: InMemoryDownloadRepository = InMemoryDownloadRepository(),
): FetchDownloadManager =
    FetchDownloadManager(
        storage = FakeDownloadStorage(),
        system = system,
        repository = repository,
        scope = scope,
        io = Dispatchers.Main.immediate,
        types = TestFileTypes,
    )

fun temporaryDirectory(): File = Files.createTempDirectory("fetch-test").toFile().apply { deleteOnExit() }

/**
 * The launcher's entries in memory, [default] being the one the manifest enables. They are set one
 * at a time, as Android does before 13; write number [failAtWrite] throws instead.
 */
internal class FakeLauncherEntries(
    private val default: AppIcon,
    var failAtWrite: Int = 0,
) : LauncherEntries {
    val states = mutableMapOf<AppIcon, Int>()
    var writes = 0
        private set

    /** The fewest entries the launcher ever had. */
    var fewestShown = 1
        private set

    val shown: List<AppIcon>
        get() =
            AppIcon.entries.filter {
                when (state(it)) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                    PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> it == default
                    else -> false
                }
            }

    override fun state(icon: AppIcon): Int = states[icon] ?: PackageManager.COMPONENT_ENABLED_STATE_DEFAULT

    override fun set(states: List<Pair<AppIcon, Int>>) {
        for ((icon, state) in states) {
            if (++writes == failAtWrite) throw SecurityException("refused")
            this.states[icon] = state
            fewestShown = minOf(fewestShown, shown.size)
        }
    }
}

/** A site's icon in one [color]. */
fun solidIcon(color: Int): Bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
