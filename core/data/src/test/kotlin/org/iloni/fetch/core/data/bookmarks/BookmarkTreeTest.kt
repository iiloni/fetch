package org.iloni.fetch.core.data.bookmarks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkTreeTest {
    private val tree =
        BookmarkTree(
            folders =
                listOf(
                    folder(1, "work", null),
                    folder(2, "Home", null),
                    folder(3, "Projects", 1),
                    folder(4, "Archive", 1),
                    folder(5, "Old", 4),
                ),
            bookmarks =
                listOf(
                    bookmark(1, "Zulu", null),
                    bookmark(2, "alpha", null),
                    bookmark(3, "Plan", 3),
                    bookmark(4, "Notes", 5),
                    bookmark(5, "Wiki", 1),
                ),
            order = BookmarkOrder.Name,
        )

    @Test
    fun eachLevelIsInTheUsersOrderOrByName() {
        val own =
            BookmarkTree(
                folders = listOf(folder(1, "a", null).copy(position = 7), folder(2, "b", null).copy(position = 3)),
                bookmarks =
                    listOf(
                        bookmark(1, "a", 1).copy(position = 1),
                        bookmark(2, "b", 1),
                        bookmark(3, "c", null).copy(position = 9),
                    ),
            )
        assertEquals(listOf("b", "a"), own.foldersIn(null).map { it.name })
        assertEquals(listOf("b", "a"), own.bookmarksIn(1).map { it.title })
        assertEquals(listOf("b", "a"), own.outline.map { (folder, _) -> folder.name })
        // All of them together have no order but their names'.
        assertEquals(listOf("a", "b", "c"), own.bookmarks.map { it.title })

        val byName = own.sorted(BookmarkOrder.Name)
        assertEquals(listOf("a", "b"), byName.foldersIn(null).map { it.name })
        assertEquals(listOf("a", "b"), byName.bookmarksIn(1).map { it.title })
        assertEquals(listOf("b", "a"), byName.sorted(BookmarkOrder.Own).foldersIn(null).map { it.name })
    }

    @Test
    fun eachLevelIsSortedByNameIgnoringCase() {
        assertEquals(listOf("Home", "work"), tree.foldersIn(null).map { it.name })
        assertEquals(listOf("Archive", "Projects"), tree.foldersIn(1).map { it.name })
        assertEquals(listOf("alpha", "Zulu"), tree.bookmarksIn(null).map { it.title })
        assertTrue(tree.foldersIn(2).isEmpty())
    }

    @Test
    fun theOutlineHasEachFolderBeforeWhatIsInIt() {
        assertEquals(
            listOf("Home" to 0, "work" to 0, "Archive" to 1, "Old" to 2, "Projects" to 1),
            tree.outline.map { (folder, depth) -> folder.name to depth },
        )
    }

    @Test
    fun pathsLeadFromTheTopLevel() {
        assertEquals(listOf("work", "Archive", "Old"), tree.path(5).map { it.name })
        assertTrue(tree.path(null).isEmpty())
        assertTrue(tree.path(99).isEmpty())
    }

    @Test
    fun countsReachEveryDepth() {
        assertEquals(BookmarkCounts(folders = 3, bookmarks = 3), tree.counts(1))
        assertEquals(BookmarkCounts(folders = 1, bookmarks = 1), tree.counts(4))
        assertTrue(tree.counts(2).isEmpty)
        assertTrue(tree.counts(99).isEmpty)
    }

    @Test
    fun walkingOpensAndClosesFoldersAroundTheirContents() {
        val steps = mutableListOf<String>()
        tree.walk(
            onFolder = { folder, depth -> steps += "$depth+${folder.name}" },
            onBookmark = { bookmark, depth -> steps += "$depth ${bookmark.title}" },
            onFolderEnd = { folder, depth -> steps += "$depth-${folder.name}" },
        )
        assertEquals(
            listOf(
                "0+Home",
                "0-Home",
                "0+work",
                "1+Archive",
                "2+Old",
                "3 Notes",
                "2-Old",
                "1-Archive",
                "1+Projects",
                "2 Plan",
                "1-Projects",
                "1 Wiki",
                "0-work",
                "0 alpha",
                "0 Zulu",
            ),
            steps,
        )
    }

    @Test
    fun whatIsChosenIsReachedOnceHoweverItIsNested() {
        val work = tree.folder(1)!!
        val archive = tree.folder(4)!!
        val (notes, zulu) = listOf("Notes", "Zulu").map { title -> tree.bookmarks.single { it.title == title } }

        for (folders in listOf(listOf(work, archive), listOf(archive, work))) {
            val reach = tree.reach(folders, listOf(notes, zulu))
            assertEquals(BookmarkCounts(folders = 4, bookmarks = 4), reach.counts)
        }
        assertEquals(
            listOf("Notes", "Plan", "Wiki", "Zulu"),
            tree.reach(listOf(work), listOf(zulu)).bookmarks.map { it.title },
        )
        assertTrue(tree.reach(listOf(tree.folder(2)!!), emptyList()).bookmarks.isEmpty())
    }

    @Test
    fun aVeryDeepTreeDoesNotOverflowTheStack() {
        val depth = 100_000L
        val deep =
            BookmarkTree(
                (1..depth).map {
                    folder(
                        it,
                        "f",
                        (it - 1).takeIf { parent ->
                            parent > 0
                        },
                    )
                },
                emptyList(),
            )
        assertEquals(depth.toInt(), deep.path(depth).size)
        assertEquals(depth.toInt() - 1, deep.counts(1).folders)
    }

    private fun folder(
        id: Long,
        name: String,
        parentId: Long?,
    ) = BookmarkFolder(id, name, parentId, 0, 0)

    private fun bookmark(
        id: Long,
        title: String,
        folderId: Long?,
    ) = Bookmark(id, title, "https://$id.example/", folderId, 0, 0)
}
