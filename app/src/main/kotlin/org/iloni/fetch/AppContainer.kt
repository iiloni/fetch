package org.iloni.fetch

import android.content.Context
import androidx.annotation.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.TabThumbnailStore
import org.iloni.fetch.core.data.DataModule
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.downloads.DownloadRepository
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.data.sites.SiteOverrideRepository
import org.iloni.fetch.core.data.tabs.SavedTabRepository
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.extensions.ExtensionManager
import org.iloni.fetch.core.engine.gecko.GeckoBrowserEngine
import org.iloni.fetch.ui.library.BrowsingDataCleaner
import org.iloni.fetch.ui.library.LibraryRepositories
import java.io.File

/**
 * The app's object graph, wired by hand (ADR 0001: no DI framework). One instance lives in
 * [FetchApplication]. Everything is lazy, so launching the app starts neither the engine
 * nor the database until a screen needs them.
 *
 * [engineFactory] lets tests run the whole app on a fake engine; GeckoView allows one
 * runtime per process, and tests never start it.
 */
class AppContainer(
    context: Context,
    engineFactory: (Context) -> BrowserEngine = { GeckoBrowserEngine(it) },
) {
    private val appContext = context.applicationContext

    /** Work that lives as long as the app, such as following settings into the engine. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The engine, following the Tracking Protection setting live from its creation. */
    val engine: BrowserEngine by lazy {
        engineFactory(appContext).also { engine -> appScope.bindTrackingProtection(settings.settings, engine) }
    }

    /** uBlock Origin's install and status (ADR 0004), for the ad blocker banner and Settings. */
    val extensions: ExtensionManager get() = engine.extensions

    private val data by lazy { DataModule.create(appContext) }

    /**
     * The browser's tabs above any activity, so recreating one never reloads a page. Regular
     * tabs are saved in Room and their pictures in the cache; reading them back starts no
     * engine work until a tab with a page is shown. Regular tabs' per-site desktop choices are
     * kept in Room; private tabs' only in memory.
     */
    val browser: BrowserController by lazy {
        BrowserController(
            engine = engine,
            savedTabs = savedTabs,
            history = history,
            siteOverrides = siteOverrides,
            thumbnails = TabThumbnailStore(File(appContext.cacheDir, "tab_thumbnails")),
            scope = appScope,
        )
    }

    val shortcuts: ShortcutRepository get() = data.shortcuts
    val settings: SettingsRepository get() = data.settings
    val bookmarks: BookmarkRepository get() = data.bookmarks
    val history: HistoryRepository get() = data.history
    val siteOverrides: SiteOverrideRepository get() = data.siteOverrides
    val downloads: DownloadRepository get() = data.downloads
    val savedTabs: SavedTabRepository get() = data.savedTabs

    /**
     * The menu's Bookmarks and History sheets. Clearing everything also clears the engine's
     * site data, which starts the engine only when the user asks for it.
     */
    val library: LibraryRepositories by lazy {
        LibraryRepositories(
            bookmarks = bookmarks,
            history = history,
            cleaner = BrowsingDataCleaner(history, siteOverrides, downloads) { engine.clearBrowsingData() },
        )
    }

    val channel: ReleaseChannel = ReleaseChannel.fromFlavor(BuildConfig.FLAVOR)

    /** Milestone tooling (the debug panel) shows in dev and debug builds only. */
    val showDebugTools: Boolean = BuildConfig.DEBUG || channel == ReleaseChannel.Dev
}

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
