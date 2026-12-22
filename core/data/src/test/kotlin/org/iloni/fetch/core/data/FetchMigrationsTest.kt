package org.iloni.fetch.core.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.bookmarks.RoomBookmarkRepository
import org.iloni.fetch.core.data.shortcuts.RoomShortcutRepository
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
    fun roomOpensAMigratedDatabase() =
        runTest {
            helper.createDatabase(DB_NAME, 1).use { db ->
                db.execSQL(
                    "INSERT INTO pinned_shortcuts (title, url, position, created_at) " +
                        "VALUES ('Example', 'https://example.com/', 0, 1000)",
                )
            }

            val database =
                Room
                    .databaseBuilder(ApplicationProvider.getApplicationContext(), FetchDatabase::class.java, DB_NAME)
                    .addMigrations(*FetchMigrations.ALL)
                    .build()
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
