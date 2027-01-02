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

    /**
     * Gives bookmark folders a table of their own, so they can nest, where each bookmark had the name of
     * its one folder. Every distinct name becomes a folder at the top level, exactly as stored: names that
     * differ in case or spaces were folders of their own, and stay so. Bookmarks keep their ids.
     */
    val MIGRATION_5_6 =
        object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bookmark_folders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, `parent_id` INTEGER, `created_at` INTEGER NOT NULL, " +
                        "`updated_at` INTEGER NOT NULL, FOREIGN KEY(`parent_id`) REFERENCES `bookmark_folders`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE NO ACTION )",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_bookmark_folders_parent_id` ON `bookmark_folders` (`parent_id`)",
                )
                db.execSQL(
                    "INSERT INTO `bookmark_folders` (`name`, `parent_id`, `created_at`, `updated_at`) " +
                        "SELECT `folder_name`, NULL, MIN(`created_at`), MAX(`updated_at`) FROM `bookmarks` " +
                        "WHERE `folder_name` IS NOT NULL GROUP BY `folder_name` ORDER BY `folder_name`",
                )

                // SQLite cannot add a foreign key to a table, nor drop a column before Android 14's version.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bookmarks_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`title` TEXT NOT NULL, `url` TEXT NOT NULL, `folder_id` INTEGER, " +
                        "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`folder_id`) REFERENCES `bookmark_folders`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE NO ACTION )",
                )
                db.execSQL(
                    "INSERT INTO `bookmarks_new` (`id`, `title`, `url`, `folder_id`, `created_at`, `updated_at`) " +
                        "SELECT b.`id`, b.`title`, b.`url`, f.`id`, b.`created_at`, b.`updated_at` " +
                        "FROM `bookmarks` AS b LEFT JOIN `bookmark_folders` AS f ON f.`name` = b.`folder_name`",
                )
                db.execSQL("DROP TABLE `bookmarks`")
                db.execSQL("ALTER TABLE `bookmarks_new` RENAME TO `bookmarks`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_url` ON `bookmarks` (`url`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_folder_id` ON `bookmarks` (`folder_id`)")
            }
        }

    /** Adds which tabs are pinned; none saved before is. */
    val MIGRATION_6_7 =
        object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `saved_tabs` ADD COLUMN `is_pinned` INTEGER NOT NULL DEFAULT 0")
            }
        }

    /**
     * Gives bookmarks and their folders an order of their own, starting with the one they were shown in until
     * then: by name, ignoring case, and by id for those of one name.
     */
    val MIGRATION_7_8 =
        object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `bookmark_folders` ADD COLUMN `position` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `position` INTEGER NOT NULL DEFAULT 0")
                db.placeByName("SELECT `id`, `parent_id`, `name` FROM `bookmark_folders`", "bookmark_folders")
                db.placeByName("SELECT `id`, `folder_id`, `title` FROM `bookmarks`", "bookmarks")
            }

            /** Not in SQL, whose NOCASE only knows the letters of ASCII: `Ä` and `ä` would part. */
            private fun SupportSQLiteDatabase.placeByName(
                rows: String,
                table: String,
            ) {
                class Row(
                    val id: Long,
                    val parent: Long?,
                    val name: String,
                )
                val all =
                    query(rows).use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) {
                                val parent = if (cursor.isNull(1)) null else cursor.getLong(1)
                                add(Row(cursor.getLong(0), parent, cursor.getString(2)))
                            }
                        }
                    }
                compileStatement("UPDATE `$table` SET `position` = ? WHERE `id` = ?").use { update ->
                    for (beside in all.groupBy { it.parent }.values) {
                        beside
                            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Row::name).thenBy { it.id })
                            .forEachIndexed { position, row ->
                                update.bindLong(1, position.toLong())
                                update.bindLong(2, row.id)
                                update.executeUpdateDelete()
                            }
                    }
                }
            }
        }

    val ALL: Array<Migration> =
        arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
}
