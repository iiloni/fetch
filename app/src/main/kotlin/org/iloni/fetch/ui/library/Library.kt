package org.iloni.fetch.ui.library

import kotlinx.coroutines.flow.first
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.history.HistoryRepository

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
        add(title.ifBlank { displayUrl(url) }, url, folderName = null)
    }
}
