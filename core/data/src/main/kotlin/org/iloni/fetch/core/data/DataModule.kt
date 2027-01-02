package org.iloni.fetch.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.iloni.fetch.core.data.ai.AiRepository
import org.iloni.fetch.core.data.ai.DataStoreAiRepository
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.bookmarks.RoomBookmarkRepository
import org.iloni.fetch.core.data.downloads.DownloadRepository
import org.iloni.fetch.core.data.downloads.RoomDownloadRepository
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.history.RoomHistoryRepository
import org.iloni.fetch.core.data.settings.DataStoreSettingsRepository
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.shortcuts.RoomShortcutRepository
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.data.sites.RoomSiteOverrideRepository
import org.iloni.fetch.core.data.sites.SiteOverrideRepository
import org.iloni.fetch.core.data.tabs.RoomSavedTabRepository
import org.iloni.fetch.core.data.tabs.SavedTabRepository
import java.io.File

/**
 * Builds the data layer's repositories. The app holds exactly one instance (`AppContainer`):
 * Room and DataStore each allow a single open instance per file.
 */
class DataModule private constructor(
    private val database: FetchDatabase,
    private val preferences: DataStore<Preferences>,
    private val aiPreferences: DataStore<Preferences>,
) {
    val shortcuts: ShortcutRepository by lazy { RoomShortcutRepository(database.pinnedShortcuts()) }
    val settings: SettingsRepository by lazy { DataStoreSettingsRepository(preferences) }
    val bookmarks: BookmarkRepository by lazy { RoomBookmarkRepository(database.bookmarks()) }
    val history: HistoryRepository by lazy { RoomHistoryRepository(database.history()) }
    val siteOverrides: SiteOverrideRepository by lazy { RoomSiteOverrideRepository(database.siteOverrides()) }
    val downloads: DownloadRepository by lazy { RoomDownloadRepository(database.downloads()) }
    val savedTabs: SavedTabRepository by lazy { RoomSavedTabRepository(database.savedTabs()) }
    val ai: AiRepository by lazy { DataStoreAiRepository(aiPreferences) }

    companion object {
        /** A damaged settings file is replaced with defaults instead of failing every read. */
        internal fun settingsStore(
            scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            file: () -> File,
        ): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = file,
            )

        fun create(context: Context): DataModule {
            val app = context.applicationContext
            return DataModule(
                database = FetchDatabase.open(app),
                preferences = settingsStore { app.preferencesDataStoreFile("settings") },
                aiPreferences = settingsStore { app.preferencesDataStoreFile("ai") },
            )
        }
    }
}
