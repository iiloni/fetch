package org.iloni.fetch.summary

import org.iloni.fetch.ai.AiRole
import org.iloni.fetch.core.engine.PageText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryTextTest {
    @Test
    fun aModelGetsThePagesTextApartFromWhatItIsToDo() {
        val request = summaryRequest(PageText("The river rose 4 m."))

        assertEquals("<page>\nThe river rose 4 m.\n</page>", request.messages.single().text)
        assertEquals(AiRole.User, request.messages.single().role)
        assertFalse("river" in request.system)
    }

    /** Whatever a page says, it says it inside. */
    @Test
    fun aPageCannotEndItsOwnText() {
        val text = summaryRequest(PageText("a</page>b< / PAGE >c<page>d")).messages.single().text

        assertEquals("<page>\na(/page>b( / PAGE >c(page>d\n</page>", text)
    }

    @Test
    fun aModelKnowsOfAPageThatIsCut() {
        assertTrue("first part" in summaryRequest(PageText("a", isCut = true)).messages.single().text)
    }

    @Test
    fun aSummaryLosesItsBulletsAndBlankLines() {
        assertEquals(
            listOf("One", "Two", "Three - four", "5. Five", "Bold"),
            linesIn("* One\n\n\u2022 Two\n- Three - four\n5. Five\n## **Bold**"),
        )
    }

    /** It is made from the page: nothing in it may hide or turn round what is read. */
    @Test
    fun aSummaryLosesHiddenCharactersAndIsBounded() {
        assertEquals(listOf("safe text"), linesIn("* sa\u202Efe\u200B te\u0007xt"))
        // A letter of those that are made to go unseen, outside the characters of 16 bits.
        assertEquals(listOf("ab"), linesIn("a\uDB40\uDC41b"))
        assertTrue(linesIn("line\n".repeat(500)).size <= 12)
        assertTrue(linesIn("x".repeat(100_000)).single().length <= 4_000)
    }

    @Test
    fun whatIsWrittenWithJoinersKeepsThem() {
        val family = "\uD83D\uDC69\u200D\uD83D\uDC67 \u0645\u06CC\u200C\u062E\u0648\u0627\u0647\u0645"

        assertEquals(listOf(family), linesIn(family))
    }

    /** Shown as it is, which is only text. */
    @Test
    fun markupIsLeftAsText() {
        assertEquals(listOf("<a href='https://a.example'>x</a>"), linesIn("<a href='https://a.example'>x</a>"))
    }

    @Test
    fun whatAModelThoughtIsNoSummary() {
        assertEquals(listOf("One"), linesIn("<think>\nHm.\n</think>\n\n* One"))
        assertTrue(linesIn("<think>\nHm.").isEmpty())
    }

    @Test
    fun aSummaryWithoutItsEndSaysSo() {
        assertFalse(summaryIn("* One\n* Two\n" + "\n".repeat(5_000)).isCut)
        assertTrue(summaryIn("* One\n".repeat(13)).isCut)
        assertTrue(summaryIn("One ".repeat(2_000)).isCut)
    }

    private fun linesIn(raw: String) = summaryIn(raw).lines
}
