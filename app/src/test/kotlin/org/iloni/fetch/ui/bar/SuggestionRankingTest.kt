package org.iloni.fetch.ui.bar

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.shortcuts.PinnedShortcut
import org.iloni.fetch.ui.library.FakeBookmarkRepository
import org.iloni.fetch.ui.library.FakeHistoryRepository
import org.iloni.fetch.ui.library.FakeShortcutRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.days

class SuggestionRankingTest {
    // What was typed

    @Test
    fun blankInputAndTheStartOfAnyAddressLookForNothing() {
        for (input in listOf("", "   ", "https://", "http://www.", "www.")) {
            assertNull("\"$input\"", SuggestionQuery.of(input))
        }
        assertNotNull(SuggestionQuery.of("a"))
    }

    @Test
    fun theLongestWordIsLookedUpWithoutSchemeOrWww() {
        assertEquals("example.com/a", SuggestionQuery.of(" HTTPS://www.Example.com/a ")!!.lookup)
        assertEquals("kotlin", SuggestionQuery.of("my kotlin  docs")!!.lookup)
        // A page saved without its closing slash is found by an address typed with one.
        assertEquals("example.com", SuggestionQuery.of("example.com/")!!.lookup)
    }

    // Matching

    @Test
    fun aWholeAddressComesBeforeItsStartThenAWordsStartThenAnywhere() {
        val ranked =
            rank(
                "example.com",
                history =
                    listOf(
                        visit("https://other.test/?from=example.com", "Inside", visits = 500),
                        visit("https://docs.example.com/", "Word", visits = 200),
                        visit("https://example.com/articles", "Start", visits = 50),
                        visit("https://www.example.com/", "Whole"),
                    ),
            )
        assertEquals(listOf("Whole", "Start", "Word", "Inside"), ranked.titles())
    }

    @Test
    fun titlesMatchAsAddressesDo() {
        val ranked =
            rank(
                "news",
                history =
                    listOf(
                        visit("https://a.test/", "Renewsed", visits = 100),
                        visit("https://b.test/", "The news today", visits = 50),
                        visit("https://c.test/", "Newsletter", visits = 10),
                        visit("https://d.test/", "News"),
                    ),
            )
        assertEquals(listOf("News", "Newsletter", "The news today", "Renewsed"), ranked.titles())
    }

    @Test
    fun aSingleLetterPrefersTheStartOfAHost() {
        val ranked =
            rank(
                "g",
                history = listOf(visit("https://blog.test/", "Blog", visits = 90), visit("https://github.com/", "Hub")),
            )
        assertEquals(listOf("Hub", "Blog"), ranked.titles())
    }

    @Test
    fun everyWordHasToMatchInAnyOrder() {
        val pages =
            listOf(
                visit("https://kotlinlang.org/docs/flow.html", "Asynchronous Flow"),
                visit("https://kotlinlang.org/", "Kotlin"),
                visit("https://flow.test/", "Flow"),
            )
        assertEquals(listOf("Asynchronous Flow"), rank("flow kotlin", history = pages).titles())
        assertEquals(emptyList<String>(), rank("flow java", history = pages).titles())
    }

    @Test
    fun theSchemeAndWwwNeitherMatchNorGetInTheWay() {
        val pages = listOf(visit("https://www.example.com/", "Example"))
        assertEquals(1, rank("http://exam", history = pages).size)
        assertEquals(1, rank("www.exam", history = pages).size)
        assertEquals(1, rank("example.com/", history = pages).size)
        assertEquals(0, rank("https", history = pages).size)
    }

    // Among equals

    @Test
    fun savedPagesStartAheadOfTheOddVisit() {
        val ranked =
            rank(
                "exam",
                shortcuts = listOf(shortcut("https://example.net/", "Pinned")),
                bookmarks = listOf(bookmark("https://example.org/", "Bookmarked")),
                history = listOf(visit("https://example.com/", "Visited", visits = 2)),
            )
        assertEquals(listOf("Pinned", "Bookmarked", "Visited"), ranked.titles())
        assertEquals(SuggestionSource.entries, ranked.map { it.source })
    }

    @Test
    fun aSiteUsedEveryDayPassesASavedPageNeverOpened() {
        val ranked =
            rank(
                "exam",
                shortcuts = listOf(shortcut("https://example.net/", "Pinned")),
                history = listOf(visit("https://example.com/", "Daily", visits = 60)),
            )
        assertEquals(listOf("Daily", "Pinned"), ranked.titles())
    }

    @Test
    fun recentVisitsCountForMoreThanOldOnes() {
        val ranked =
            rank(
                "exam",
                history =
                    listOf(
                        visit("https://example.com/", "Long ago", visits = 20, daysAgo = 90),
                        visit("https://example.org/", "Today", visits = 4),
                    ),
            )
        assertEquals(listOf("Today", "Long ago"), ranked.titles())
    }

    // One of each

    @Test
    fun aPageInEverySourceShowsOnceAsItsShortcut() {
        val ranked =
            rank(
                "exam",
                shortcuts = listOf(shortcut("https://example.com", "Pinned")),
                bookmarks = listOf(bookmark("http://www.example.com/", "Bookmarked")),
                history = listOf(visit("https://EXAMPLE.com/", "Visited", visits = 9)),
            )
        assertEquals(
            listOf(Suggestion("https://example.com", "Pinned", "example.com", SuggestionSource.Shortcut)),
            ranked,
        )
    }

    @Test
    fun aSavedPageKeepsTheVisitsItsHistoryCounts() {
        val ranked =
            rank(
                "exam",
                bookmarks =
                    listOf(
                        bookmark("https://example.org/", "Unread"),
                        bookmark("https://example.com/", "Used"),
                    ),
                history = listOf(visit("https://example.com/", "Used", visits = 12)),
            )
        assertEquals(listOf("Used", "Unread"), ranked.titles())
    }

    @Test
    fun differentPagesAndPortsOfASiteStayApart() {
        val ranked =
            rank(
                "localhost",
                history =
                    listOf(
                        visit("http://localhost:3000/", "App"),
                        visit("http://localhost:8080/", "Server"),
                        visit("http://localhost:8080/Admin", "Admin"),
                    ),
            )
        assertEquals(
            setOf("localhost:3000", "localhost:8080", "localhost:8080/Admin"),
            ranked.map { it.address }.toSet(),
        )
    }

    @Test
    fun theListIsShortAndNoSiteFillsItWhileOthersMatch() {
        val busy = (1..10).map { visit("https://example.com/$it", "Busy $it", visits = 100 - it) }
        val others = (1..3).map { visit("https://example$it.test/", "Other $it") }

        val mixed = rank("example", history = busy + others).titles()
        assertEquals(listOf("Busy 1", "Busy 2", "Other 1", "Other 2", "Other 3"), mixed)

        val alone = rank("example", history = busy).titles()
        assertEquals((1..MAX_SUGGESTIONS).map { "Busy $it" }, alone)
    }

    // What is shown

    @Test
    fun aPageWithoutATitleIsNamedByItsAddress() {
        val page = rank("exam", history = listOf(visit("https://www.example.com/a/", ""))).single()
        assertEquals("example.com/a", page.title)
        assertEquals("example.com/a", page.address)
        assertEquals("https://www.example.com/a/", page.url)
    }

    @Test
    fun credentialsNeverPassForTheHost() {
        val page = rank("evil", history = listOf(visit("https://bank.test:pw@evil.test/login", "Sign in"))).single()
        assertEquals("evil.test/login", page.address)
    }

    @Test
    fun onlyWebPagesAreSuggested() {
        val ranked =
            rank(
                "config",
                bookmarks =
                    listOf(
                        bookmark("about:config", "Config"),
                        bookmark("javascript:config()", "Config script"),
                    ),
            )
        assertEquals(emptyList<Suggestion>(), ranked)
    }

    // The sources

    @Test
    fun aRegularTabLooksInAllThreeSources() =
        runTest {
            val found = suggestions("exam", isPrivate = false, FakeHistoryRepository(listOf(VISITED)))
            assertEquals(SuggestionSource.entries.toSet(), found.map { it.source }.toSet())
        }

    @Test
    fun aPrivateTabNeverReadsHistory() =
        runTest {
            val history =
                object : HistoryRepository by FakeHistoryRepository(listOf(VISITED)) {
                    override fun entries(
                        query: String,
                        limit: Int,
                    ): Flow<List<HistoryEntry>> = throw AssertionError("History was read")
                }
            val found = suggestions("exam", isPrivate = true, history)
            assertEquals(listOf(SuggestionSource.Shortcut, SuggestionSource.Bookmark), found.map { it.source })
        }

    @Test
    fun blankInputReadsNothing() =
        runTest {
            assertTrue(suggestions(" ", isPrivate = false, FakeHistoryRepository(listOf(VISITED))).isEmpty())
        }

    private suspend fun suggestions(
        input: String,
        isPrivate: Boolean,
        history: HistoryRepository,
    ): List<Suggestion> =
        localSuggestions(
            input = input,
            isPrivate = isPrivate,
            shortcuts = FakeShortcutRepository().apply { pin("Pinned", "https://example.net/") },
            bookmarks = FakeBookmarkRepository(listOf(bookmark("https://example.org/", "Bookmarked"))),
            history = history,
            context = Dispatchers.Unconfined,
            clock = { NOW },
        ).first()

    private fun rank(
        input: String,
        shortcuts: List<PinnedShortcut> = emptyList(),
        bookmarks: List<Bookmark> = emptyList(),
        history: List<HistoryEntry> = emptyList(),
    ): List<Suggestion> = rankSuggestions(SuggestionQuery.of(input)!!, shortcuts, bookmarks, history, NOW)

    private fun List<Suggestion>.titles() = map { it.title }

    private companion object {
        const val NOW = 1_800_000_000_000L

        fun shortcut(
            url: String,
            title: String,
        ) = PinnedShortcut(id = 1, title = title, url = url, position = 0)

        fun bookmark(
            url: String,
            title: String,
        ) = Bookmark(1, title, url, folderName = null, createdAtEpochMs = 0, updatedAtEpochMs = 0)

        fun visit(
            url: String,
            title: String,
            visits: Int = 1,
            daysAgo: Int = 0,
        ) = HistoryEntry(1, url, title, NOW - daysAgo.days.inWholeMilliseconds, visits)

        val VISITED = visit("https://example.com/", "Visited")
    }
}
