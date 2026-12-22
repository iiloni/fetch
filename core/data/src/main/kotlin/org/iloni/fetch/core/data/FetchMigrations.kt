package org.iloni.fetch.core.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Every schema migration, oldest first. Their SQL is frozen as written: copy each statement
 * from the exported schema of the version it migrates to, never build it from current code.
 */
internal object FetchMigrations {
    /** Adds the rest of v1's tables; pinned shortcuts are untouched. */
    val MIGRATION_1_2 =
        object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`title` TEXT NOT NULL, `url` TEXT NOT NULL, `folder_name` TEXT, " +
                        "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_url` ON `bookmarks` (`url`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_folder_name` ON `bookmarks` (`folder_name`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `history_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`url` TEXT NOT NULL, `title` TEXT NOT NULL, `visited_at` INTEGER NOT NULL, " +
                        "`visit_count` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_history_entries_url` ON `history_entries` (`url`)")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_history_entries_visited_at` ON `history_entries` (`visited_at`)",
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `site_overrides` (`origin` TEXT NOT NULL, `desktop_mode` INTEGER, " +
                        "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`origin`))",
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `download_records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`system_download_id` INTEGER, `url` TEXT NOT NULL, `file_name` TEXT NOT NULL, " +
                        "`mime_type` TEXT NOT NULL, `destination_uri` TEXT, `total_bytes` INTEGER NOT NULL, " +
                        "`status` TEXT NOT NULL, `created_at` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_download_records_system_download_id` " +
                        "ON `download_records` (`system_download_id`)",
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `saved_tabs` (`id` TEXT NOT NULL, `url` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, `position` INTEGER NOT NULL, `is_active` INTEGER NOT NULL, " +
                        "`session_state_json` TEXT, `thumbnail_path` TEXT, `updated_at` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_saved_tabs_position` ON `saved_tabs` (`position`)")
            }
        }

    /** Adds each site's dark pages choice; overrides stored before have none. */
    val MIGRATION_2_3 =
        object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `site_overrides` ADD COLUMN `dark_pages` INTEGER")
            }
        }

    /** Adds what each site may do with the camera and microphone; sites stored before are asked. */
    val MIGRATION_3_4 =
        object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `site_overrides` ADD COLUMN `camera` INTEGER")
                db.execSQL("ALTER TABLE `site_overrides` ADD COLUMN `microphone` INTEGER")
            }
        }

    /** Adds tab groups; tabs saved before are in none. */
    val MIGRATION_4_5 =
        object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tab_groups` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`color` TEXT NOT NULL, `is_collapsed` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("ALTER TABLE `saved_tabs` ADD COLUMN `group_id` TEXT")
            }
        }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
}
