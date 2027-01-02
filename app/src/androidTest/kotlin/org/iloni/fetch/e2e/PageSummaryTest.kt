package org.iloni.fetch.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.iloni.fetch.R
import org.iloni.fetch.core.data.ai.AiProvider
import org.iloni.fetch.core.engine.PageText
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * Summaries with what only a phone has: the text that the engine finds, Android's keystore, its plain HTTP and its
 * connections. The provider is the test's own site, which speaks as an OpenAI-compatible one does.
 */
@RunWith(AndroidJUnit4::class)
class PageSummaryTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val address get() = site.url("/v1")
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

    /** The setup outlives a test, which the next one begins without. */
    @After
    fun forgetProvider() =
        runBlocking {
            val ai = fetch.container.ai
            ai.setProvider(null)
            ai.setAddress("")
        }

    private fun setUpProvider() =
        runBlocking {
            val ai = fetch.container.ai
            ai.setAddress(address)
            ai.setKey(AiProvider.Compatible, address, KEY)
            ai.setModel(AiProvider.Compatible, "test-model")
            ai.setProvider(AiProvider.Compatible)
        }

    private fun answer(vararg parts: String) {
        val events =
            parts.map { JSONObject().put("delta", JSONObject().put("content", it)) } +
                JSONObject().put("delta", JSONObject()).put("finish_reason", "stop")
        val body =
            events.joinToString("") { "data: {\"choices\":[$it]}\n\n" } + "data: [DONE]\n\n"
        site.serve(CHAT) { FixtureSite.Response(type = "text/event-stream", body = body.toByteArray()) }
    }

    private fun textOf(
        path: String,
        body: String,
    ): PageText? {
        fetch.open(site.page(path, "Page", body))
        return runBlocking { withContext(Dispatchers.Main) { checkNotNull(fetch.session).extractText() } }
    }

    // The text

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
    fun aPageThatIsNoArticleSaysSo() {
        val list = (1..60).joinToString("") { "<li><a href='/item/$it'>Item number $it</a></li>" }
        val text = checkNotNull(textOf("/list", "<ul>$list</ul>"))

        assertFalse("$text", text.isArticle)
        assertTrue("$text", "Item number 7" in text.text)
    }

    // The summary

    @Test
    fun aPageIsSummarizedByTheUsersProvider() {
        answer("* The river rose ", "4 m.\n* People moved", " to higher ground.")
        fetch.open(site.page("/article", "Page", article(paragraphs = 12)))
        setUpProvider()

        fetch.tapInMenu(R.string.summary_page)
        fetch.awaitShown(fetch.labelled(R.string.summary_continue))
        assertTrue("nothing is sent before the user goes on", site.requestsFor(CHAT).isEmpty())
        fetch.tap(fetch.labelled(R.string.summary_continue))
        fetch.awaitShown(fetch.labelled(R.string.summary_copy))

        val state =
            fetch.container.summaries.card.value
                ?.state
        assertTrue("$state", "The river rose 4 m." in "$state")
        val request = site.requestsFor(CHAT).single()
        assertEquals("Bearer $KEY", request.headers["authorization"])
        assertTrue("the page's text is sent", "Paragraph 12." in request.body)
        assertFalse("its address is not", "/article" in request.body)
    }

    @Test
    fun theKeyIsStoredEncrypted() {
        fetch.open(site.page("/article", "Page", article(paragraphs = 12)))
        setUpProvider()
        val ai = fetch.container.ai

        assertEquals(KEY, runBlocking { ai.access(AiProvider.Compatible) }.key)
        assertTrue(runBlocking { ai.settings.first() }.connections.getValue(AiProvider.Compatible).hasKey)
        val files = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
        val stored = File(files, "datastore/ai.preferences_pb").readBytes().toString(Charsets.ISO_8859_1)
        assertTrue("the file is where the setup is", "test-model" in stored)
        assertFalse(KEY in stored)
    }

    @Test
    fun aPrivateTabOffersNoSummary() {
        fetch.open(site.page("/article", "Page", article(paragraphs = 12)))
        setUpProvider()
        fetch.openPrivateTab()
        fetch.goTo(site, site.page("/private", "Private", article(paragraphs = 12)))

        fetch.tap(fetch.described(R.string.bar_menu))
        fetch.awaitShown(fetch.described(R.string.translate_page))

        assertFalse(fetch.shows(fetch.described(R.string.summary_page)))
        assertFalse(fetch.shows(fetch.labelled(R.string.summary_page)))
    }

    private companion object {
        const val CHAT = "/v1/chat/completions"
        const val KEY = "test-key-0123456789"
    }
}
