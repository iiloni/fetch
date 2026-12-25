package org.iloni.fetch.ui.library

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.data.sites.SiteOverrideRepository
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class HistorySheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val zone: ZoneId = ZoneOffset.UTC
    private val now = at(2026, 12, 20, 15, 0)

    private val entries =
        listOf(
            HistoryEntry(1, "https://www.mozilla.org/", "Mozilla", at(2026, 12, 20, 9, 30), 2),
            HistoryEntry(2, "https://kotlinlang.org/", "Kotlin", at(2026, 12, 19, 23, 59), 1),
            HistoryEntry(3, "https://example.com/", "Example Domain", at(2026, 12, 1, 12, 0), 1),
            HistoryEntry(4, "https://news.example/", "News", at(2026, 12, 20, 0, 0), 1),
        )

    private fun at(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
    ): Long =
        LocalDateTime
            .of(year, month, day, hour, minute)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    @Test
    fun groupsEntriesByDayMostRecentFirst() {
        val groups = groupHistory(entries.shuffled(), now, zone)

        assertEquals(
            listOf(LibraryPeriod.Today, LibraryPeriod.Yesterday, LibraryPeriod.Earlier),
            groups.map { it.first },
        )
        assertEquals(listOf("Mozilla", "News"), groups[0].second.map { it.title })
        assertEquals(listOf("Kotlin"), groups[1].second.map { it.title })
        assertEquals(listOf("Example Domain"), groups[2].second.map { it.title })
    }

    @Test
    fun futureVisitsCountAsToday() {
        val future = HistoryEntry(9, "https://later.example/", "Later", now + 3_600_000, 1)

        assertEquals(LibraryPeriod.Today, groupHistory(listOf(future), now, zone).single().first)
    }

    @Test
    fun showsDayHeadersInChronologicalOrder() {
        compose.setContent {
            FetchTheme {
                HistorySheetContent(
                    entries = entries,
                    query = "",
                    onQueryChange = {},
                    onOpen = {},
                    onDelete = {},
                    onClear = {},
                    nowEpochMs = now,
                    zone = zone,
                )
            }
        }

        val today =
            compose
                .onNodeWithText("Today")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot.top
        val mozilla =
            compose
                .onNodeWithText("Mozilla")
                .fetchSemanticsNode()
                .boundsInRoot.top
        val news =
            compose
                .onNodeWithText("News")
                .fetchSemanticsNode()
                .boundsInRoot.top
        val yesterday =
            compose
                .onNodeWithText("Yesterday")
                .fetchSemanticsNode()
                .boundsInRoot.top
        val kotlin =
            compose
                .onNodeWithText("Kotlin")
                .fetchSemanticsNode()
                .boundsInRoot.top
        assertTrue(today < mozilla && mozilla < news && news < yesterday && yesterday < kotlin)
        compose.onNodeWithTag(HISTORY_LIST_TAG).performScrollToNode(hasText("Earlier"))
        compose.onNodeWithText("Earlier").assertIsDisplayed()
    }

    @Test
    fun searchFiltersTheList() {
        val history = FakeHistoryRepository(entries)
        showSheet(history)

        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("kotlin")

        compose.onNodeWithText("Kotlin").assertIsDisplayed()
        compose.onNodeWithText("Mozilla").assertDoesNotExist()

        compose.onNodeWithTag(LIBRARY_SEARCH_TAG).performTextInput("zzz")
        compose.onNodeWithText("No history matches").assertIsDisplayed()
    }

    @Test
    fun tappingAnEntryOpensIt() {
        val opened = mutableListOf<String>()
        showSheet(FakeHistoryRepository(entries), onOpen = { opened += it })

        compose.onNodeWithText("Mozilla").performClick()

        assertEquals(listOf("https://www.mozilla.org/"), opened)
    }

    @Test
    fun deletesASingleEntry() {
        val history = FakeHistoryRepository(entries)
        showSheet(history)

        compose.onNodeWithContentDescription("Remove Mozilla from history").performClick()
        compose.waitForIdle()

        assertFalse(history.state.value.any { it.title == "Mozilla" })
        compose.onNodeWithText("Mozilla").assertDoesNotExist()
        compose.onNodeWithText("Kotlin").assertIsDisplayed()
    }

    @Test
    fun swipingAnEntryAwayDeletesIt() {
        val history = FakeHistoryRepository(entries)
        showSheet(history)

        compose.onNodeWithText("Kotlin").performTouchInput { swipeLeft() }
        compose.waitForIdle()

        assertFalse(history.state.value.any { it.title == "Kotlin" })
    }

    @Test
    fun clearingHistoryAsksFirst() {
        val history = FakeHistoryRepository(entries)
        val sites = FakeSiteOverrideRepository()
        val downloads = FakeDownloadRepository()
        var engineCleared = false
        var iconsCleared = false
        val cleaner =
            BrowsingDataCleaner(history, sites, downloads, clearFavicons = { iconsCleared = true }) {
                engineCleared = true
            }
        showSheet(history, cleaner)

        compose.onNodeWithContentDescription("Clear browsing data").performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(entries.size, history.state.value.size)

        compose.onNodeWithContentDescription("Clear browsing data").performClick()
        compose.onNodeWithText("Clear").performClick()
        compose.waitForIdle()

        assertTrue(history.state.value.isEmpty())
        assertEquals(1, sites.state.value.size)
        assertEquals(2, downloads.state.value.size)
        assertFalse(engineCleared)
        assertTrue("icons tell where the user has been, as history does", iconsCleared)
        compose.onNodeWithText("No history yet").assertIsDisplayed()
    }

    @Test
    fun clearingEverythingReachesEveryStore() {
        val history = FakeHistoryRepository(entries)
        val sites = FakeSiteOverrideRepository()
        val downloads = FakeDownloadRepository()
        var engineCleared = false
        var iconsCleared = false
        val cleaner =
            BrowsingDataCleaner(history, sites, downloads, clearFavicons = { iconsCleared = true }) {
                engineCleared = true
            }
        showSheet(history, cleaner)

        compose.onNodeWithContentDescription("Clear browsing data").performClick()
        compose.onNodeWithText("All browsing data").performClick()
        compose.onNodeWithText("Clear").performClick()
        compose.waitForIdle()

        assertTrue(history.state.value.isEmpty())
        assertTrue(sites.state.value.isEmpty())
        assertEquals(listOf("b"), downloads.state.value.map { it.fileName })
        assertTrue(engineCleared)
        assertTrue(iconsCleared)
    }

    @Test
    fun aFailingStoreDoesNotStopTheOthersFromClearing() {
        val history = FakeHistoryRepository(entries)
        val sites =
            object : SiteOverrideRepository by FakeSiteOverrideRepository() {
                override suspend fun clearAll(): Unit = throw IllegalStateException("disk full")
            }
        val downloads = FakeDownloadRepository()
        var engineCleared = false
        var told = 0
        val cleaner = BrowsingDataCleaner(history, sites, downloads, onCleared = { told++ }) { engineCleared = true }

        val error = runCatching { runBlocking { cleaner.clear(ClearBrowsingDataScope.Everything) } }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertEquals("lists of what is stored look again all the same", 1, told)
        assertTrue(history.state.value.isEmpty())
        assertEquals(listOf("b"), downloads.state.value.map { it.fileName })
        assertTrue(engineCleared)
    }

    private fun showSheet(
        history: FakeHistoryRepository,
        cleaner: BrowsingDataCleaner =
            BrowsingDataCleaner(history, FakeSiteOverrideRepository(), FakeDownloadRepository()) {},
        onOpen: (String) -> Unit = {},
    ) {
        compose.setContent {
            FetchTheme {
                HistorySheet(history = history, cleaner = cleaner, onOpen = onOpen)
            }
        }
    }
}
