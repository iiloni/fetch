package org.iloni.fetch.ui

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.browser.FaviconStore
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkTree
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.design.FetchTheme
import org.iloni.fetch.testing.solidIcon
import org.iloni.fetch.testing.temporaryDirectory
import org.iloni.fetch.ui.bar.TAB_MONOGRAM_TAG
import org.iloni.fetch.ui.bar.TabStrip
import org.iloni.fetch.ui.bar.TabStripActions
import org.iloni.fetch.ui.bar.TabStripItem
import org.iloni.fetch.ui.library.BookmarkActions
import org.iloni.fetch.ui.library.BookmarksSheetContent
import org.iloni.fetch.ui.library.HistorySheetContent
import org.iloni.fetch.ui.library.LIBRARY_MONOGRAM_TAG
import org.iloni.fetch.ui.tabs.TAB_CARD_MONOGRAM_TAG
import org.iloni.fetch.ui.tabs.TAB_CARD_TAG
import org.iloni.fetch.ui.tabs.TabCard
import org.iloni.fetch.ui.tabs.TabSwitcher
import org.iloni.fetch.ui.tabs.TabSwitcherActions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val SITE = "https://site.example/"
private const val PLAIN = "https://plain.example/"

/** Sites' icons wherever the chrome lists pages, and the monograms that stand in for them. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h900dp")
class FaviconsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val store = FaviconStore(temporaryDirectory(), io = Dispatchers.Unconfined)

    private fun save(
        url: String = SITE,
        isPrivate: Boolean = false,
        color: Int = Color.RED,
    ) = runBlocking { store.save(url, isPrivate, solidIcon(color)) }

    private fun show(
        dark: Boolean = false,
        content: @Composable () -> Unit,
    ) = compose.setContent {
        FetchTheme(darkTheme = dark) { CompositionLocalProvider(LocalFavicons provides store, content = content) }
    }

    private fun assertShown(
        icons: Int,
        monograms: Int,
        monogramTag: String,
    ) {
        compose.waitForIdle()
        compose.onAllNodesWithTag(FAVICON_TAG, useUnmergedTree = true).assertCountEquals(icons)
        compose.onAllNodesWithTag(monogramTag, useUnmergedTree = true).assertCountEquals(monograms)
    }

    /** The color at the middle of the first icon showing. */
    private fun iconColor(): Int {
        compose.waitForIdle()
        val pixels = compose.onAllNodesWithTag(FAVICON_TAG, useUnmergedTree = true)[0].captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2].toArgb()
    }

    @Composable
    private fun Strip(
        tabs: List<TabStripItem>,
        isPrivate: Boolean = false,
    ) = TabStrip(
        tabs = tabs,
        isPrivate = isPrivate,
        actions = TabStripActions({}, {}, {}, {}),
        list = rememberLazyListState(),
        modifier = Modifier.width(600.dp),
    )

    private val stripTabs =
        listOf(
            TabStripItem("1", "Site", isActive = true, host = "site.example", url = SITE),
            TabStripItem("2", "Plain", isActive = false, host = "plain.example", url = PLAIN),
        )

    @Test
    fun aChipShowsItsSitesIconOnceItIsKnown() {
        show { Strip(stripTabs) }
        assertShown(icons = 0, monograms = 2, TAB_MONOGRAM_TAG)

        save()
        assertShown(icons = 1, monograms = 1, TAB_MONOGRAM_TAG)
        assertEquals(Color.RED, iconColor())

        save(color = Color.BLUE)
        assertEquals("a site's new icon takes over", Color.BLUE, iconColor())

        runBlocking { store.clear() }
        assertShown(icons = 0, monograms = 2, TAB_MONOGRAM_TAG)
    }

    @Test
    fun aChipThatMovesToAnotherSiteDropsTheOldIcon() {
        save()
        var url by mutableStateOf(SITE)
        show { Strip(listOf(stripTabs[0].copy(url = url))) }
        assertShown(icons = 1, monograms = 0, TAB_MONOGRAM_TAG)
        url = PLAIN
        assertShown(icons = 0, monograms = 1, TAB_MONOGRAM_TAG)
        url = SITE + "again"
        assertShown(icons = 1, monograms = 0, TAB_MONOGRAM_TAG)
    }

    @Test
    fun aPrivateChipShowsOnlyPrivateBrowsingsIcons() {
        save()
        show { Strip(stripTabs, isPrivate = true) }
        assertShown(icons = 0, monograms = 2, TAB_MONOGRAM_TAG)
        save(isPrivate = true)
        assertShown(icons = 1, monograms = 1, TAB_MONOGRAM_TAG)
        store.clearPrivate()
        assertShown(icons = 0, monograms = 2, TAB_MONOGRAM_TAG)
    }

    @Test
    fun aBlackIconStaysVisibleInTheDark() {
        save(color = Color.BLACK)
        show(dark = true) { Strip(stripTabs) }
        assertEquals(Color.BLACK, iconColor())
        val pixels = compose.onAllNodesWithTag(FAVICON_TAG, useUnmergedTree = true)[0].captureToImage().toPixelMap()
        // Between the icon and the ring: the light plate.
        val plate = pixels[(pixels.width * 0.14f).toInt(), pixels.height / 2]
        assertEquals("a light ground, was $plate", 1f, plate.red, 0.15f)
    }

    @Test
    fun theSwitchersCardsShowTheirSitesIcons() {
        save()
        show {
            TabSwitcher(
                normalTabs =
                    listOf(
                        TabCard("1", "Site", "site.example", isActive = true, url = SITE),
                        TabCard("2", "Plain", "plain.example", isActive = false, url = PLAIN),
                    ),
                privateTabs = emptyList(),
                showingPrivate = false,
                actions = TabSwitcherActions({}, {}, {}, {}, {}, {}, {}),
            )
        }
        // Beside each title, and in the stand-in for a picture there is none of yet.
        compose.onAllNodesWithTag(TAB_CARD_TAG).assertCountEquals(2)
        assertShown(icons = 2, monograms = 2, TAB_CARD_MONOGRAM_TAG)
        compose
            .onAllNodes(hasTestTag(FAVICON_TAG) and hasAnyAncestor(hasTestTag(TAB_CARD_TAG)), useUnmergedTree = true)
            .assertCountEquals(2)
    }

    @Test
    fun bookmarksShowTheirSitesIconsNeverPrivateOnes() {
        save()
        save(PLAIN, isPrivate = true)
        show {
            BookmarksSheetContent(
                tree =
                    BookmarkTree(
                        folders = emptyList(),
                        bookmarks =
                            listOf(
                                Bookmark(1, "Site", SITE + "a", null, 0, 0),
                                Bookmark(2, "Plain", PLAIN, null, 0, 0),
                            ),
                    ),
                pinnedUrls = emptySet(),
                actions = BookmarkActions(),
            )
        }
        assertShown(icons = 1, monograms = 1, LIBRARY_MONOGRAM_TAG)
    }

    @Test
    fun historyShowsItsSitesIconsNeverPrivateOnes() {
        save()
        save(PLAIN, isPrivate = true)
        show {
            HistorySheetContent(
                entries = listOf(HistoryEntry(1, SITE + "a", "Site", 0, 1), HistoryEntry(2, PLAIN, "Welcome", 0, 1)),
                query = "",
                onQueryChange = {},
                onOpen = {},
                onDelete = {},
                onClear = {},
                nowEpochMs = 0,
            )
        }
        assertShown(icons = 1, monograms = 1, LIBRARY_MONOGRAM_TAG)
        compose.onNodeWithText("P", useUnmergedTree = true).assertExists("the host's initial, not the title's")
    }
}
