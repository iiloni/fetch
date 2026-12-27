package org.iloni.fetch.browser

import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pinning alone: whatever changes, pinned tabs stand first in their set, in the order they were pinned, in no group. */
class PinnedTabsTest {
    private val work = TabGroup("work", "Work", TabGroupColor.Teal)
    private val new = TabGroup("new", "New", TabGroupColor.Blue)

    /** `a* b:work c` reads as tab a, pinned, then b in Work, then c. */
    private fun parse(
        text: String,
        isPrivate: Boolean = false,
    ) = text.split(' ').filter { it.isNotEmpty() }.map {
        TabModel(
            it.substringBefore(':').removeSuffix("*"),
            isPrivate,
            groupId = it.substringAfter(':', "").ifEmpty { null },
            isPinned = it.endsWith("*"),
        )
    }

    private fun state(
        tabs: String,
        private: String = "",
    ) = BrowserTabsState()
        .withTabs(isPrivate = false, parse(tabs), listOf(work))
        .withTabs(isPrivate = true, parse(private, isPrivate = true), emptyList())

    private fun List<TabModel>.text() =
        joinToString(
            " ",
        ) { tab -> listOfNotNull(tab.id, tab.groupId).joinToString(":") + if (tab.isPinned) "*" else "" }

    private fun BrowserTabsState?.text(): String? = this?.normalTabs?.text()

    @Test
    fun aPinnedTabGoesAfterThoseThatAreAlready() {
        assertEquals("c* a b", state("a b c").pinning(setOf("c")).text())
        assertEquals("a* c* b", state("a* b c").pinning(setOf("c")).text())
        assertEquals("a* b* d* c", state("a* b c d").pinning(setOf("d", "a", "b")).text())
        assertNull("nothing new", state("a* b").pinning(setOf("a")))
        assertNull(state("a").pinning(setOf("gone")))
        assertNull(state("a", private = "p").pinning(setOf("a", "p")))
    }

    @Test
    fun aPinnedTabLeavesItsGroupWhichEndsWithItsLast() {
        val one = state("a b:work c:work").pinning(setOf("c"))
        assertEquals("c* a b:work", one.text())
        assertTrue(one!!.pinning(setOf("b"))!!.normalGroups.isEmpty())
    }

    @Test
    fun backDoesNotCloseAPinnedTab() {
        for (way in listOf(TabModel("b", false, parentId = "a"), TabModel("b", false, openedByApp = true))) {
            val opened =
                state("").withTabs(isPrivate = false, parse("a") + way).copy(activeNormalTabId = "b")
            val pinned = opened.pinning(setOf("b"))!!
            assertNull(pinned.backFromFirstPage)
            assertEquals(
                "until it is unpinned",
                opened.backFromFirstPage,
                pinned.unpinning(setOf("b"))!!.backFromFirstPage,
            )
        }
    }

    @Test
    fun anUnpinnedTabIsTheFirstOfTheOthers() {
        assertEquals("b* a c", state("a* b* c").unpinning(setOf("a")).text())
        assertEquals("a b c", state("a* b* c").unpinning(setOf("b", "a")).text())
        assertNull(state("a* b").unpinning(setOf("b")))
        assertEquals("or the last", "b* c a", state("a* b* c").unpinning(setOf("a"), asLast = true).text())
    }

    @Test
    fun groupingAPinnedTabUnpinsItWithoutSplittingThePinnedOnes() {
        assertEquals("b* a:new c", state("a* b* c").grouping(setOf("a"), new).text())
        assertEquals("b* a:new c:new", state("a* b* c").grouping(setOf("a", "c"), new).text())
        assertEquals("b* c:work a:work", state("a* b* c:work").addingToGroup(setOf("a"), "work").text())
    }

    @Test
    fun tabsFromDiskArePutInOrder() {
        val read = parse("a b* c:work d*").map { if (it.id == "d") it.copy(groupId = "work") else it }
        assertEquals("b* d* a c:work", read.tidied(listOf(work)).text())
    }

    @Test
    fun aLinkFromAPinnedTabOpensAfterAllPinnedOnes() {
        val tabs = parse("a* b* c")
        assertEquals(2, tabs.positionAfterChildrenOf("a"))
        val child = TabModel("x", isPrivate = false, parentId = "a")
        assertEquals("after the one before it", 3, (tabs.take(2) + child + tabs.drop(2)).positionAfterChildrenOf("a"))
        assertEquals(3, tabs.positionAfterChildrenOf("c"))
    }

    @Test
    fun closeAllLeavesPinnedTabsButNotPrivateOnes() {
        assertEquals("b", parse("a* b").closedByCloseAll(isPrivate = false).text())
        assertEquals("a* b", parse("a* b", isPrivate = true).closedByCloseAll(isPrivate = true).text())
    }

    @Test
    fun anUnusedPinnedTabIsOnlyReusedOnScreen() {
        val tabs = state("a* b")
        assertEquals("b", tabs.copy(activeNormalTabId = "b").newTabToReuse(isPrivate = false) { it.id != "c" }?.id)
        assertNull(tabs.copy(activeNormalTabId = "b").newTabToReuse(isPrivate = false) { it.id == "a" })
        assertEquals("a", tabs.copy(activeNormalTabId = "a").newTabToReuse(isPrivate = false) { it.id == "a" }?.id)
    }
}
