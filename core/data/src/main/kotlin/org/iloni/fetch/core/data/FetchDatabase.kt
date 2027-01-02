package org.iloni.fetch.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import org.iloni.fetch.core.data.bookmarks.BookmarkDao
import org.iloni.fetch.core.data.bookmarks.BookmarkEntity
import org.iloni.fetch.core.data.bookmarks.BookmarkFolderEntity
import org.iloni.fetch.core.data.downloads.DownloadRecordDao
import org.iloni.fetch.core.data.downloads.DownloadRecordEntity
import org.iloni.fetch.core.data.history.HistoryDao
import org.iloni.fetch.core.data.history.HistoryEntryEntity
import org.iloni.fetch.core.data.shortcuts.PinnedShortcutDao
import org.iloni.fetch.core.data.shortcuts.PinnedShortcutEntity
import org.iloni.fetch.core.data.sites.SiteOverrideDao
import org.iloni.fetch.core.data.sites.SiteOverrideEntity
import org.iloni.fetch.core.data.tabs.SavedTabDao
import org.iloni.fetch.core.data.tabs.SavedTabEntity
import org.iloni.fetch.core.data.tabs.TabGroupEntity

/**
 * The app's one local database. Schemas are exported to `core/data/schemas`; every
 * version bump needs a migration in [FetchMigrations] and a test against the exported schema.
 *
 * Version 2 holds every table v1 needs, so the feature epics add none (spec: Data). Version 3
 * adds a site's dark pages choice to its overrides, version 4 its camera and microphone ones, version 5 tab groups,
 * version 6 nested bookmark folders, version 7 pinned tabs, and version 8 the order of bookmarks and their folders.
 */
@Database(
    entities = [
        PinnedShortcutEntity::class,
        BookmarkFolderEntity::class,
        BookmarkEntity::class,
        HistoryEntryEntity::class,
        SiteOverrideEntity::class,
        DownloadRecordEntity::class,
        SavedTabEntity::class,
        TabGroupEntity::class,
    ],
    version = 8,
    exportSchema = true,
)
internal abstract class FetchDatabase : RoomDatabase() {
    abstract fun pinnedShortcuts(): PinnedShortcutDao

    abstract fun bookmarks(): BookmarkDao

    abstract fun history(): HistoryDao

    abstract fun siteOverrides(): SiteOverrideDao

    abstract fun downloads(): DownloadRecordDao

    abstract fun savedTabs(): SavedTabDao

    companion object {
        const val FILE_NAME = "fetch.db"

        fun open(context: Context): FetchDatabase =
            Room
                .databaseBuilder(context.applicationContext, FetchDatabase::class.java, FILE_NAME)
                .addMigrations(*FetchMigrations.ALL)
                .build()

        fun inMemory(context: Context): FetchDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, FetchDatabase::class.java).build()
    }
}
