package org.iloni.fetch.core.data.bookmarks

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.data.TestClock
import org.iloni.fetch.core.data.testDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
class RoomBookmarkRepositoryTest {
    private val database = testDatabase()
    private val clock = TestClock()
    private val repository = RoomBookmarkRepository(database.bookmarks(), clock)

    @After
    fun closeDatabase() {
        database.close()
    }

    private suspend fun tree() = repository.tree().first()

    private suspend fun folder(name: String) = tree().folders.single { it.name == name }

    /** Each folder's way from the top, and each bookmark under its folder's. */
    private suspend fun outline(): List<String> {
        val tree = tree()

        fun way(folderId: Long?) = tree.path(folderId).joinToString("") { it.name + "/" }
        return tree.folders.map { way(it.id) }.sorted() + tree.bookmarks.map { way(it.folderId) + it.title }.sorted()
    }

    @Test
    fun bookmarksAreSortedByTitleWhateverTheirFolder() =
        runTest {
            val work = repository.addFolder("Work")
            repository.add("Zulu", "https://zulu.example/")
            repository.add("beta", "https://beta.example/", folderId = work)
            repository.add("Alpha", "https://alpha.example/")

            assertEquals(listOf("Alpha", "beta", "Zulu"), repository.bookmarks().first().map { it.title })
        }

    @Test
    fun textIsTrimmed() =
        runTest {
            val folder = repository.addFolder("  Work ")
            val id = repository.add("  Example  ", " https://example.com/ ", folder)

            val bookmark = repository.bookmarks().first().single()
            assertEquals(id, bookmark.id)
            assertEquals("Example", bookmark.title)
            assertEquals("https://example.com/", bookmark.url)
            assertEquals(folder, bookmark.folderId)
            assertEquals("Work", tree().folders.single().name)
        }

    @Test
    fun searchMatchesTitleOrUrlIgnoringCase() =
        runTest {
            repository.add("Kotlin docs", "https://kotlinlang.org/docs/", repository.addFolder("Work"))
            repository.add("Gecko", "https://firefox-source-docs.mozilla.org/")
            repository.add("Weather", "https://weather.example/")

            assertEquals(listOf("Gecko", "Kotlin docs"), repository.bookmarks("DOCS").first().map { it.title })
            assertEquals(listOf("Weather"), repository.bookmarks("weath").first().map { it.title })
            assertTrue(repository.bookmarks("%").first().isEmpty())
        }

    @Test
    fun updateMovesBetweenFoldersAndStampsTheChange() =
        runTest {
            val old = repository.addFolder("Old")
            val new = repository.addFolder("New")
            val id = repository.add("Example", "https://example.com/", old)
            clock.now = 5_000L

            repository.update(id, "Example Domain", "https://example.org/", new)

            val bookmark = repository.bookmarks().first().single()
            assertEquals("Example Domain", bookmark.title)
            assertEquals("https://example.org/", bookmark.url)
            assertEquals(new, bookmark.folderId)
            assertEquals(1_000L, bookmark.createdAtEpochMs)
            assertEquals(5_000L, bookmark.updatedAtEpochMs)
            // A folder stays when its last bookmark leaves.
            assertEquals(listOf("New/", "Old/", "New/Example Domain"), outline())
        }

    @Test
    fun isBookmarkedFollowsAddAndDelete() =
        runTest {
            val url = "https://example.com/"
            assertFalse(repository.isBookmarked(url).first())

            val id = repository.add("Example", url, repository.addFolder("Work"))
            assertTrue(repository.isBookmarked(url).first())

            repository.delete(id)
            assertFalse(repository.isBookmarked(url).first())
            assertTrue(repository.bookmarks().first().isEmpty())
        }

    @Test
    fun foldersNestAndMayShareAName() =
        runTest {
            val work = repository.addFolder("Work")
            val project = repository.addFolder("Project", work)
            repository.addFolder("Work", project)
            repository.addFolder("Work")
            repository.add("Plan", "https://plan.example/", project)

            assertEquals(
                listOf("Work/", "Work/", "Work/Project/", "Work/Project/Work/", "Work/Project/Plan"),
                outline(),
            )
        }

    @Test
    fun aFolderIsRenamedAndMovedWithAllInIt() =
        runTest {
            val work = repository.addFolder("Work")
            val project = repository.addFolder("Project", work)
            repository.add("Plan", "https://plan.example/", project)
            val archive = repository.addFolder("Archive")
            clock.now = 9_000L

            assertTrue(repository.updateFolder(project, " Old project ", archive))

            assertEquals(
                listOf("Archive/", "Archive/Old project/", "Work/", "Archive/Old project/Plan"),
                outline(),
            )
            val moved = folder("Old project")
            assertEquals(1_000L, moved.createdAtEpochMs)
            assertEquals(9_000L, moved.updatedAtEpochMs)

            assertTrue(repository.updateFolder(project, "Old project", null))
            assertNull(folder("Old project").parentId)
        }

    @Test
    fun noFolderEndsUpInsideItself() =
        runTest {
            val outer = repository.addFolder("Outer")
            val middle = repository.addFolder("Middle", outer)
            val inner = repository.addFolder("Inner", middle)
            val before = outline()

            assertFalse(repository.updateFolder(outer, "Renamed", outer))
            assertFalse(repository.updateFolder(outer, "Renamed", middle))
            assertFalse(repository.updateFolder(outer, "Renamed", inner))
            assertEquals(before, outline())

            // The other way round is fine.
            assertTrue(repository.updateFolder(inner, "Inner", outer))
            assertEquals(listOf("Outer/", "Outer/Inner/", "Outer/Middle/"), outline())
        }

    @Test
    fun deletingAFolderTakesWhatIsInItAndNothingElse() =
        runTest {
            val work = repository.addFolder("Work")
            val project = repository.addFolder("Project", work)
            val notes = repository.addFolder("Notes", project)
            val home = repository.addFolder("Home")
            repository.add("Work page", "https://a.example/", work)
            repository.add("Notes page", "https://b.example/", notes)
            repository.add("Home page", "https://c.example/", home)
            repository.add("Loose page", "https://d.example/")

            repository.deleteFolder(work)

            assertEquals(listOf("Home/", "Home/Home page", "Loose page"), outline())
        }

    @Test
    fun severalMoveTogetherButNoFolderIntoItself() =
        runTest {
            val work = repository.addFolder("Work")
            val project = repository.addFolder("Project", work)
            val home = repository.addFolder("Home")
            val loose = repository.add("Loose", "https://a.example/")
            val there = repository.add("There", "https://b.example/", project)
            clock.now = 9_000L

            repository.moveAll(listOf(work, home, 99), listOf(loose, there, 99), project)

            assertEquals(
                listOf("Work/", "Work/Project/", "Work/Project/Home/", "Work/Project/Loose", "Work/Project/There"),
                outline(),
            )
            val dates = tree().bookmarks.associate { it.title to it.updatedAtEpochMs }
            assertEquals("what was there already is not touched", mapOf("Loose" to 9_000L, "There" to 1_000L), dates)

            repository.moveAll(listOf(home), listOf(loose), null)
            assertEquals(listOf("Home/", "Work/", "Work/Project/", "Loose", "Work/Project/There"), outline())
        }

    @Test
    fun whatIsInAMovingFolderStaysInItThoughItIsNamedToo() =
        runTest {
            val news = repository.addFolder("News")
            val archive = repository.addFolder("Archive", news)
            val reading = repository.addFolder("Reading")
            val site = repository.add("Site", "https://site.example/", news)
            val old = repository.add("Old", "https://old.example/", archive)
            val loose = repository.add("Loose", "https://loose.example/")

            repository.moveAll(listOf(archive, news), listOf(old, site, loose), reading)

            assertEquals(
                listOf(
                    "Reading/",
                    "Reading/News/",
                    "Reading/News/Archive/",
                    "Reading/Loose",
                    "Reading/News/Archive/Old",
                    "Reading/News/Site",
                ).sorted(),
                outline().sorted(),
            )
        }

    private suspend fun titlesIn(folderId: Long?) = tree().bookmarksIn(folderId).map { it.title }

    private suspend fun namesIn(parentId: Long?) = tree().foldersIn(parentId).map { it.name }

    @Test
    fun whatIsPutInAFolderGoesLast() =
        runTest {
            val work = repository.addFolder("Work")
            val home = repository.addFolder("Home")
            val archive = repository.addFolder("Archive")
            val c = repository.add("C", "https://c.example/", work)
            val b = repository.add("B", "https://b.example/", work)
            val a = repository.add("A", "https://a.example/", work)
            repository.add("Z", "https://z.example/", home)
            assertEquals(listOf("Work", "Home", "Archive"), namesIn(null))
            assertEquals(listOf("C", "B", "A"), titlesIn(work))

            // One that stays in its folder keeps its place, whatever it is called.
            repository.update(c, "Zulu", "https://c.example/", work)
            assertTrue(repository.updateFolder(work, "Zulu", null))
            assertEquals(listOf("Zulu", "B", "A"), titlesIn(work))
            assertEquals(listOf("Zulu", "Home", "Archive"), namesIn(null))

            repository.update(c, "C", "https://c.example/", home)
            // In the order they are given in.
            repository.moveAll(emptyList(), listOf(a, b), home)
            assertEquals(listOf("Z", "C", "A", "B"), titlesIn(home))

            repository.addFolder("Inside", archive)
            repository.moveAll(listOf(home, work), emptyList(), archive)
            assertEquals(listOf("Inside", "Home", "Zulu"), namesIn(archive))
            assertTrue(repository.updateFolder(home, "Home", null))
            assertEquals(listOf("Archive", "Home"), namesIn(null))
        }

    @Test
    fun aFolderIsPutInOrderAndNothingElseIs() =
        runTest {
            val work = repository.addFolder("Work")
            val home = repository.addFolder("Home")
            val ids = listOf("A", "B", "C").map { repository.add(it, "https://$it.example/", work) }
            repository.add("X", "https://x.example/")
            repository.add("Y", "https://y.example/")
            clock.now = 9_000L

            repository.reorderBookmarks(work, listOf(ids[2], ids[0], ids[1]))
            repository.reorderFolders(null, listOf(home, work))

            assertEquals(listOf("C", "A", "B"), titlesIn(work))
            assertEquals(listOf("X", "Y"), titlesIn(null))
            assertEquals(listOf("Home", "Work"), namesIn(null))
            assertTrue("the order is no change to a bookmark", tree().bookmarks.all { it.updatedAtEpochMs == 1_000L })

            // One deleted and one added since the order was read.
            repository.delete(ids[0])
            repository.add("D", "https://d.example/", work)
            repository.reorderBookmarks(work, listOf(ids[1], ids[0], ids[2]))
            assertEquals(listOf("B", "C", "D"), titlesIn(work))

            // One that is elsewhere by now stays there.
            repository.reorderBookmarks(null, listOf(ids[1]))
            assertEquals(listOf("X", "Y"), titlesIn(null))
        }

    @Test
    fun severalAreDeletedTogetherWithAllInThem() =
        runTest {
            val work = repository.addFolder("Work")
            val project = repository.addFolder("Project", work)
            repository.addFolder("Home")
            val inside = repository.add("Inside", "https://a.example/", project)
            val loose = repository.add("Loose", "https://b.example/")
            repository.add("Kept", "https://c.example/")

            // Chosen along with what it is in, as search results can be.
            repository.deleteAll(listOf(work, project), listOf(inside, loose))

            assertEquals(listOf("Home/", "Kept"), outline())
        }

    @Test
    fun aFolderHundredsDeepCanBeMovedAndDeleted() =
        runTest {
            val top = repository.addFolder("0")
            var last = top
            repeat(500) { last = repository.addFolder("${it + 1}", last) }
            repository.add("Deep", "https://deep.example/", last)
            assertEquals(501, tree().path(last).size)
            assertFalse(repository.updateFolder(top, "0", last))

            repository.deleteFolder(top)

            assertTrue(outline().isEmpty())
        }

    @Test
    fun whatGoesInAFolderThatIsGoneGoesToTheTopLevel() =
        runTest {
            val gone = repository.addFolder("Gone")
            val kept = repository.addFolder("Kept")
            val moved = repository.add("Moved", "https://moved.example/", kept)
            repository.deleteFolder(gone)

            repository.add("Added", "https://added.example/", gone)
            repository.update(moved, "Moved", "https://moved.example/", gone)
            repository.addFolder("Folder", gone)
            assertTrue(repository.updateFolder(kept, "Kept", gone))

            assertEquals(listOf("Folder/", "Kept/", "Added", "Moved"), outline())
            assertFalse(repository.updateFolder(gone, "Back", null))
        }

    @Test
    fun aFolderNeedsAName() =
        runTest {
            val work = repository.addFolder("Work")
            assertTrue(runCatching { repository.addFolder("  ") }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(
                runCatching { repository.updateFolder(work, "", null) }.exceptionOrNull() is IllegalArgumentException,
            )
            assertEquals(listOf("Work/"), outline())
        }

    @Test
    fun theDatabaseItselfRefusesToOrphanWhatIsInAFolder() =
        runTest {
            val work = repository.addFolder("Work")
            repository.add("Page", "https://a.example/", work)

            assertThrows(SQLiteConstraintException::class.java) {
                database.openHelper.writableDatabase.execSQL("DELETE FROM bookmark_folders WHERE id = $work")
            }
        }

    // Import

    private fun imported(text: String) = BookmarkFiles.read(text.byteInputStream()) { it.startsWith("https://") }

    @Test
    fun anImportAddsToWhatIsThere() =
        runTest {
            clock.now = 2_000_000_000_000
            val work = repository.addFolder("Work")
            repository.addFolder("work")
            repository.add("My wiki", "https://wiki.example/", work)
            repository.add("Loose", "https://loose.example/")

            val summary =
                repository.import(
                    imported(
                        """
                        <DL><DT><H3>Work</H3><DL>
                          <DT><A HREF="https://wiki.example/">Wiki</A>
                          <DT><A HREF="https://new.example/" ADD_DATE="1600000000" LAST_MODIFIED="1600000005">New</A>
                          <DT><A HREF="https://new.example/">Twice</A>
                          <DT><A HREF="https://loose.example/">Elsewhere too</A>
                          <DT><H3>Later</H3><DL></DL>
                        </DL><DT><A HREF="javascript:x">Bad</A><DT><A HREF="https://future.example/" ADD_DATE="99999999999">Future</A></DL>
                        """,
                    ),
                )

            assertEquals(BookmarkImportSummary(added = 3, foldersAdded = 1, alreadySaved = 2, unsupported = 1), summary)
            assertEquals(
                listOf(
                    "Work/",
                    "Work/Later/",
                    "work/",
                    "Future",
                    "Loose",
                    "Work/Elsewhere too",
                    "Work/My wiki",
                    "Work/New",
                ),
                outline(),
            )
            val bookmarks = tree().bookmarks.associateBy { it.title }
            assertEquals(1_600_000_000_000, bookmarks.getValue("New").createdAtEpochMs)
            assertEquals(1_600_000_005_000, bookmarks.getValue("New").updatedAtEpochMs)
            assertEquals(2_000_000_000_000, bookmarks.getValue("Elsewhere too").createdAtEpochMs)
            assertEquals(
                "a date still to come is not believed",
                2_000_000_000_000,
                bookmarks.getValue("Future").createdAtEpochMs,
            )
        }

    @Test
    fun anExportRestoresTheSameTreeAndAddsNothingASecondTime() =
        runTest {
            clock.now = 1_600_000_000_000
            val work = repository.addFolder("Work")
            val inner = repository.addFolder("Work", work)
            // Two beside each other with one name stay two.
            val twin = repository.addFolder("Work", work)
            repository.addFolder("Empty")
            repository.add("Inner", "https://a.example/", inner)
            repository.add("Twin", "https://a.example/", twin)
            repository.add("Loose", "https://a.example/")
            val before = outline()
            val files =
                BookmarkFileFormat.entries.map { format ->
                    ByteArrayOutputStream().also { BookmarkFiles.write(tree(), format, it) }.toString()
                }

            for (file in files) {
                val again = repository.import(imported(file))
                assertEquals(BookmarkImportSummary(0, 0, alreadySaved = 3, unsupported = 0), again)
                assertEquals(before, outline())

                tree().foldersIn(null).forEach { repository.deleteFolder(it.id) }
                tree().bookmarks.forEach { repository.delete(it.id) }
                val restored = repository.import(imported(file))
                assertEquals(BookmarkImportSummary(3, 4, alreadySaved = 0, unsupported = 0), restored)
                assertEquals(before, outline())
                assertTrue(tree().bookmarks.all { it.createdAtEpochMs == 1_600_000_000_000 })
            }
        }

    @Test
    fun anImportKeepsTheFilesOrderAfterWhatIsThere() =
        runTest {
            val work = repository.addFolder("Work")
            repository.addFolder("Home")
            repository.add("Zulu", "https://z.example/", work)
            val file =
                """
                <DL><DT><H3>Travel</H3><DL></DL><DT><H3>Work</H3><DL>
                  <DT><A HREF="https://y.example/">Y</A>
                  <DT><A HREF="https://z.example/">Zulu</A>
                  <DT><A HREF="https://b.example/">B</A>
                </DL><DT><H3>Cooking</H3><DL></DL></DL>
                """

            repository.import(imported(file))

            assertEquals(listOf("Zulu", "Y", "B"), titlesIn(work))
            assertEquals(listOf("Work", "Home", "Travel", "Cooking"), namesIn(null))
        }

    @Test
    fun anExportKeepsTheUsersOrder() =
        runTest {
            val folders = listOf("B", "C", "A").map { repository.addFolder(it) }
            listOf("Y", "Z", "X").forEach { repository.add(it, "https://$it.example/", folders[0]) }
            val files =
                BookmarkFileFormat.entries.map { format ->
                    ByteArrayOutputStream().also { BookmarkFiles.write(tree(), format, it) }.toString()
                }

            for (file in files) {
                repository.deleteAll(tree().foldersIn(null).map { it.id }, emptyList())
                repository.import(imported(file))
                assertEquals(listOf("B", "C", "A"), namesIn(null))
                assertEquals(listOf("Y", "Z", "X"), titlesIn(folder("B").id))
            }
        }

    @Test
    fun aFolderWithSpacesInItsNameIsJoinedFromAnyExport() =
        runTest {
            // The first two only differ in what HTML does not keep.
            val names = listOf("Work", "Work  ", "My  stuff", "Tab\there")
            database.openHelper.writableDatabase.run {
                names.forEachIndexed { index, name ->
                    execSQL(
                        "INSERT INTO bookmark_folders (id, name, created_at, updated_at) VALUES (?, ?, 1, 1)",
                        arrayOf<Any>(index + 1, name),
                    )
                }
            }
            names.indices.forEach { repository.add("Page", "https://$it.example/", it + 1L) }

            for (format in BookmarkFileFormat.entries) {
                val file = ByteArrayOutputStream().also { BookmarkFiles.write(tree(), format, it) }.toString()
                assertEquals(
                    format.name,
                    BookmarkImportSummary(0, 0, alreadySaved = names.size, unsupported = 0),
                    repository.import(imported(file)),
                )
            }
            assertEquals(names.sorted(), tree().folders.map { it.name }.sorted())
        }

    @Test
    fun anImportThatFailsLeavesNothingBehind() =
        runTest {
            repository.add("Loose", "https://loose.example/")
            // The last bookmark cannot be saved, whatever the reason.
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER refuse BEFORE INSERT ON bookmarks WHEN NEW.title = 'Last' " +
                    "BEGIN SELECT RAISE(ABORT, 'refused'); END",
            )
            val pages = (1..1_200).joinToString("") { "<DT><A HREF=\"https://$it.example/\">$it</A>" }
            val file =
                imported("<DL><DT><H3>Folder</H3><DL>$pages<DT><A HREF=\"https://last.example/\">Last</A></DL></DL>")

            assertTrue(runCatching { repository.import(file) }.exceptionOrNull() is SQLiteConstraintException)

            assertEquals(listOf("Loose"), outline())
        }

    @Test
    fun aLargeImportGoesInWhole() =
        runTest {
            val folders = 500
            val each = 40
            val file =
                (1..folders).joinToString("", "<DL>", "</DL>") { folder ->
                    val pages = (1..each).joinToString("") { "<DT><A HREF=\"https://$folder.example/$it\">$it</A>" }
                    "<DT><H3>$folder</H3><DL>$pages</DL>"
                }

            val summary = repository.import(imported(file))

            assertEquals(BookmarkImportSummary(folders * each, folders, 0, 0), summary)
            val tree = tree()
            assertTrue(tree.foldersIn(null).all { tree.bookmarksIn(it.id).size == each })
        }
}
