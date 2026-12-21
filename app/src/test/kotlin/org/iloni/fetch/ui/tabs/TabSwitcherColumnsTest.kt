package org.iloni.fetch.ui.tabs

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.core.design.FetchTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The switcher's columns follow the window: two on a phone, up to four unfolded or on a tablet. */
@RunWith(AndroidJUnit4::class)
class TabSwitcherColumnsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun columnsKeepEachCardAtLeastItsMinimumWidth() {
        val gap = 12.dp
        // Phones, inside their 16 dp gutters.
        assertEquals(2, switcherColumns(328.dp, gap))
        assertEquals(2, switcherColumns(379.dp, gap))
        // The unfolded Fold at its largest display size, and at its default.
        assertEquals(2, switcherColumns(488.dp, gap))
        assertEquals(3, switcherColumns(641.dp, gap))
        // Tablets, in portrait and in landscape at the grid's widest.
        assertEquals(4, switcherColumns(768.dp, gap))
        assertEquals(4, switcherColumns(1008.dp, gap))
        // Never fewer than two, never more than four.
        assertEquals(2, switcherColumns(100.dp, gap))
        assertEquals(4, switcherColumns(3000.dp, gap))
    }

    @Test
    @Config(qualifiers = "w673dp-h841dp")
    fun anUnfoldedFoldShowsThreeColumns() {
        val rows = showCards(6)
        assertEquals(listOf(3, 3), rows.map { it.size })
        // Each card is a third of the grid, not half the screen.
        val width = with(compose.density) { rows[0][0].width.toDp() }
        assertTrue("card is $width wide", width in 180.dp..215.dp)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun aTabletShowsFourColumns() {
        val rows = showCards(5)
        assertEquals(listOf(4, 1), rows.map { it.size })
        val width = with(compose.density) { rows[0][0].width.toDp() }
        assertTrue("card is $width wide", width in 180.dp..250.dp)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp")
    fun aPhoneKeepsTwoColumns() {
        assertEquals(listOf(2, 1), showCards(3).map { it.size })
    }

    /** The cards' bounds, grouped into rows from the top. */
    private fun showCards(count: Int): List<List<Rect>> {
        val cards =
            (1..count).map {
                TabCard(
                    id = "t$it",
                    title = "Tab $it",
                    host = "tab$it.example",
                    isActive =
                        it == count,
                )
            }
        compose.setContent {
            FetchTheme {
                TabSwitcher(
                    normalTabs = cards,
                    privateTabs = emptyList(),
                    showingPrivate = false,
                    actions =
                        TabSwitcherActions(
                            onSelect = {},
                            onClose = {},
                            onNewTab = {},
                            onShowPrivate = {},
                            onCloseAllPrivate = {},
                            onUndo = {},
                            onDismiss = {},
                        ),
                )
            }
        }
        return compose
            .onAllNodesWithTag(TAB_CARD_TAG)
            .fetchSemanticsNodes()
            .map { it.boundsInRoot }
            .groupBy { it.top.toInt() / 4 }
            .toSortedMap()
            .values
            .map { row -> row.sortedBy { it.left } }
    }
}
