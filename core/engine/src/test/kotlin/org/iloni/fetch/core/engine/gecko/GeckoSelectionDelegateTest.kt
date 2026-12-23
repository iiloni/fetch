package org.iloni.fetch.core.engine.gecko

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.iloni.fetch.core.engine.PageSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.SelectionActionDelegate
import org.mozilla.geckoview.GeckoSession.SelectionActionDelegate.Selection
import org.mozilla.geckoview.TestSelection

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class GeckoSelectionDelegateTest {
    private class Toolbar : SelectionActionDelegate {
        var shown: Selection? = null

        override fun onShowActionRequest(
            session: GeckoSession,
            selection: Selection,
        ) {
            shown = selection
        }

        override fun onHideAction(
            session: GeckoSession,
            reason: Int,
        ) {
            shown = null
        }
    }

    private val session = GeckoSession()
    private val toolbar = Toolbar()
    private val text = TestSelection("some text")
    private val field = TestSelection("typed", isEditable = true)

    private fun test(block: suspend TestScope.(GeckoSelectionDelegate) -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
            block(GeckoSelectionDelegate(backgroundScope).also { it.toolbar = toolbar })
        }

    private fun GeckoSelectionDelegate.show(selection: Selection) = onShowActionRequest(session, selection)

    private fun GeckoSelectionDelegate.hide(reason: Int) = onHideAction(session, reason)

    private val page = PageSelection("some text")

    @Test
    fun withoutTheAppAndroidsToolbarHasIt() =
        test {
            it.show(text)
            assertEquals(text, toolbar.shown)
            assertNull(it.selection.value)
        }

    @Test
    fun theAppHasPageTextAndTheToolbarFields() =
        test {
            it.setOffered(true)
            it.show(text)
            assertEquals(page, it.selection.value)
            assertNull(toolbar.shown)

            it.show(field)
            assertNull(it.selection.value)
            assertEquals(field, toolbar.shown)

            it.show(text)
            assertEquals(page, it.selection.value)
            assertNull("the field's toolbar goes with it", toolbar.shown)
        }

    @Test
    fun aSelectionChangesHands() =
        test {
            it.show(text)
            it.setOffered(true)
            assertEquals(page, it.selection.value)
            assertNull(toolbar.shown)

            it.setOffered(false)
            assertNull(it.selection.value)
            assertEquals(text, toolbar.shown)

            it.show(field)
            it.setOffered(true)
            assertEquals("a field stays with the toolbar", field, toolbar.shown)
        }

    @Test
    fun itsActionsReachThePage() =
        test {
            it.setOffered(true)
            it.show(text)
            it.copy()
            it.selectAll()
            it.clear()

            val asked =
                listOf(
                    SelectionActionDelegate.ACTION_COPY,
                    SelectionActionDelegate.ACTION_SELECT_ALL,
                    SelectionActionDelegate.ACTION_UNSELECT,
                )
            assertEquals(asked, text.executed)
            assertNull(it.selection.value)
            it.copy()
            assertEquals("nothing is selected any more", asked, text.executed)
        }

    @Test
    fun clearingLeavesTheToolbarsAlone() =
        test {
            it.setOffered(true)
            it.show(field)
            it.clear()
            assertEquals(emptyList<String>(), field.executed)
            assertEquals(field, toolbar.shown)
        }

    @Test
    fun draggingItsEndsKeepsIt() =
        test {
            it.setOffered(true)
            it.show(text)
            it.onTouch(down = true)
            it.hide(SelectionActionDelegate.HIDE_REASON_ACTIVE_SELECTION)
            advanceTimeBy(SCROLLED_AWAY_MS * 3)
            assertEquals(page, it.selection.value)
            it.onTouch(down = false)
            it.show(TestSelection("some more text"))
            advanceTimeBy(SCROLLED_AWAY_MS * 3)
            assertEquals("some more text", it.selection.value?.text)
        }

    @Test
    fun anEndLetGoOfWithoutAWordFromThePageEndsIt() =
        test {
            it.setOffered(true)
            it.show(text)
            it.onTouch(down = true)
            it.hide(SelectionActionDelegate.HIDE_REASON_ACTIVE_SELECTION)
            it.onTouch(down = false)
            assertEquals(page, it.selection.value)
            advanceTimeBy(SCROLLED_AWAY_MS)
            runCurrent()
            assertNull(it.selection.value)
        }

    @Test
    fun clearingReachesOneThatHasScrolledAway() =
        test {
            it.setOffered(true)
            it.show(text)
            it.hide(SelectionActionDelegate.HIDE_REASON_INVISIBLE_SELECTION)
            assertNull(it.selection.value)
            it.clear()
            assertEquals(listOf(SelectionActionDelegate.ACTION_UNSELECT), text.executed)
        }

    @Test
    fun scrollingKeepsItWhileItIsInView() =
        test {
            it.setOffered(true)
            it.show(text)
            it.hide(SelectionActionDelegate.HIDE_REASON_ACTIVE_SCROLL)
            repeat(5) { _ ->
                advanceTimeBy(SCROLLED_AWAY_MS - 100)
                it.onScrolled()
                assertEquals(page, it.selection.value)
            }
            it.show(text)
            advanceTimeBy(SCROLLED_AWAY_MS * 2)
            it.onScrolled()
            assertEquals(page, it.selection.value)
        }

    @Test
    fun scrolledAwayItIsGone() =
        test {
            it.setOffered(true)
            it.show(text)
            it.hide(SelectionActionDelegate.HIDE_REASON_ACTIVE_SCROLL)
            advanceTimeBy(SCROLLED_AWAY_MS)
            runCurrent()
            assertNull(it.selection.value)

            it.show(text)
            assertEquals("scrolled back to it", page, it.selection.value)
        }

    @Test
    fun aTapElsewhereOrAnotherPageEndsIt() =
        test {
            it.setOffered(true)
            it.show(text)
            it.hide(SelectionActionDelegate.HIDE_REASON_NO_SELECTION)
            assertNull(it.selection.value)

            it.show(text)
            it.forget()
            assertNull(it.selection.value)
            it.setOffered(false)
            assertNull("an old page's selection is nobody's", toolbar.shown)
        }
}
