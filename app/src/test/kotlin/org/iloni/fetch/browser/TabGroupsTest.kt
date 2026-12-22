package org.iloni.fetch.browser

import org.iloni.fetch.core.data.tabs.TabGroupColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Group transitions alone: whatever changes, a group's tabs stay side by side and none is left empty. */
class TabGroupsTest {
    private val work = TabGroup("work", "Work", TabGroupColor.Teal)
    private val play = TabGroup("play", "", TabGroupColor.Rose)

    /** `a b:work` reads as tab a, in no group, then b in Work. */
    private fun state(
        tabs: String,
        private: String = "",
    ): BrowserTabsState {
        fun parse(
            text: String,
            isPrivate: Boolean,
        ) = text.split(' ').filter { it.isNotEmpty() }.map {
            TabModel(it.substringBefore(':'), isPrivate, groupId = it.substringAfter(':', "").ifEmpty { null })
        }
        return BrowserTabsState()
            .withTabs(isPrivate = false, parse(tabs, isPrivate = false), listOf(work, play))
            .withTabs(isPrivate = true, parse(private, isPrivate = true), emptyList())
    }

    private fun BrowserTabsState?.text(): String? =
        this?.normalTabs?.joinToString(" ") { tab -> listOfNotNull(tab.id, tab.groupId).joinToString(":") }

    private val new = TabGroup("new", "New", TabGroupColor.Blue)

    @Test
    fun aNewGroupStandsWhereItsFirstTabStood() {
        assertEquals("a b:new d:new c", state("a b c d").grouping(setOf("b", "d"), new).text())
        assertEquals("a:new b:new", state("a b").grouping(setOf("a", "b"), new).text())
    }

    @Test
    fun aNewGroupNeverSplitsTheOneItsTabsWereTakenFrom() {
        val grouped = state("a b:work c:work d:work e").grouping(setOf("c", "e"), new)
        assertEquals("a b:work d:work c:new e:new", grouped.text())
        assertEquals("a b:new c:work d:work", state("a b:work c:work d:work").grouping(setOf("b"), new).text())
        assertEquals("a b:work c:work d:new", state("a b:work c:work d:work").grouping(setOf("d"), new).text())
    }

    @Test
    fun aGroupLeftWithoutTabsIsGone() {
        val grouped = state("a:work b:work c:play").grouping(setOf("a", "b"), new)!!
        assertEquals(setOf("new", "play"), grouped.normalGroups.map { it.id }.toSet())
    }

    @Test
    fun onlyTabsOfOneSetGoTogether() {
        val state = state("a b", private = "p")
        assertNull(state.grouping(setOf("a", "p"), new))
        assertNull(state.grouping(setOf("a", "gone"), new))
        assertNull(state.grouping(emptySet(), new))
        assertEquals(listOf(new), state.grouping(setOf("p"), new)!!.privateGroups)
        assertTrue(state.grouping(setOf("p"), new)!!.normalGroups.isEmpty())
    }

    @Test
    fun addedTabsGoToTheGroupsEndInTheirOrder() {
        assertEquals(
            "b:work c:work a:work e:work d",
            state("a b:work c:work d e").addingToGroup(setOf("e", "a"), "work").text(),
        )
        // One already there keeps its place, and one from another group leaves it.
        assertEquals("a:work b:work", state("a:work b:play").addingToGroup(setOf("a", "b"), "work").text())
        assertNull(state("a:work b").addingToGroup(setOf("a"), "work"))
        assertNull(state("a b").addingToGroup(setOf("a"), "work"))
        // Never into a group of the other set.
        assertNull(state("a:work", private = "p").addingToGroup(setOf("p"), "work"))
    }

    @Test
    fun removedTabsStandRightAfterTheirGroup() {
        assertEquals("a:work c:work b d", state("a:work b:work c:work d").removingFromGroups(setOf("b", "d")).text())
        assertNull(state("a:work b").removingFromGroups(setOf("b")))
        val emptied = state("a:work b").removingFromGroups(setOf("a"))!!
        assertTrue(emptied.normalGroups.isEmpty())
    }

    @Test
    fun ungroupingKeepsEveryTabWhereItIs() {
        val state = state("a b:work c:work d:play").ungrouping("work")!!
        assertEquals("a b c d:play", state.text())
        assertEquals(listOf(play), state.normalGroups)
        assertNull(state.ungrouping("work"))
    }

    @Test
    fun aGroupChangesOnlyWhenThereIsSomethingToChange() {
        val state = state("a:work")
        assertEquals("Job", state.changingGroup("work") { it.copy(name = "Job") }!!.findGroup("work")!!.name)
        assertNull(state.changingGroup("work") { it })
        assertNull(state.changingGroup("gone") { it.copy(name = "Job") })
    }

    @Test
    fun whatWasSavedIsMadeWholeAgain() {
        val tabs = state("a:work b c:work d:play").normalTabs + TabModel("e", false, groupId = "unknown")
        val tidied = BrowserTabsState(normalTabs = tabs.tidied(listOf(work, play)))
        assertEquals("a:work c:work b d:play e", tidied.text())
    }

    @Test
    fun aLinkOpensBesideItsOpenerWithinItsGroup() {
        fun tab(
            id: String,
            parent: String? = null,
            group: String? = null,
        ) = TabModel(id, isPrivate = false, parentId = parent, groupId = group)
        val tabs = listOf(tab("a", group = "work"), tab("b", "a", "work"), tab("c", "a"), tab("d"))
        assertEquals("not past one that has left the group", 2, tabs.positionAfterChildrenOf("a"))
        assertNull(tabs.positionAfterChildrenOf("gone"))
    }

    @Test
    fun closingTheActiveTabStaysInItsGroupAndOutOfCollapsedOnes() {
        fun next(
            tabs: String,
            closing: String,
            collapsed: Boolean = false,
        ): String? {
            val state = state(tabs).copy(activeNormalTabId = closing)
            val groups = state.normalGroups.map { it.copy(isCollapsed = collapsed) }
            return state.copy(normalGroups = groups).without(state.find(closing)!!).activeNormalTabId
        }
        assertEquals("c", next("a b c", closing = "b"))
        assertEquals("the one before, of its own group", "a", next("a:work b:work c", closing = "b"))
        assertEquals("not one folded away", "a", next("a b c:work", closing = "b", collapsed = true))
        assertEquals("unless there is no other", "b", next("a b:work", closing = "a", collapsed = true))
    }
}
