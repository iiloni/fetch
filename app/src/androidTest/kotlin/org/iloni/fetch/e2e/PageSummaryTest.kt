package org.iloni.fetch.e2e

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.iloni.fetch.R
import org.iloni.fetch.core.engine.PageText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** The page summary prototype (FET-98): the text the engine finds, and a phone without a model. */
@RunWith(AndroidJUnit4::class)
class PageSummaryTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val menu =
        "<nav><ul><li><a href='/one'>Sections menu</a></li>" +
            "<li><a href='/two'>Subscribe now</a></li></ul></nav>"
    private val footer = "<footer><p>Cookie settings and terms</p></footer>"

    private fun article(paragraphs: Int) =
        menu + "<main><article><h1>The river rises</h1>" +
            (1..paragraphs).joinToString("") {
                "<p>Paragraph $it. The river rose again last night, and the people who live along it moved " +
                    "their boats, their bicycles and whatever else would float to higher ground.</p>"
            } + "</article></main>" + footer

    private fun textOf(
        path: String,
        body: String,
        maxChars: Int = PageText.MAX_CHARS,
    ): PageText? {
        fetch.open(site.page(path, "Page", body))
        return runBlocking { withContext(Dispatchers.Main) { checkNotNull(fetch.session).extractText(maxChars) } }
    }

    @Test
    fun anArticlesTextIsFound() {
        val text = checkNotNull(textOf("/article", article(paragraphs = 12)))

        assertTrue("begins at the beginning: $text", "Paragraph 1." in text.text)
        assertTrue("goes on to the end: $text", "Paragraph 12." in text.text)
        assertFalse("without the page's menu", "Subscribe now" in text.text)
        assertFalse("as plain text", "<p>" in text.text)
        assertEquals("en", text.language)
        assertTrue("taken for an article", text.isArticle)
        assertFalse(text.isCut)
    }

    @Test
    fun aLongArticlesTextIsBounded() {
        val text = checkNotNull(textOf("/long", article(paragraphs = 1_000)))

        assertTrue("cut: $text", text.isCut)
        assertEquals(PageText.MAX_CHARS, text.text.length)
        assertTrue("Paragraph 1." in text.text)
    }

    @Test
    fun aShortPageIsShort() {
        val text = textOf("/short", "<p>Back soon.</p>")

        assertTrue("$text", (text?.text?.length ?: 0) < 400)
    }

    @Test
    fun aPageThatIsNoArticleSaysSo() {
        val list = (1..60).joinToString("") { "<li><a href='/item/$it'>Item number $it</a></li>" }
        val text = textOf("/list", "<ul>$list</ul>")

        assertFalse("$text", text?.isArticle == true)
    }

    @Test
    fun aPhoneWithoutTheModelOffersNoSummary() {
        assumeFalse("This device has AICore", hasAiCore())
        fetch.open(site.page("/article", "Page", article(paragraphs = 12)))
        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.awaitShown(fetch.labelled(R.string.menu_find))

        assertFalse(fetch.shows(fetch.labelled(R.string.menu_summarize)))
    }

    /** ML Kit reports to Google, so it must not start with Fetch: only once the user asks for a summary. */
    @Test
    fun theModelsLibraryDoesNotStartWithFetch() {
        fetch.open(site.page("/article", "Page", article(paragraphs = 12)))
        val providers =
            context.packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_PROVIDERS)
                .providers
                .orEmpty()
                .map { it.name }

        assertNotNull("the engine runs", fetch.session)
        assertFalse("$providers", providers.any { "mlkit" in it })
        assertFalse("nothing is queued to be sent", context.databaseList().any { "datatransport" in it })
    }

    private fun hasAiCore(): Boolean =
        try {
            context.packageManager.getApplicationInfo("com.google.android.aicore", 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
}
