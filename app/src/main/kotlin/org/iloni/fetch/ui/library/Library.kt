package org.iloni.fetch.ui.library

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.engine.LinkKind
import org.iloni.fetch.ui.bar.webHost

/**
 * What the browser's Bookmarks and History sheets, and the menu's bookmark star, read and
 * write. `AppContainer` builds the app's; tests pass in-memory ones.
 */
class LibraryRepositories(
    val bookmarks: BookmarkRepository,
    val history: HistoryRepository,
    val cleaner: BrowsingDataCleaner,
)

/**
 * The menu's star: bookmarks the page, or removes every bookmark of exactly [url] if it is
 * bookmarked already. [title] names a new bookmark; one without a title is named by its address. Returns the id of
 * the one it added.
 */
internal suspend fun BookmarkRepository.toggle(
    url: String,
    title: String,
    bookmarked: Boolean,
): Long? =
    if (bookmarked) {
        bookmarks(url).first().filter { it.url == url }.forEach { delete(it.id) }
        null
    } else {
        add(title.ifBlank { displayUrl(url) }, url)
    }

/** Whether a bookmark read from a file may point at [url]: a web page, with a site to go to. */
internal fun isBookmarkableAddress(url: String): Boolean = LinkKind.of(url) == LinkKind.Web && webHost(url) != null

/**
 * Bookmarks the web pages among [pages] (each an address and its title) that are not bookmarked yet, each
 * once. Returns how many it added.
 */
internal suspend fun BookmarkRepository.addMissing(pages: List<Pair<String, String>>): Int {
    val missing =
        pages
            .distinctBy { (url, _) -> url }
            .filter { (url, _) -> LinkKind.of(url) == LinkKind.Web && !isBookmarked(url).first() }
    missing.forEach { (url, title) -> add(title.ifBlank { displayUrl(url) }, url) }
    return missing.size
}

/** Whether the page at [url] is among the new tab page's shortcuts ([isSamePage]). */
internal fun ShortcutRepository.isPinned(url: String): Flow<Boolean> =
    pinnedUrls().map { pinned -> pinned.any { isSamePage(it, url) } }.distinctUntilChanged()

/**
 * The menu's pin: adds the page to the new tab page's shortcuts, or takes away every one to it if it is
 * [pinned] already. [title] names a new shortcut; one without a title is named by its address.
 */
internal suspend fun ShortcutRepository.toggle(
    url: String,
    title: String,
    pinned: Boolean,
) {
    if (pinned) {
        shortcuts().first().filter { isSamePage(it.url, url) }.forEach { unpin(it.id) }
    } else {
        setPinned(title.ifBlank { displayUrl(url) }, url, pinned = true)
    }
}

/**
 * Whether both are the address of one page. A shortcut keeps its address as it was typed (`https://Example.com`),
 * which the engine writes out for the page it opens (`https://example.com/`). The path, query and fragment
 * count as they are.
 */
internal fun isSamePage(
    one: String,
    other: String,
): Boolean = one == other || writtenOut(one) == writtenOut(other)

private fun writtenOut(url: String): String {
    val (site, rest) = SITE.matchEntire(url)?.destructured ?: return url
    return site.lowercase() + if (rest.startsWith("/")) rest else "/$rest"
}

private val SITE = Regex("(https?://[^/?#]+)(.*)", RegexOption.IGNORE_CASE)
