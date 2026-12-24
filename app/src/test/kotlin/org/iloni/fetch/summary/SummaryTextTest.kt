package org.iloni.fetch.summary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryTextTest {
    @Test
    fun textThatFitsIsNotCut() {
        assertEquals(FittedText("One two.", isCut = false), fitToModel("One two.", maxTokens = 2))
    }

    @Test
    fun longTextEndsAfterASentence() {
        val sentence = "This is a sentence of some length. "
        val fitted = fitToModel(sentence.repeat(100), maxTokens = 200)

        assertTrue(fitted.isCut)
        assertTrue(fitted.text.endsWith("length."))
        assertTrue(estimateTokens(fitted.text) in 160..200)
    }

    @Test
    fun aParagraphsEndIsPreferred() {
        val fitted = fitToModel("a".repeat(350) + "\nNext one. " + "b".repeat(400), maxTokens = 100)

        assertEquals("a".repeat(350), fitted.text)
    }

    @Test
    fun textWithoutBreaksIsCutAtTheLimitButNeverInACharacter() {
        assertEquals("a".repeat(40), fitToModel("a".repeat(100), maxTokens = 10).text)
        val fitted = fitToModel("a".repeat(39) + "\uD83D\uDE00".repeat(10), maxTokens = 10)
        assertFalse(fitted.text.last().isHighSurrogate())
    }

    @Test
    fun japaneseAndKoreanCountAToken_aCharacter() {
        assertEquals(4, estimateTokens("日本語だ"))
        assertEquals(3, estimateTokens("한국어"))
        assertEquals(1, estimateTokens("word"))
        assertEquals(10, fitToModel("日".repeat(50), maxTokens = 10).text.length)
    }

    @Test
    fun wordsAreCountedWithoutPunctuation() {
        assertEquals(3, countWords("One, two - three!", "en"))
        assertEquals(0, countWords(" ... ", null))
    }

    @Test
    fun aSummaryLosesItsBulletsAndBlankLines() {
        assertEquals(listOf("One", "Two", "Three - four"), summaryLines("* One\n\n• Two\n- Three - four\n"))
    }

    /** It is made from the page: nothing in it may hide or turn round what is read. */
    @Test
    fun aSummaryLosesHiddenCharactersAndIsBounded() {
        assertEquals(listOf("safe text"), summaryLines("* sa\u202Efe\u200B te\u0007xt"))
        assertTrue(summaryLines("line\n".repeat(500)).size <= 12)
        assertTrue(summaryLines("x".repeat(100_000)).single().length <= 4_000)
    }

    /** Shown as it is, which is only text. */
    @Test
    fun markupIsLeftAsText() {
        assertEquals(listOf("<a href='https://a.example'>x</a>"), summaryLines("<a href='https://a.example'>x</a>"))
    }
}
