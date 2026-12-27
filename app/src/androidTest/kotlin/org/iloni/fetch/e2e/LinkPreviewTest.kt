package org.iloni.fetch.e2e

import android.content.ComponentCallbacks2
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.data.settings.PreviewExpansion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch

/** What a tap on a page does while links open in a preview, which only the engine's own pages can show. */
@RunWith(AndroidJUnit4::class)
class LinkPreviewTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val peek get() = fetch.container.browser.peek.value

    private val peekedPage get() = peek?.session?.state?.value

    /** Without a [body] it draws nothing the engine counts as content, yet it is a page to be seen. */
    private fun next(
        path: String = "/next",
        body: String = "",
    ) = site.page(path, "Next", body, style = "body { background: #1E8C50 }")

    /** Something as large as the page to tap, whatever it is. */
    private fun open(body: String) = fetch.open(site.page("/", "First", body, style = STYLE))

    private fun tap() = fetch.tapPage(0.5f, 0.3f)

    @Test
    fun aTappedLinkOpensInAPreviewAndIsKeptAsATabWithoutLoadingAgain() {
        val next = next(body = "Kept as it is")
        open("<a class='all' href='/next'>Next</a>")
        val first = fetch.session
        previewsAreOn()
        tap()
        fetch.awaitPageShows(GREEN)

        assertSame("the page is still there", first, fetch.session)
        assertEquals("First", fetch.page.title)
        assertEquals("as if followed", site.url("/"), site.requestsFor("/next").single().headers["referer"])
        val session = checkNotNull(peek).session
        fetch.tap(fetch.described(R.string.peek_new_tab))
        fetch.awaitPage(next)
        assertSame(session, fetch.session)
        assertEquals("nothing loads again", 1, site.requestsFor("/next").size)
        fetch.awaitPageShows(GREEN)
    }

    /** `localhost` and `127.0.0.1` are the same server and two sites. */
    @Test
    fun aPreviewIsAtItsPageUntilAnotherIsThere() {
        val never = CountDownLatch(1)
        site.serve("/hang") {
            never.await()
            FixtureSite.Response()
        }
        val elsewhere = site.url("/hang").replace("localhost", "127.0.0.1")
        val next = next(body = "Next<script>setTimeout(() => { location = '$elsewhere' }, 1000)</script>")
        open("<a class='all' href='/next'>Next</a>")
        previewsAreOn()
        tap()
        fetch.await("the link is asked for") { site.requestsFor("/next").isNotEmpty() }
        fetch.awaitShown(fetch.described(R.string.peek_close))
        fetch.await("the preview's page has set off") { site.requestsFor("/hang").isNotEmpty() }
        fetch.staysTrue("the preview has its page's address", 2_000) { !fetch.shows(fetch.labelled("127.0.0.1")) }
        fetch.awaitPageShows(GREEN)
        assertEquals(
            next,
            checkNotNull(peek)
                .session.state.value.url,
        )
    }

    /** Only the engine can say whether the histories of two sessions really work as one ([suspended][suspendBehindAnother]). */
    @Test
    fun aPreviewReplacesThePageAndBackReturnsToIt() {
        val next = next(body = "In its place")
        fetch.open(site.page("/start", "Start", "Where it began"))
        val first =
            site.page("/", "First", "<a class='all' href='/next'>Next</a>", style = "$STYLE body { height: 9000px }")
        fetch.goTo(site, first)
        val page = fetch.session
        previewsAreOn()
        runBlocking { fetch.container.settings.setPreviewExpansion(PreviewExpansion.CurrentTab) }
        fetch.dragPage(from = 0.8f, to = 0.65f)
        val at = settledScroll()
        assertTrue("it is scrolled: $at", at > 0)

        fun replace() {
            tap()
            fetch.awaitPageShows(GREEN)
            fetch.tap(fetch.described(R.string.peek_current_tab))
            fetch.awaitPage(next)
            fetch.awaitPageShows(GREEN)
        }
        val asked = site.requestsFor("/").size
        val tabs = openTabs()
        replace()
        assertEquals("the same tab", tabs, openTabs())
        fetch.goBack()
        // Also until the page that took its place has left the glass, which the next tap is not for.
        fetch.awaitPage(first)
        assertSame("the very same", page, fetch.session)
        assertEquals(at, fetch.scrollY)
        assertEquals("it never loaded again", asked, site.requestsFor("/").size)

        replace()
        suspendBehindAnother()
        fetch.awaitPage(next)
        fetch.awaitPageShows(GREEN)
        fetch.goBack()
        fetch.await("the page is back") { fetch.page.title == "First" }
        fetch.goBack()
        fetch.await("with what was before it") { fetch.page.title == "Start" }
    }

    private fun openTabs() =
        fetch.container.browser.tabs.value.tabs
            .map { it.id }

    /** Has the active tab suspended, by its state alone, and shows it again. */
    private fun suspendBehindAnother() {
        val browser = fetch.container.browser
        val own = checkNotNull(browser.tabs.value.activeTabId)
        val session = fetch.session
        fetch.open(site.page("/other", "Other", "Another tab"))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            browser.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        }
        fetch.await("the tab is suspended") { browser.pageOf(own) == null }
        InstrumentationRegistry.getInstrumentation().runOnMainSync { browser.selectTab(own) }
        fetch.await("it has another session") { fetch.session != null && fetch.session !== session }
    }

    private fun settledScroll(): Int {
        var last = -1
        fetch.await("the page is at rest") { fetch.scrollY.let { at -> (at == last).also { last = at } } }
        return last
    }

    /**
     * A page may have a link say nothing of where it was. That must not make it the user's own doing, for which
     * a site gets cookies it has kept from other sites' links.
     */
    @Test
    fun aLinkThatHidesItsPageStillCountsAsAnotherSites() {
        val elsewhere = next("/elsewhere", body = "Signed in").replace("localhost", "127.0.0.1")
        val signIn =
            site.page(
                "/sign-in",
                "Signed in",
                "Welcome<script>for (const kind of ['Strict', 'Lax']) " +
                    "document.cookie = `${"$"}{kind}=1; path=/; SameSite=${"$"}{kind}`</script>",
            )
        fetch.open(signIn.replace("localhost", "127.0.0.1"))
        open("<a class='all' rel='noopener noreferrer' target='_blank' href='$elsewhere'>Elsewhere</a>")
        previewsAreOn()
        tap()
        fetch.awaitPageShows(GREEN)
        val asked = site.requestsFor("/elsewhere").single().headers
        assertNull(asked["referer"])
        assertEquals("cross-site", asked["sec-fetch-site"])
        assertEquals("Lax=1", asked["cookie"])
    }

    @Test
    fun aDismissedPreviewLeavesThePageAsItWas() {
        next()
        open("<a class='all' href='/next'>Next</a>")
        previewsAreOn()
        tap()
        fetch.awaitPageShows(GREEN)
        fetch.goBack()
        fetch.await("the preview is gone") { peek == null && !fetch.shows(fetch.described(R.string.peek_close)) }
        assertEquals(site.url("/"), fetch.page.url)
        assertEquals(
            1,
            fetch.container.browser.tabs.value.tabs
                .count { !it.isBlank },
        )
    }

    /** As selfh.st's list of apps does: a card is one large link, and a script opens it. */
    @Test
    fun aLinkThePageOpensItselfIsPreviewed() {
        val elsewhere = next("/elsewhere", body = "Elsewhere").replace("localhost", "127.0.0.1")
        val name = "<a target='_blank' style='position: absolute; inset: 0 0 50% 0' href='$elsewhere'>Name</a>"
        open(
            "<div class='all'>$name</div><script>document.querySelector('div').onclick = event => {" +
                "if (event.target.closest('a')) event.preventDefault();" +
                "const opened = window.open(document.querySelector('a').href, '_blank', 'noopener');" +
                "fetch('/opened-' + opened) }</script>",
        )
        val tabs = openTabs()
        previewsAreOn(LinkPreviewMode.OtherSites)
        for ((index, y) in listOf(0.15f, 0.45f).withIndex()) {
            fetch.tapPage(0.5f, y)
            fetch.awaitPageShows(GREEN)
            assertEquals(elsewhere, peek?.url)
            assertEquals("as with any link", site.url("/"), site.requestsFor("/elsewhere").last().headers["referer"])
            assertEquals("no window is there to hear from", index + 1, site.requestsFor("/opened-null").size)
            assertEquals(tabs, openTabs())
            fetch.tap(fetch.described(R.string.peek_close))
            fetch.await("the preview is gone") { peek == null && !fetch.shows(fetch.described(R.string.peek_close)) }
        }
    }

    /** Whatever the setting says, and in the page's own frames too. `localhost` and `127.0.0.1` are two sites. */
    @Test
    fun aPreviewsLinksForANewTabOpenInIt() {
        val elsewhere = next("/elsewhere", body = "Elsewhere").replace("localhost", "127.0.0.1")
        val link = "<a class='all' target='_blank' href='$elsewhere'>Elsewhere</a>"
        // By then the frame has its part of Fetch's helper.
        val ready = "<script>setTimeout(() => fetch('/ready'), 500)</script>"
        val frame = site.page("/frame", "Frame", link + ready, style = STYLE)
        val opensItself =
            "<script>document.querySelector('a').onclick = event => { event.preventDefault();" +
                "window.open(event.target.href, '_blank', 'noopener') }</script>"
        open("<a class='all' href='/previewed'>Previewed</a>")
        val tabs = openTabs()
        for (body in listOf(link + ready, link + opensItself + ready, "<iframe class='all' src='$frame'></iframe>")) {
            preview(body)
            tap()
            fetch.awaitPageShows(GREEN)
            assertEquals(elsewhere, peekedPage?.url)
            assertEquals(tabs, openTabs())
            fetch.tap(fetch.described(R.string.peek_close))
            fetch.await("the preview is gone") { peek == null && !fetch.shows(fetch.described(R.string.peek_close)) }
        }
    }

    /** Previews a page of [body], which asks for `/ready` once it is. */
    private fun preview(body: String) {
        site.page("/previewed", "Previewed", body, style = STYLE)
        val were = site.requestsFor("/ready").size
        fetch.holdPage(0.5f, 0.3f, fetch.labelled(R.string.link_peek))
        fetch.tap(fetch.labelled(R.string.link_peek))
        fetch.await("the preview's page is there") {
            peekedPage?.title == "Previewed" && site.requestsFor("/ready").size > were
        }
        fetch.awaitShown(fetch.described(R.string.peek_close))
    }

    /** Fetch must not follow for a frame what its page forbids it. */
    @Test
    fun aFrameThatMayOpenNothingLeavesThePreviewAlone() {
        val elsewhere = next("/elsewhere", body = "Elsewhere")
        val frame =
            site.page(
                "/frame",
                "Frame",
                "<a class='all' target='_blank' href='$elsewhere'>Elsewhere</a><script>" +
                    "addEventListener('click', () => fetch('/tapped')); setTimeout(() => fetch('/ready'), 500)</script>",
                style = STYLE,
            )
        open("<a class='all' href='/previewed'>Previewed</a>")
        val tabs = openTabs()
        preview("<iframe class='all' sandbox='allow-scripts allow-same-origin' src='$frame'></iframe>")
        tap()
        fetch.await("the link is tapped") { site.requestsFor("/tapped").isNotEmpty() }
        fetch.staysTrue("nothing opens", 1_000) { peekedPage?.title == "Previewed" && openTabs() == tabs }
        assertTrue(site.requestsFor("/elsewhere").isEmpty())
    }

    @Test
    fun aPageCannotMakeATabOfItsPreview() {
        next()
        val open = "fetch('/opened-' + !!window.open('/next'))"
        site.page("/previewed", "Previewed", "Words<script>setTimeout(() => $open, 1000)</script>")
        open("<a class='all' href='/previewed'>Previewed</a>")
        val tabs = openTabs()
        previewsAreOn()
        tap()
        fetch.await("the page has tried") { site.requests.any { it.path.startsWith("/opened-") } }
        assertEquals(1, site.requestsFor("/opened-false").size)
        // Its title waits for frames, which on a slow device come after the try.
        fetch.await("the preview has its page") { peekedPage?.title == "Previewed" }
        fetch.staysTrue("it is a preview", 1_000) { peekedPage?.title == "Previewed" && openTabs() == tabs }
    }

    /** The engine would let both: neither page has anything before it. */
    @Test
    fun onlyThePreviewOfALinkForANewTabClosesWithItsPage() {
        // Only once the site has answered: closing would cut the request off.
        val close = "Words<script>setTimeout(() => fetch('/closing').finally(() => window.close()), 3000)</script>"
        next(body = close)
        val half = "position: absolute; left: 0; right: 0; height: 50%"
        open(
            "<div class='all'><a style='$half; top: 0' target='_blank' href='/next'>In a new tab</a>" +
                "<a style='$half; bottom: 0' href='/next'>Here</a></div>",
        )
        val tabs = openTabs()
        previewsAreOn()
        fetch.tapPage(0.5f, 0.15f)
        fetch.await("the link is previewed") { peek != null }
        fetch.await("the preview is gone") { peek == null && !fetch.shows(fetch.described(R.string.peek_close)) }
        assertEquals("its page has closed it", 1, site.requestsFor("/closing").size)
        assertEquals(tabs, openTabs())
        assertEquals("First", fetch.page.title)

        fetch.tapPage(0.5f, 0.45f)
        fetch.await("the page has asked to be closed") { peekedPage?.isCloseRequested == true }
        fetch.staysTrue("the preview is open", 2_000) { peekedPage?.title == "Next" && openTabs() == tabs }
    }

    @Test
    fun aFormStillSubmitsWhatItHolds() {
        site.page("/sent", "Sent", "")
        open(
            "<a href='/other'></a><form method='post' action='/sent'>" +
                "<input type='hidden' name='word' value='fetch'><button class='all'>Send</button></form>",
        )
        previewsAreOn()
        tap()
        fetch.awaitPage(site.url("/sent"))
        val sent = site.requestsFor("/sent").single()
        assertEquals("POST", sent.method)
        assertEquals("word=fetch", sent.body)
        assertNull(peek)
    }

    @Test
    fun aScriptAndARedirectGoWhereTheyWereGoing() {
        val next = next()
        site.serve("/moved") { FixtureSite.Response("302 Found", headers = mapOf("Location" to "/next")) }
        open("<button class='all' onclick=\"location.href = '/moved'\">Go</button>")
        previewsAreOn()
        tap()
        fetch.awaitPage(next)
        assertNull(peek)
    }

    /** What a page does with a tap of its own comes first. */
    @Test
    fun aLinkThePageHandlesItselfIsLeftToIt() {
        next()
        open(
            "<a class='all' href='/next'>Menu</a><script>document.querySelector('a').addEventListener('click', " +
                "event => { event.preventDefault(); document.title = 'Handled'; })</script>",
        )
        previewsAreOn()
        tap()
        fetch.await("the page has had its tap") { fetch.page.title == "Handled" }
        assertNull(peek)
        assertTrue(site.requestsFor("/next").isEmpty())
    }

    /** `localhost` and `127.0.0.1` are the same server and two sites. */
    @Test
    fun onlyLinksToOtherSitesArePreviewedWhenThatIsTheChoice() {
        val elsewhere = next("/elsewhere").replace("localhost", "127.0.0.1")
        site.page("/within", "Within", "<a class='all' href='$elsewhere'>Elsewhere</a>", style = STYLE)
        open("<a class='all' href='/within'>Within</a>")
        previewsAreOn(LinkPreviewMode.OtherSites)
        tap()
        fetch.awaitPage(site.url("/within"))
        assertNull(peek)
        tap()
        fetch.await("the other site is previewed") { peek?.url == elsewhere }
    }

    @Test
    fun linksOpenAsUsualUntilTheUserSaysOtherwise() {
        val next = next()
        open("<a class='all' href='/next'>Next</a>")
        tap()
        fetch.awaitPage(next)
        assertNull(peek)
    }

    private fun previewsAreOn(mode: LinkPreviewMode = LinkPreviewMode.AllLinks) = fetch.previewLinks(site, mode)

    private companion object {
        val GREEN = Color.rgb(0x1E, 0x8C, 0x50)
        const val STYLE =
            ".all { position: fixed; inset: 0; width: 100%; height: 60%; border: 0; background: #DDD; font-size: 32px }"
    }
}
