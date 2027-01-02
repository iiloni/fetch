package org.iloni.fetch.core.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.bookmarks.BookmarkOrder
import org.iloni.fetch.core.data.bookmarks.RoomBookmarkRepository
import org.iloni.fetch.core.data.shortcuts.RoomShortcutRepository
import org.iloni.fetch.core.data.tabs.RoomSavedTabRepository
import org.iloni.fetch.core.data.tabs.SavedTab
import org.iloni.fetch.core.data.tabs.SavedTabGroup
import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FetchMigrationsTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), FetchDatabase::class.java)

    @Test
    fun version1To2MatchesTheExportedSchemaAndKeepsShortcuts() {
        helper.createDatabase(DB_NAME, 1).use { db ->
            db.execSQL(
                "INSERT INTO pinned_shortcuts (title, url, position, created_at) " +
                    "VALUES ('Example', 'https://example.com/', 0, 1000)",
            )
        }

        // Validates every table, column and index against 2.json.
        helper.runMigrationsAndValidate(DB_NAME, 2, true, FetchMigrations.MIGRATION_1_2).use { db ->
            db.query("SELECT title, url, position, created_at FROM pinned_shortcuts").use { cursor ->
                assertEquals(1, cursor.count)
                cursor.moveToFirst()
                assertEquals("Example", cursor.getString(0))
                assertEquals("https://example.com/", cursor.getString(1))
                assertEquals(0, cursor.getInt(2))
                assertEquals(1000L, cursor.getLong(3))
            }
            db.query("SELECT COUNT(*) FROM bookmarks").use { cursor ->
                cursor.moveToFirst()
                assertEquals(0, cursor.getInt(0))
            }
        }
    }

    @Test
    fun version2To3KeepsSiteOverridesWithoutADarkPagesChoice() {
        helper.createDatabase(DB_NAME, 2).use { db ->
            db.execSQL(
                "INSERT INTO site_overrides (origin, desktop_mode, updated_at) VALUES ('https://example.com', 1, 1000)",
            )
        }

        // Validates every table, column and index against 3.json.
        helper.runMigrationsAndValidate(DB_NAME, 3, true, FetchMigrations.MIGRATION_2_3).use { db ->
            db.query("SELECT origin, desktop_mode, updated_at, dark_pages FROM site_overrides").use { cursor ->
                assertEquals(1, cursor.count)
                cursor.moveToFirst()
                assertEquals("https://example.com", cursor.getString(0))
                assertEquals(1, cursor.getInt(1))
                assertEquals(1000L, cursor.getLong(2))
                assertTrue(cursor.isNull(3))
            }
        }
    }

    @Test
    fun version3To4KeepsSiteOverridesAndAsksForCameraAndMicrophone() {
        helper.createDatabase(DB_NAME, 3).use { db ->
            db.execSQL(
                "INSERT INTO site_overrides (origin, desktop_mode, updated_at, dark_pages) " +
                    "VALUES ('https://example.com', NULL, 1000, 0)",
            )
        }

        // Validates every table, column and index against 4.json.
        helper.runMigrationsAndValidate(DB_NAME, 4, true, FetchMigrations.MIGRATION_3_4).use { db ->
            db
                .query("SELECT origin, desktop_mode, updated_at, dark_pages, camera, microphone FROM site_overrides")
                .use { cursor ->
                    assertEquals(1, cursor.count)
                    cursor.moveToFirst()
                    assertEquals("https://example.com", cursor.getString(0))
                    assertTrue(cursor.isNull(1))
                    assertEquals(1000L, cursor.getLong(2))
                    assertEquals(0, cursor.getInt(3))
                    assertTrue(cursor.isNull(4))
                    assertTrue(cursor.isNull(5))
                }
        }
    }

    @Test
    fun version4To5KeepsSavedTabsOutsideAnyGroup() {
        helper.createDatabase(DB_NAME, 4).use { db ->
            db.execSQL(
                "INSERT INTO saved_tabs (id, url, title, position, is_active, session_state_json, thumbnail_path, " +
                    "updated_at) VALUES ('a', 'https://a.example/', 'A', 0, 0, NULL, NULL, 1000), " +
                    "('b', 'https://b.example/', 'B', 1, 1, '{\"history\":[]}', '/cache/b', 2000)",
            )
        }

        // Validates every table, column and index against 5.json.
        helper.runMigrationsAndValidate(DB_NAME, 5, true, FetchMigrations.MIGRATION_4_5).use { db ->
            db
                .query(
                    "SELECT id, url, title, position, is_active, session_state_json, thumbnail_path, updated_at, " +
                        "group_id FROM saved_tabs ORDER BY position",
                ).use { cursor ->
                    assertEquals(2, cursor.count)
                    cursor.moveToFirst()
                    assertEquals("a", cursor.getString(0))
                    assertTrue(cursor.isNull(8))
                    cursor.moveToNext()
                    assertEquals("b", cursor.getString(0))
                    assertEquals("https://b.example/", cursor.getString(1))
                    assertEquals("B", cursor.getString(2))
                    assertEquals(1, cursor.getInt(3))
                    assertEquals(1, cursor.getInt(4))
                    assertEquals("{\"history\":[]}", cursor.getString(5))
                    assertEquals("/cache/b", cursor.getString(6))
                    assertEquals(2000L, cursor.getLong(7))
                    assertTrue(cursor.isNull(8))
                }
            db.query("SELECT COUNT(*) FROM tab_groups").use { cursor ->
                cursor.moveToFirst()
                assertEquals(0, cursor.getInt(0))
            }
        }
    }

    @Test
    fun version5To6KeepsEveryBookmarkInItsFolder() {
        // Names no two of which may be taken for each other, nor lost: `''` and `'   '` are not null.
        val names =
            listOf(
                null,
                "Work",
                "work",
                "WORK",
                "Work ",
                " Work",
                "",
                "   ",
                "A  B",
                "A B",
                "\u00a0",
                "It's %_\\",
                "日本語",
            )
        helper.createDatabase(DB_NAME, 5).use { db ->
            // Two in each folder, and ids with gaps, as after deletions.
            (names + names).forEachIndexed { index, name ->
                db.execSQL(
                    "INSERT INTO bookmarks (id, title, url, folder_name, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
                    arrayOf<Any?>(
                        10L + index * 3,
                        "Page $index",
                        "https://$index.example/",
                        name,
                        1000L + index,
                        2000L + index,
                    ),
                )
            }
        }

        // Validates every table, column, index and foreign key against 6.json.
        helper.runMigrationsAndValidate(DB_NAME, 6, true, FetchMigrations.MIGRATION_5_6).use { db ->
            db
                .query(
                    "SELECT b.id, b.title, b.url, f.name, b.created_at, b.updated_at, b.folder_id IS NULL " +
                        "FROM bookmarks b LEFT JOIN bookmark_folders f ON f.id = b.folder_id ORDER BY b.id",
                ).use { cursor ->
                    assertEquals(names.size * 2, cursor.count)
                    (names + names).forEachIndexed { index, name ->
                        cursor.moveToNext()
                        assertEquals(10L + index * 3, cursor.getLong(0))
                        assertEquals("Page $index", cursor.getString(1))
                        assertEquals("https://$index.example/", cursor.getString(2))
                        assertEquals(name, cursor.getString(3))
                        assertEquals(1000L + index, cursor.getLong(4))
                        assertEquals(2000L + index, cursor.getLong(5))
                        assertEquals(name == null, cursor.getInt(6) == 1)
                    }
                }
            db.query("SELECT name, parent_id, created_at, updated_at FROM bookmark_folders").use { cursor ->
                val folders = mutableListOf<String>()
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0)
                    folders += name
                    assertTrue(cursor.isNull(1))
                    // As old as its first bookmark, and changed with its last.
                    assertEquals(1000L + names.indexOf(name), cursor.getLong(2))
                    assertEquals(2000L + names.size + names.indexOf(name), cursor.getLong(3))
                }
                assertEquals(names.filterNotNull().sorted(), folders.sorted())
            }
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        }
    }

    @Test
    fun version6To7KeepsSavedTabsAndGroupsWithNoTabPinned() =
        runTest {
            helper.createDatabase(DB_NAME, 6).use { db ->
                db.execSQL(
                    "INSERT INTO tab_groups (id, name, color, is_collapsed, updated_at) " +
                        "VALUES ('g', 'Work', 'Teal', 1, 500)",
                )
                db.execSQL(
                    "INSERT INTO saved_tabs (id, url, title, position, is_active, session_state_json, " +
                        "thumbnail_path, updated_at, group_id) VALUES " +
                        "('c', 'https://c.example/', 'It''s C', 2, 0, NULL, NULL, 3000, NULL), " +
                        "('a', 'https://a.example/', 'A', 0, 0, NULL, '/cache/a', 1000, 'g'), " +
                        "('b', 'https://b.example/?q=1', '', 1, 1, '{\"history\":[\"日本語\"]}', '/cache/b', 2000, 'g')",
                )
            }

            // Validates every table, column, default and index against 7.json.
            helper.runMigrationsAndValidate(DB_NAME, 7, true, FetchMigrations.MIGRATION_6_7).use { db ->
                db.query("SELECT COUNT(*) FROM saved_tabs WHERE is_pinned = 0").use { cursor ->
                    cursor.moveToFirst()
                    assertEquals(3, cursor.getInt(0))
                }
            }

            val database = openWithEveryMigration()
            try {
                val tabs = RoomSavedTabRepository(database.savedTabs())
                val a = SavedTab("a", "https://a.example/", "A", 0, false, null, "/cache/a", 1000, "g")
                val b =
                    SavedTab(
                        id = "b",
                        url = "https://b.example/?q=1",
                        title = "",
                        position = 1,
                        isActive = true,
                        sessionStateJson = "{\"history\":[\"日本語\"]}",
                        thumbnailPath = "/cache/b",
                        updatedAtEpochMs = 2000,
                        groupId = "g",
                    )
                val c = SavedTab("c", "https://c.example/", "It's C", 2, false, null, null, 3000)
                assertEquals(listOf(a, b, c), tabs.restore())
                val group = SavedTabGroup("g", "Work", TabGroupColor.Teal, isCollapsed = true, updatedAtEpochMs = 500)
                assertEquals(listOf(group), tabs.restoreGroups())

                // What was migrated can be pinned like any other.
                tabs.replaceAll(listOf(c.copy(isPinned = true), a, b), listOf(group))
                assertEquals(
                    listOf("c" to true, "a" to false, "b" to false),
                    tabs.restore().map { it.id to it.isPinned },
                )
            } finally {
                database.close()
            }
        }

    @Test
    fun version7To8KeepsTheOrderThatBookmarksWereShownIn() =
        runTest {
            helper.createDatabase(DB_NAME, 7).use { db ->
                db.execSQL(
                    "INSERT INTO bookmark_folders (id, name, parent_id, created_at, updated_at) VALUES " +
                        "(1, 'work', NULL, 1, 1), (2, 'Home', NULL, 1, 1), (3, 'Zulu', 1, 1, 1), " +
                        "(4, 'alpha', 1, 1, 1), (5, 'Home', NULL, 1, 1)",
                )
                db.execSQL(
                    "INSERT INTO bookmarks (id, title, url, folder_id, created_at, updated_at) VALUES " +
                        "(1, 'ärger', 'https://1.example/', NULL, 1, 2), " +
                        "(2, 'beta', 'https://2.example/', NULL, 1, 2), " +
                        "(3, 'Ähre', 'https://3.example/', NULL, 1, 2), " +
                        "(4, 'Alpha', 'https://4.example/', NULL, 1, 2), " +
                        "(5, 'It''s', 'https://5.example/', 1, 1, 2), (6, '', 'https://6.example/', 1, 1, 2)",
                )
            }

            // Validates every table, column, default and index against 8.json.
            helper.runMigrationsAndValidate(DB_NAME, 8, true, FetchMigrations.MIGRATION_7_8).close()

            val database = openWithEveryMigration()
            try {
                val bookmarks = RoomBookmarkRepository(database.bookmarks())
                val tree = bookmarks.tree().first()
                assertEquals(listOf(2L, 5L, 1L), tree.foldersIn(null).map { it.id })
                assertEquals(listOf("alpha", "Zulu"), tree.foldersIn(1).map { it.name })
                assertEquals(listOf("Alpha", "beta", "Ähre", "ärger"), tree.bookmarksIn(null).map { it.title })
                assertEquals(listOf("", "It's"), tree.bookmarksIn(1).map { it.title })
                // As sorting by name still has it.
                val byName = tree.sorted(BookmarkOrder.Name)
                for (folderId in listOf(null, 1L)) {
                    assertEquals(byName.foldersIn(folderId), tree.foldersIn(folderId))
                    assertEquals(byName.bookmarksIn(folderId), tree.bookmarksIn(folderId))
                }
                assertTrue(tree.bookmarks.all { it.updatedAtEpochMs == 2L })

                bookmarks.add("Aardvark", "https://new.example/")
                assertEquals(
                    "Aardvark",
                    bookmarks
                        .tree()
                        .first()
                        .bookmarksIn(null)
                        .last()
                        .title,
                )
            } finally {
                database.close()
            }
        }

    @Test
    fun bookmarksFromVersion2SurviveEveryLaterMigration() =
        runTest {
            helper.createDatabase(DB_NAME, 1).use { db ->
                db.execSQL(
                    "INSERT INTO pinned_shortcuts (title, url, position, created_at) " +
                        "VALUES ('Example', 'https://example.com/', 0, 1000)",
                )
            }
            helper.runMigrationsAndValidate(DB_NAME, 2, true, FetchMigrations.MIGRATION_1_2).use { db ->
                db.execSQL(
                    "INSERT INTO bookmarks (title, url, folder_name, created_at, updated_at) VALUES " +
                        "('Loose', 'https://loose.example/', NULL, 1, 1), " +
                        "('Filed', 'https://filed.example/', 'Work', 2, 2), " +
                        "('Also filed', 'https://also.example/', 'work', 3, 3)",
                )
            }

            val database = openWithEveryMigration()
            try {
                val bookmarks = RoomBookmarkRepository(database.bookmarks())
                val tree = bookmarks.tree().first()
                assertEquals(
                    mapOf("Loose" to null, "Filed" to "Work", "Also filed" to "work"),
                    tree.bookmarks.associate { it.title to tree.folder(it.folderId)?.name },
                )
                // Ids go on from the ones already there, and folders work as new ones do.
                val work = tree.folders.single { it.name == "Work" }.id
                val lower = tree.folders.single { it.name == "work" }.id
                assertTrue(bookmarks.add("New", "https://new.example/", work) > tree.bookmarks.maxOf { it.id })
                assertTrue(bookmarks.updateFolder(lower, "work", work))
                bookmarks.deleteFolder(work)
                assertEquals(
                    listOf("Loose"),
                    bookmarks
                        .tree()
                        .first()
                        .bookmarks
                        .map { it.title },
                )
                val shortcuts = RoomShortcutRepository(database.pinnedShortcuts()).shortcuts().first()
                assertEquals(listOf("https://example.com/"), shortcuts.map { it.url })
            } finally {
                database.close()
            }
        }

    private fun openWithEveryMigration(): FetchDatabase =
        Room
            .databaseBuilder(ApplicationProvider.getApplicationContext(), FetchDatabase::class.java, DB_NAME)
            .addMigrations(*FetchMigrations.ALL)
            .build()

    @Test
    fun roomOpensAMigratedDatabase() =
        runTest {
            helper.createDatabase(DB_NAME, 1).use { db ->
                db.execSQL(
                    "INSERT INTO pinned_shortcuts (title, url, position, created_at) " +
                        "VALUES ('Example', 'https://example.com/', 0, 1000)",
                )
            }

            val database = openWithEveryMigration()
            try {
                val shortcuts = RoomShortcutRepository(database.pinnedShortcuts()).shortcuts().first()
                assertEquals(listOf("https://example.com/"), shortcuts.map { it.url })

                val bookmarks = RoomBookmarkRepository(database.bookmarks(), clock = { 2_000L })
                bookmarks.add("Kotlin", "https://kotlinlang.org/")
                assertEquals(listOf("Kotlin"), bookmarks.bookmarks().first().map { it.title })
            } finally {
                database.close()
            }
        }

    private companion object {
        const val DB_NAME = "migration-test.db"
    }
}
