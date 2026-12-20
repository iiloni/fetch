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
import org.iloni.fetch.core.data.settings.DataStoreSettingsRepository
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.shortcuts.RoomShortcutRepository
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import java.io.File

/**
 * Builds the data layer's repositories. The app holds exactly one instance (`AppContainer`):
 * Room and DataStore each allow a single open instance per file.
 */
class DataModule private constructor(
    private val database: FetchDatabase,
    private val preferences: DataStore<Preferences>,
) {
    val shortcuts: ShortcutRepository by lazy { RoomShortcutRepository(database.pinnedShortcuts()) }
    val settings: SettingsRepository by lazy { DataStoreSettingsRepository(preferences) }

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
            )
        }
    }
}
