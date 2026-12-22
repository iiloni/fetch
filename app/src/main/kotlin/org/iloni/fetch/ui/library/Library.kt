package org.iloni.fetch.ui.library

import kotlinx.coroutines.flow.first
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.history.HistoryRepository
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
 * bookmarked already. [title] names a new bookmark; one without a title is named by its address.
 */
internal suspend fun BookmarkRepository.toggle(
    url: String,
    title: String,
    bookmarked: Boolean,
) {
    if (bookmarked) {
        bookmarks(url).first().filter { it.url == url }.forEach { delete(it.id) }
    } else {
        add(title.ifBlank { displayUrl(url) }, url)
    }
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
