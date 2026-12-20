package org.iloni.fetch.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import org.iloni.fetch.core.data.shortcuts.PinnedShortcutDao
import org.iloni.fetch.core.data.shortcuts.PinnedShortcutEntity

/**
 * The app's one local database. Schemas are exported to `core/data/schemas`; every
 * version bump needs a migration and a test against the exported schema.
 */
@Database(entities = [PinnedShortcutEntity::class], version = 1, exportSchema = true)
internal abstract class FetchDatabase : RoomDatabase() {
    abstract fun pinnedShortcuts(): PinnedShortcutDao

    companion object {
        const val FILE_NAME = "fetch.db"

        fun open(context: Context): FetchDatabase =
            Room.databaseBuilder(context.applicationContext, FetchDatabase::class.java, FILE_NAME).build()

        fun inMemory(context: Context): FetchDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, FetchDatabase::class.java).build()
    }
}
