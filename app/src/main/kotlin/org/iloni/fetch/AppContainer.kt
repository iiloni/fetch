package org.iloni.fetch

import android.content.Context
import androidx.annotation.StringRes
import org.iloni.fetch.core.data.DataModule
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.downloads.DownloadRepository
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.data.sites.SiteOverrideRepository
import org.iloni.fetch.core.data.tabs.SavedTabRepository
import org.iloni.fetch.core.engine.BrowserEngine
import org.iloni.fetch.core.engine.gecko.GeckoBrowserEngine

/**
 * The app's object graph, wired by hand (ADR 0001: no DI framework). One instance lives in
 * [FetchApplication]. Everything is lazy, so launching the app starts neither the engine
 * nor the database until a screen needs them.
 */
class AppContainer(
    context: Context,
) {
    private val appContext = context.applicationContext

    val engine: BrowserEngine by lazy { GeckoBrowserEngine(appContext) }

    private val data by lazy { DataModule.create(appContext) }
    val shortcuts: ShortcutRepository get() = data.shortcuts
    val settings: SettingsRepository get() = data.settings
    val bookmarks: BookmarkRepository get() = data.bookmarks
    val history: HistoryRepository get() = data.history
    val siteOverrides: SiteOverrideRepository get() = data.siteOverrides
    val downloads: DownloadRepository get() = data.downloads
    val savedTabs: SavedTabRepository get() = data.savedTabs

    val channel: ReleaseChannel = ReleaseChannel.fromFlavor(BuildConfig.FLAVOR)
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
