package org.iloni.fetch.core.data.bookmarks

/** How much a folder holds, at any depth. */
data class BookmarkCounts(
    val folders: Int,
    val bookmarks: Int,
) {
    val isEmpty: Boolean get() = folders == 0 && bookmarks == 0
}

/** Folders and bookmarks with all that is in the folders, each once. */
class BookmarkReach(
    val folders: Set<BookmarkFolder>,
    /** In the order they are shown, those of a folder in its place. */
    val bookmarks: Set<Bookmark>,
) {
    val counts: BookmarkCounts get() = BookmarkCounts(folders.size, bookmarks.size)
}

/**
 * All folders and bookmarks at one moment, and the ways through them. In a folder, its folders come before its
 * bookmarks, each in [order]. Nothing here recurses, so no depth can overflow the stack.
 */
class BookmarkTree(
    folders: List<BookmarkFolder>,
    bookmarks: List<Bookmark>,
    val order: BookmarkOrder = BookmarkOrder.Own,
) {
    /** Those of every folder together, which only their names can sort. */
    val folders: List<BookmarkFolder> =
        folders.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, BookmarkFolder::name).thenBy { it.id })
    val bookmarks: List<Bookmark> =
        bookmarks.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Bookmark::title).thenBy { it.id })

    private val byId = this.folders.associateBy { it.id }
    private val childFolders = this.folders.ordered { it.position }.groupBy { it.parentId }
    private val childBookmarks = this.bookmarks.ordered { it.position }.groupBy { it.folderId }

    /** These are by name, which also settles it for two in one position. */
    private fun <T> List<T>.ordered(position: (T) -> Int): List<T> =
        when (order) {
            BookmarkOrder.Own -> sortedBy(position)
            BookmarkOrder.Name -> this
        }

    /** The same folders and bookmarks in another [order]. */
    fun sorted(order: BookmarkOrder): BookmarkTree =
        if (order == this.order) this else BookmarkTree(folders, bookmarks, order)

    /** Every folder with how deep it is (0 at the top level), each right before the ones inside it. */
    val outline: List<Pair<BookmarkFolder, Int>> by lazy {
        buildList { walk(onFolder = { folder, depth -> add(folder to depth) }) }
    }

    private val counts: Map<Long, BookmarkCounts> by lazy {
        val totals = HashMap<Long, BookmarkCounts>()
        // Backwards, so the folders inside one are counted before it is.
        for ((folder, _) in outline.asReversed()) {
            val inside = foldersIn(folder.id).map { totals.getValue(it.id) }
            totals[folder.id] =
                BookmarkCounts(
                    folders = inside.size + inside.sumOf { it.folders },
                    bookmarks = bookmarksIn(folder.id).size + inside.sumOf { it.bookmarks },
                )
        }
        totals
    }

    fun folder(id: Long?): BookmarkFolder? = byId[id]

    /** The folders directly in [parentId], or at the top level. */
    fun foldersIn(parentId: Long?): List<BookmarkFolder> = childFolders[parentId].orEmpty()

    /** The bookmarks directly in [folderId], or outside any folder. */
    fun bookmarksIn(folderId: Long?): List<Bookmark> = childBookmarks[folderId].orEmpty()

    /** The way to a folder from the top level, ending with the folder itself; empty for the top level. */
    fun path(folderId: Long?): List<BookmarkFolder> =
        generateSequence(folder(folderId)) { folder(it.parentId) }.toList().asReversed()

    /** What a folder holds, at any depth. */
    fun counts(folderId: Long): BookmarkCounts = counts[folderId] ?: BookmarkCounts(0, 0)

    /** All that [folders] and [bookmarks] come to, which may be in one another. */
    fun reach(
        folders: List<BookmarkFolder>,
        bookmarks: List<Bookmark>,
    ): BookmarkReach {
        val allFolders = LinkedHashSet<BookmarkFolder>()
        val allBookmarks = LinkedHashSet<Bookmark>()
        for (folder in folders) {
            // With all that is in it, as part of one before.
            if (!allFolders.add(folder)) continue
            walk(
                from = folder.id,
                onFolder = { inside, _ -> allFolders += inside },
                onBookmark = { bookmark, _ -> allBookmarks += bookmark },
            )
        }
        return BookmarkReach(allFolders, allBookmarks.apply { addAll(bookmarks) })
    }

    /**
     * Goes through everything in the folder [from], or all there is, in the order it is shown, but that a
     * folder's own folders come with all they hold. Depths count from 0 for what is directly in [from].
     */
    fun walk(
        from: Long? = null,
        onFolder: (folder: BookmarkFolder, depth: Int) -> Unit = { _, _ -> },
        onBookmark: (bookmark: Bookmark, depth: Int) -> Unit = { _, _ -> },
        onFolderEnd: (folder: BookmarkFolder, depth: Int) -> Unit = { _, _ -> },
    ) {
        class Level(
            val folder: BookmarkFolder?,
        ) {
            val inside = foldersIn(folder?.id).iterator()
        }
        val open = ArrayList<Level>().apply { add(Level(folder(from))) }
        while (open.isNotEmpty()) {
            val level = open.last()
            val depth = open.size - 1
            if (level.inside.hasNext()) {
                val next = level.inside.next()
                onFolder(next, depth)
                open.add(Level(next))
            } else {
                bookmarksIn(level.folder?.id).forEach { onBookmark(it, depth) }
                if (depth > 0) level.folder?.let { onFolderEnd(it, depth - 1) }
                open.removeAt(open.lastIndex)
            }
        }
    }

    companion object {
        val Empty = BookmarkTree(emptyList(), emptyList())
    }
}
