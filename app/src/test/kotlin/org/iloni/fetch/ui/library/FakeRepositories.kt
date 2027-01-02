package org.iloni.fetch.ui.library

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import org.iloni.fetch.core.data.bookmarks.Bookmark
import org.iloni.fetch.core.data.bookmarks.BookmarkFolder
import org.iloni.fetch.core.data.bookmarks.BookmarkImportSummary
import org.iloni.fetch.core.data.bookmarks.BookmarkRepository
import org.iloni.fetch.core.data.bookmarks.BookmarkTree
import org.iloni.fetch.core.data.bookmarks.ImportedBookmarks
import org.iloni.fetch.core.data.downloads.DownloadRecord
import org.iloni.fetch.core.data.downloads.DownloadRepository
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.core.data.history.HistoryEntry
import org.iloni.fetch.core.data.history.HistoryRepository
import org.iloni.fetch.core.data.shortcuts.PinnedShortcut
import org.iloni.fetch.core.data.shortcuts.ShortcutRepository
import org.iloni.fetch.core.data.shortcuts.inOrder
import org.iloni.fetch.core.data.sites.SiteOverride
import org.iloni.fetch.core.data.sites.SiteOverrideRepository

/** In-memory repositories: the sheets are tested against their contracts, not Room. */
internal class FakeBookmarkRepository(
    initial: List<Bookmark> = emptyList(),
    initialFolders: List<BookmarkFolder> = emptyList(),
) : BookmarkRepository {
    val state = MutableStateFlow(initial)
    val folders = MutableStateFlow(initialFolders)
    private var nextId = ((initial.map { it.id } + initialFolders.map { it.id }).maxOrNull() ?: 0) + 1

    override fun bookmarks(query: String): Flow<List<Bookmark>> =
        state.map { list ->
            list.filter {
                query.isBlank() || it.title.contains(query, true) ||
                    it.url.contains(query, true)
            }
        }

    override fun tree(): Flow<BookmarkTree> = combine(folders, state) { folders, list -> BookmarkTree(folders, list) }

    override fun isBookmarked(url: String): Flow<Boolean> = state.map { list -> list.any { it.url == url } }

    override suspend fun add(
        title: String,
        url: String,
        folderId: Long?,
    ): Long {
        val id = nextId++
        state.value += Bookmark(id, title, url, folderId, 0, 0)
        return id
    }

    override suspend fun update(
        id: Long,
        title: String,
        url: String,
        folderId: Long?,
    ) {
        state.value =
            state.value.map { if (it.id == id) it.copy(title = title, url = url, folderId = folderId) else it }
    }

    override suspend fun delete(id: Long) {
        state.value = state.value.filterNot { it.id == id }
    }

    override suspend fun addFolder(
        name: String,
        parentId: Long?,
    ): Long {
        val id = nextId++
        folders.value += BookmarkFolder(id, name, parentId, 0, 0)
        return id
    }

    override suspend fun updateFolder(
        id: Long,
        name: String,
        parentId: Long?,
    ): Boolean {
        folders.value = folders.value.map { if (it.id == id) it.copy(name = name, parentId = parentId) else it }
        return true
    }

    override suspend fun deleteFolder(id: Long) {
        val tree = BookmarkTree(folders.value, state.value)

        fun isInside(folderId: Long?) = tree.path(folderId).any { it.id == id }
        state.value = state.value.filterNot { isInside(it.folderId) }
        folders.value = folders.value.filterNot { isInside(it.id) }
    }

    override suspend fun moveAll(
        folderIds: List<Long>,
        bookmarkIds: List<Long>,
        parentId: Long?,
    ) {
        state.value = state.value.map { if (it.id in bookmarkIds) it.copy(folderId = parentId) else it }
        folders.value = folders.value.map { if (it.id in folderIds) it.copy(parentId = parentId) else it }
    }

    /** Every order written for folders and for bookmarks, whether or not it is applied ([keepsOrder]). */
    val reorders = mutableListOf<Pair<Long?, List<Long>>>()
    var keepsOrder = true

    override suspend fun reorderFolders(
        parentId: Long?,
        ids: List<Long>,
    ) {
        reorders += parentId to ids
        if (keepsOrder) {
            folders.value =
                folders.value.map { if (it.parentId == parentId) it.copy(position = ids.indexOf(it.id)) else it }
        }
    }

    override suspend fun reorderBookmarks(
        folderId: Long?,
        ids: List<Long>,
    ) {
        reorders += folderId to ids
        if (keepsOrder) {
            state.value =
                state.value.map { if (it.folderId == folderId) it.copy(position = ids.indexOf(it.id)) else it }
        }
    }

    override suspend fun deleteAll(
        folderIds: List<Long>,
        bookmarkIds: List<Long>,
    ) {
        bookmarkIds.forEach { delete(it) }
        folderIds.forEach { deleteFolder(it) }
    }

    /** What an import is said to have done; only Room can tell what is in one. */
    var importSummary = BookmarkImportSummary(0, 0, 0, 0)
    var imports = 0

    override suspend fun import(imported: ImportedBookmarks): BookmarkImportSummary {
        imports++
        return importSummary
    }
}

internal class FakeShortcutRepository : ShortcutRepository {
    val state = MutableStateFlow(emptyList<PinnedShortcut>())

    override fun shortcuts(): Flow<List<PinnedShortcut>> = state

    override suspend fun pin(
        title: String,
        url: String,
    ): Long {
        val id = (state.value.maxOfOrNull { it.id } ?: 0) + 1
        state.value += PinnedShortcut(id, title, url, state.value.size)
        return id
    }

    override suspend fun update(
        id: Long,
        title: String,
        url: String,
    ) {
        state.value = state.value.map { if (it.id == id) it.copy(title = title, url = url) else it }
    }

    /** Every order written, whether or not it is applied ([keepsOrder]). */
    val reorders = mutableListOf<List<Long>>()
    var keepsOrder = true

    override suspend fun reorder(ids: List<Long>) {
        reorders += ids
        if (!keepsOrder) return
        state.value = state.value.inOrder(ids).mapIndexed { position, it -> it.copy(position = position) }
    }

    override suspend fun unpin(id: Long) {
        state.value = state.value.filterNot { it.id == id }
    }

    override suspend fun setPinned(
        title: String,
        url: String,
        pinned: Boolean,
    ) {
        if (!pinned) {
            state.value = state.value.filterNot { it.url == url }
        } else if (state.value.none { it.url == url }) {
            pin(title, url)
        }
    }
}

internal class FakeHistoryRepository(
    initial: List<HistoryEntry> = emptyList(),
) : HistoryRepository {
    val state = MutableStateFlow(initial)

    override fun entries(
        query: String,
        limit: Int,
    ): Flow<List<HistoryEntry>> =
        state.map { list ->
            list
                .filter { query.isBlank() || it.title.contains(query, true) || it.url.contains(query, true) }
                .sortedByDescending { it.visitedAtEpochMs }
                .take(limit)
        }

    /** Every write, in order, as `visit <url> <title>` or `title <url> <title>`. */
    val writes = mutableListOf<String>()

    override suspend fun recordVisit(
        url: String,
        title: String,
        visitedAtEpochMs: Long?,
    ) {
        writes += "visit $url $title".trimEnd()
        val at = visitedAtEpochMs ?: 0
        val known = state.value.firstOrNull { it.url == url }
        state.value =
            if (known == null) {
                state.value + HistoryEntry((state.value.maxOfOrNull { it.id } ?: 0) + 1, url, title, at, 1)
            } else {
                state.value.map {
                    if (it.url == url) {
                        it.copy(
                            title = title.ifBlank { it.title },
                            visitedAtEpochMs = at,
                            visitCount =
                                it.visitCount + 1,
                        )
                    } else {
                        it
                    }
                }
            }
    }

    override suspend fun updateTitle(
        url: String,
        title: String,
    ) {
        writes += "title $url $title"
        state.value = state.value.map { if (it.url == url) it.copy(title = title) else it }
    }

    override suspend fun delete(id: Long) {
        state.value = state.value.filterNot { it.id == id }
    }

    override suspend fun clearSince(epochMs: Long) {
        state.value = state.value.filter { it.visitedAtEpochMs < epochMs }
    }

    override suspend fun clearAll() {
        state.value = emptyList()
    }
}

internal class FakeSiteOverrideRepository : SiteOverrideRepository {
    val state = MutableStateFlow(listOf(SiteOverride("https://example.com", true, 0)))

    override fun overrides(): Flow<List<SiteOverride>> = state

    override fun override(origin: String): Flow<SiteOverride?> =
        state.map { list ->
            list.firstOrNull {
                it.origin ==
                    origin
            }
        }

    override suspend fun setDesktopMode(
        origin: String,
        desktopMode: Boolean?,
    ) = Unit

    override suspend fun setDarkPages(
        origin: String,
        darkPages: Boolean?,
    ) = Unit

    override suspend fun setCamera(
        origin: String,
        allowed: Boolean?,
    ) = Unit

    override suspend fun setMicrophone(
        origin: String,
        allowed: Boolean?,
    ) = Unit

    override suspend fun clear(origin: String) = Unit

    override suspend fun clearAll() {
        state.value = emptyList()
    }
}

internal class FakeDownloadRepository : DownloadRepository {
    val state =
        MutableStateFlow(
            listOf(
                DownloadRecord(1, 11, "https://example.com/a", "a", "text/plain", null, 1, DownloadStatus.Completed, 0),
                DownloadRecord(2, 12, "https://example.com/b", "b", "text/plain", null, 1, DownloadStatus.Running, 0),
            ),
        )

    override fun downloads(): Flow<List<DownloadRecord>> = state

    override suspend fun get(id: Long): DownloadRecord? = state.value.firstOrNull { it.id == id }

    override suspend fun findBySystemId(systemDownloadId: Long): DownloadRecord? =
        state.value.firstOrNull {
            it.systemDownloadId ==
                systemDownloadId
        }

    override suspend fun add(
        url: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        systemDownloadId: Long?,
        destinationUri: String?,
        status: DownloadStatus,
    ): Long = error("Not used")

    override suspend fun update(record: DownloadRecord) = Unit

    override suspend fun delete(id: Long) = Unit

    override suspend fun clearFinished() {
        state.value = state.value.filterNot { it.status.isFinished }
    }
}

/** The browser's library on in-memory repositories; [clearEngineData] stands in for the engine. */
internal fun fakeLibrary(
    bookmarks: BookmarkRepository = FakeBookmarkRepository(),
    history: FakeHistoryRepository = FakeHistoryRepository(),
    clearEngineData: suspend () -> Unit = {},
): LibraryRepositories =
    LibraryRepositories(
        bookmarks = bookmarks,
        history = history,
        cleaner =
            BrowsingDataCleaner(
                history,
                FakeSiteOverrideRepository(),
                FakeDownloadRepository(),
                clearEngineData = clearEngineData,
            ),
    )
