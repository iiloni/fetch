package org.iloni.fetch.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import org.iloni.fetch.core.data.settings.DataStoreSettingsRepository
import org.iloni.fetch.core.data.settings.SettingsRepository
import org.iloni.fetch.core.data.shortcuts.RoomShortcutRepository
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository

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
        fun create(context: Context): DataModule {
            val app = context.applicationContext
            return DataModule(
                database = FetchDatabase.open(app),
                preferences = PreferenceDataStoreFactory.create { app.preferencesDataStoreFile("settings") },
            )
        }
    }
}
