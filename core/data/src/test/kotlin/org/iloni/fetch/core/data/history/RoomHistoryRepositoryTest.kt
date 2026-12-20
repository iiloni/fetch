package org.iloni.fetch.core.data.history

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.TestClock
import org.iloni.fetch.core.data.testDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoomHistoryRepositoryTest {
    private val database = testDatabase()
    private val clock = TestClock()
    private val repository = RoomHistoryRepository(database.history(), clock)

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun aRevisitUpdatesTheSameEntry() =
        runTest {
            repository.recordVisit("https://example.com/", "Example", visitedAtEpochMs = 1_000L)
            repository.recordVisit("https://example.com/", "", visitedAtEpochMs = 3_000L)

            val entry = repository.entries().first().single()
            assertEquals("Example", entry.title)
            assertEquals(3_000L, entry.visitedAtEpochMs)
            assertEquals(2, entry.visitCount)
        }

    @Test
    fun anOlderVisitNeverMovesTheLatestBack() =
        runTest {
            repository.recordVisit("https://example.com/", "Example", visitedAtEpochMs = 5_000L)
            repository.recordVisit("https://example.com/", "Example Domain", visitedAtEpochMs = 2_000L)

            val entry = repository.entries().first().single()
            assertEquals(5_000L, entry.visitedAtEpochMs)
            assertEquals("Example Domain", entry.title)
        }

    @Test
    fun visitsWithoutATimeUseTheClock() =
        runTest {
            clock.now = 42_000L
            repository.recordVisit("https://example.com/", "Example")

            assertEquals(
                42_000L,
                repository
                    .entries()
                    .first()
                    .single()
                    .visitedAtEpochMs,
            )
        }

    @Test
    fun entriesAreMostRecentFirstAndLimited() =
        runTest {
            repository.recordVisit("https://a.example/", "A", 1_000L)
            repository.recordVisit("https://b.example/", "B", 3_000L)
            repository.recordVisit("https://c.example/", "C", 2_000L)

            assertEquals(listOf("B", "C", "A"), repository.entries().first().map { it.title })
            assertEquals(listOf("B", "C"), repository.entries(limit = 2).first().map { it.title })
        }

    @Test
    fun searchMatchesTitleOrUrl() =
        runTest {
            repository.recordVisit("https://kotlinlang.org/", "Kotlin", 1_000L)
            repository.recordVisit("https://www.mozilla.org/", "Internet for people", 2_000L)
            repository.recordVisit("https://example.com/kotlin-tips", "Tips", 3_000L)

            assertEquals(listOf("Tips", "Kotlin"), repository.entries("KOTLIN").first().map { it.title })
            assertEquals(listOf("Internet for people"), repository.entries("people").first().map { it.title })
        }

    @Test
    fun lateTitlesReplaceTheRecordedOne() =
        runTest {
            repository.recordVisit("https://example.com/", "", 1_000L)
            repository.updateTitle("https://example.com/", "  Example Domain ")
            repository.updateTitle("https://example.com/", " ")

            assertEquals(
                "Example Domain",
                repository
                    .entries()
                    .first()
                    .single()
                    .title,
            )
        }

    @Test
    fun deletingAndClearing() =
        runTest {
            repository.recordVisit("https://a.example/", "A", 1_000L)
            repository.recordVisit("https://b.example/", "B", 2_000L)
            repository.recordVisit("https://c.example/", "C", 3_000L)
            repository.recordVisit("https://d.example/", "D", 4_000L)

            repository.delete(
                repository
                    .entries()
                    .first()
                    .first { it.title == "B" }
                    .id,
            )
            assertEquals(listOf("D", "C", "A"), repository.entries().first().map { it.title })

            repository.clearSince(3_000L)
            assertEquals(listOf("A"), repository.entries().first().map { it.title })

            repository.clearAll()
            assertTrue(repository.entries().first().isEmpty())
        }
}
