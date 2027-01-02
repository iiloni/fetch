package org.iloni.fetch

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.iloni.fetch.ai.AiClient
import org.iloni.fetch.ai.HttpAiClient
import org.iloni.fetch.appicon.AppIcons
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.FaviconStore
import org.iloni.fetch.browser.TabThumbnailStore
import org.iloni.fetch.browser.shortcutIconOrigins
import org.iloni.fetch.core.data.DataModule
import org.iloni.fetch.core.data.ai.AiRepository
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.downloads.DownloadRepository
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.settings.ThemeMode
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.data.sites.SiteOverrideRepository
import org.iloni.fetch.core.data.tabs.SavedTabRepository
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.extensions.ExtensionManager
import org.iloni.fetch.core.engine.gecko.GeckoBrowserEngine
import org.iloni.fetch.downloads.AndroidSystemDownloadManager
import org.iloni.fetch.downloads.DownloadNotifications
import org.iloni.fetch.downloads.DownloadStorage
import org.iloni.fetch.downloads.FetchDownloadManager
import org.iloni.fetch.downloads.MediaStoreDownloads
import org.iloni.fetch.downloads.SystemDownloadManager
import org.iloni.fetch.images.ImageActions
import org.iloni.fetch.images.ImageHandover
import org.iloni.fetch.images.copyImage
import org.iloni.fetch.media.MediaPlaybackTracker
import org.iloni.fetch.media.MediaSessionBridge
import org.iloni.fetch.summary.PageSummaries
import org.iloni.fetch.ui.ThemeChoice
import org.iloni.fetch.ui.library.BrowsingDataCleaner
import org.iloni.fetch.ui.library.LibraryRepositories
import org.iloni.fetch.ui.settings.AboutInfo
import org.iloni.fetch.updates.AndroidPackageInspector
import org.iloni.fetch.updates.AndroidUpdateInstaller
import org.iloni.fetch.updates.AppUpdater
import org.iloni.fetch.updates.HttpUpdateClient
import org.iloni.fetch.updates.SharedPreferencesUpdateStore
import org.iloni.fetch.updates.UpdateClient
import java.io.File

/**
 * The app's object graph, wired by hand (ADR 0001: no DI framework). One instance lives in
 * [FetchApplication]. Everything is lazy, so launching the app starts neither the engine
 * nor the database until a screen needs them.
 *
 * [engineFactory] lets tests run the whole app on a fake engine; GeckoView allows one
 * runtime per process, and tests never start it. [systemDownloadsFactory] does the same for
 * Android's `DownloadManager`, [downloadStorageFactory] for the public Downloads folder, and
 * [updateClientFactory] for the self-updater's network and [aiClientFactory] for the AI providers'.
 */
class AppContainer(
    context: Context,
    systemDownloadsFactory: (Context) -> SystemDownloadManager = ::AndroidSystemDownloadManager,
    downloadStorageFactory: (Context) -> DownloadStorage = { MediaStoreDownloads(it) },
    private val updateClientFactory: () -> UpdateClient = ::HttpUpdateClient,
    private val aiClientFactory: () -> AiClient = { HttpAiClient() },
    engineFactory: (Context) -> BrowserEngine = { GeckoBrowserEngine(it) },
) {
    private val appContext = context.applicationContext

    /** Work that lives as long as the app, such as following settings into the engine. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The engine, following the settings it knows of (`EngineSettingsBinding.kt`) live from its creation. */
    val engine: BrowserEngine by lazy {
        engineFactory(appContext).also { engine ->
            appScope.bindTrackingProtection(settings.settings, engine)
            appScope.bindDarkPages(settings.settings, isAppDark, engine)
            appScope.bindLinkPreviews(settings.settings, engine)
            appScope.bindDevConsole(settings.settings, engine)
        }
    }

    /** uBlock Origin's install and status (ADR 0004), for the ad blocker banner and Settings. */
    val extensions: ExtensionManager get() = engine.extensions

    private val data by lazy { DataModule.create(appContext) }

    /**
     * The browser's tabs above any activity, so recreating one never reloads a page. Regular
     * tabs are saved in Room and their pictures in the cache; reading them back starts no
     * engine work until a tab with a page is shown. Regular tabs' per-site desktop and dark
     * page choices are kept in Room; private tabs' only in memory. Downloads its pages ask for go to
     * [downloadManager], whose private entries end with private browsing.
     */
    val browser: BrowserController get() = lazyBrowser.value

    private val lazyBrowser =
        lazy {
            BrowserController(
                engine = engine,
                savedTabs = savedTabs,
                history = history,
                siteOverrides = siteOverrides,
                thumbnails = TabThumbnailStore(File(appContext.cacheDir, "tab_thumbnails")),
                favicons = favicons,
                scope = appScope,
                darkPages = settings.settings.map { it.darkPages },
                isAppDark = isAppDark,
                onDownload = { request, onSettled -> downloadManager.request(request, onSettled) },
            ).also { controller ->
                appScope.launch {
                    controller.tabs
                        .map { it.privateTabs.isEmpty() }
                        .distinctUntilChanged()
                        .drop(1)
                        .filter { it }
                        .collect {
                            downloadManager.forgetPrivate()
                            downloadNotifications.forgetPrivate()
                            images.forgetPrivate()
                        }
                }
            }
        }

    /**
     * Android's `onTrimMemory`: background tabs give their memory back
     * ([BrowserController.onTrimMemory]). Never what first opens the browser.
     */
    fun onTrimMemory(level: Int) {
        if (lazyBrowser.isInitialized()) browser.onTrimMemory(level)
    }

    /** Sites' icons: regular browsing's in the cache, private browsing's in memory alone. */
    private val favicons by lazy {
        FaviconStore(
            File(appContext.cacheDir, "favicons"),
            pinned = { shortcuts.shortcuts().first().flatMap { shortcutIconOrigins(it.url) } },
        )
    }

    /**
     * Downloads into the public Downloads folder, and the Downloads list (spec: Downloads).
     * Mount `DownloadPromptHost` over the browser to confirm them; `DownloadsSheet` shows the list.
     */
    val downloadManager: FetchDownloadManager by lazy {
        FetchDownloadManager(
            storage = downloadStorageFactory(appContext),
            system = systemDownloadsFactory(appContext),
            repository = downloads,
            scope = appScope,
        ).also { manager -> appScope.launch { manager.refresh() } }
    }

    /** Pictures on their way to other apps, by the clipboard or a share. */
    private val imageHandover by lazy { ImageHandover(appContext) }

    /** Saves, copies and shares the images held in pages (spec: Images). */
    val images: ImageActions by lazy {
        appScope.launch { imageHandover.tidy() }
        ImageActions(
            scope = appScope,
            handover = imageHandover,
            copy = { copyImage(appContext, it) },
            onDownload = { downloadManager.request(it) },
        )
    }

    /** The downloads' notifications, and the service that keeps them running (spec: Downloads). */
    val downloadNotifications: DownloadNotifications by lazy {
        DownloadNotifications(appContext, appScope, downloadManager)
    }

    /** The tab whose media the controls are for, the system's and the bar's alike (spec: Media). */
    val mediaTracker: MediaPlaybackTracker by lazy { MediaPlaybackTracker(appScope, browser.session) }

    /** The system's media controls and audio focus for the tab playing media (spec: Media). */
    val media: MediaSessionBridge by lazy { MediaSessionBridge(appContext, appScope, mediaTracker) }

    val shortcuts: ShortcutRepository get() = data.shortcuts
    val settings: SettingsRepository get() = data.settings
    val bookmarks: BookmarkRepository get() = data.bookmarks
    val history: HistoryRepository get() = data.history
    val siteOverrides: SiteOverrideRepository get() = data.siteOverrides
    val downloads: DownloadRepository get() = data.downloads
    val savedTabs: SavedTabRepository get() = data.savedTabs
    val ai: AiRepository get() = data.ai

    /** The AI providers' network (spec: AI). */
    val aiClient: AiClient by lazy { aiClientFactory() }

    /** Summaries of pages, each only when the user asks for it (spec: AI). */
    val summaries: PageSummaries by lazy { PageSummaries(appScope, browser.tabs, ai, aiClient) }

    /**
     * The menu's Bookmarks and History sheets. Clearing everything also clears the engine's
     * site data, which starts the engine only when the user asks for it. Clearing history takes
     * the sites' icons with it, but for the regular tabs still open and the shortcuts.
     */
    val library: LibraryRepositories by lazy {
        LibraryRepositories(
            bookmarks = bookmarks,
            history = history,
            cleaner =
                BrowsingDataCleaner(
                    history,
                    siteOverrides,
                    downloads,
                    clearFavicons = {
                        favicons.clear(
                            keepFor =
                                browser.tabs.value.normalTabs
                                    .map { it.url },
                        )
                    },
                    forgetClosedTabs = { browser.forgetClosedTabs() },
                    clearImages = { images.clear() },
                    onCleared = { browser.siteData.refresh() },
                ) { engine.clearBrowsingData() },
        )
    }

    /**
     * The Theme and Pure black settings, read from when the first screen asks for them, and null
     * until they have been read. The read starts before the first frame, which it usually beats.
     */
    val theme: StateFlow<ThemeChoice?> by lazy {
        settings.settings
            .map { ThemeChoice(it.themeMode, it.pureBlack) }
            .distinctUntilChanged()
            .stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /** The Theme setting alone, from [theme]. */
    val themeMode: StateFlow<ThemeMode?> by lazy {
        theme.map { it?.mode }.stateIn(appScope, SharingStarted.Eagerly, theme.value?.mode)
    }

    private val systemDark = MutableStateFlow(appContext.resources.configuration.isNight)

    /** Whether Fetch draws dark now, by the Theme setting and the device's mode: Dark web pages only runs then. */
    val isAppDark: StateFlow<Boolean> by lazy {
        appDark(themeMode, systemDark).stateIn(appScope, SharingStarted.Eagerly, false)
    }

    /** The activity's configuration, as it starts and with each change, which it handles itself. */
    fun onConfigurationChanged(configuration: Configuration) {
        systemDark.value = configuration.isNight
        engine.setDeviceTheme(configuration.isNight)
    }

    val channel: ReleaseChannel = ReleaseChannel.fromFlavor(BuildConfig.FLAVOR)

    /** The app icon on the home screen, which the new tab page and the splash show too. */
    val appIcons: AppIcons by lazy { AppIcons(appContext, channel) }

    /** What Settings' About section shows. */
    val about: AboutInfo
        get() =
            AboutInfo(
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE.toLong(),
                channel = channel,
                engine = engine.info,
            )

    /**
     * The self-updater (ADR 0005): on stable and preview, the channel's GitHub Releases, checked
     * at launch at most daily and on request from Settings; on dev, never.
     */
    val updater: AppUpdater by lazy {
        AppUpdater(
            channel = channel,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            directory = File(appContext.cacheDir, AndroidUpdateInstaller.DIRECTORY),
            client = updateClientFactory(),
            packages = AndroidPackageInspector(appContext),
            store = SharedPreferencesUpdateStore(appContext),
            scope = appScope,
        )
    }
}

private val Configuration.isNight: Boolean
    get() = uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** The build's release channel (`dev`, `preview` or `stable` flavor). */
enum class ReleaseChannel(
    /** The label shown on non-stable builds; stable shows none. */
    @param:StringRes val labelRes: Int?,
) {
    Dev(R.string.channel_dev),
    Preview(R.string.channel_preview),
    Stable(null),
    ;

    companion object {
        fun fromFlavor(flavor: String): ReleaseChannel =
            entries.firstOrNull { it.name.equals(flavor, ignoreCase = true) }
                ?: error("Unknown release channel flavor: $flavor")
    }
}
