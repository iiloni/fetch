package org.iloni.fetch.e2e

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import org.iloni.fetch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * What a site is told when a page's link to it opens in a new tab: as much as if the link had been followed in
 * place, and never what it is told when the user types its address. `localhost` and `127.0.0.1` are the same
 * server and two sites.
 */
@RunWith(AndroidJUnit4::class)
class NewTabLinkTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val here get() = site.url("/")

    @Test
    fun anotherSitesLinkGetsNoCookieKeptFromSuchLinks() {
        signIn()
        fetch.open(page("<a class='all' target='_blank' href='${there("/next")}'>Next</a>"))
        tapThrough(there("/next"))
        assertCameFromAnotherSite(referrer = here)
    }

    @Test
    fun aLinkWithinTheSiteStaysSignedIn() {
        signIn()
        fetch.open(elsewhere(page("<a class='all' target='_blank' href='/next'>Next</a>")))
        tapThrough(there("/next"))
        val asked = asked()
        assertEquals(elsewhere(here), asked["referer"])
        assertEquals("same-origin", asked["sec-fetch-site"])
        assertTrue("signed in: ${asked["cookie"]}", asked["cookie"].orEmpty().contains("Strict=1"))
    }

    @Test
    fun aLinkThatHidesItsPageSaysNothingOfIt() {
        signIn()
        fetch.open(page("<a class='all' target='_blank' rel='noreferrer' href='${there("/next")}'>Next</a>"))
        tapThrough(there("/next"))
        assertCameFromAnotherSite(referrer = null)
    }

    @Test
    fun aPageThatHidesItselfIsNotNamed() {
        signIn()
        fetch.open(
            page(
                "<a class='all' target='_blank' href='${there("/next")}'>Next</a>",
                headers = mapOf("Referrer-Policy" to "no-referrer"),
            ),
        )
        tapThrough(there("/next"))
        assertCameFromAnotherSite(referrer = null)
    }

    /** The frame's link is the frame's, whatever page it is in. */
    @Test
    fun aLinkInAnotherSitesFrameHasNothingOfThePageAroundIt() {
        signIn()
        val frame =
            site.page("/frame", "Frame", "<a class='all' target='_blank' href='${there("/next")}'>Next</a>", STYLE)
        fetch.open(elsewhere(page("<iframe class='all' src='$frame'></iframe>")))
        tapThrough(there("/next"))
        assertCameFromAnotherSite(referrer = here)
    }

    /** What a form for a new window sends goes with it, and once. */
    @Test
    fun aFormForANewWindowArrivesAsItWasSent() {
        next()
        fetch.open(
            page(
                "<form method='post' target='_blank' action='/next'>" +
                    "<input type='hidden' name='word' value='fetch'><button class='all'>Send</button></form>",
            ),
        )
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(site.url("/next"))
        val sent = site.requestsFor("/next").single()
        assertEquals("POST", sent.method)
        assertEquals("word=fetch", sent.body)
    }

    /** As sign-ins use: the page and the window it opened can talk to each other. */
    @Test
    fun aWindowAPageOpensCanAnswerIt() {
        site.page("/next", "Next", "Next<script>opener.postMessage('done', '*')</script>")
        fetch.open(
            site.page(
                "/",
                "First",
                "<button class='all' onclick=\"window.open('/next')\">Open</button>" +
                    "<script>addEventListener('message', ({ data }) => fetch('/heard?' + data))</script>",
                STYLE,
            ),
        )
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(site.url("/next"))
        fetch.await("the page has heard from it") { site.requestsFor("/heard").size == 1 }
    }

    @Test
    fun aHeldLinkOpensAsOneOfItsPage() {
        signIn()
        fetch.open(page("<a class='all' href='${there("/next")}'>Next</a>"))
        openHeldLink()
        assertCameFromAnotherSite(referrer = here)
    }

    @Test
    fun aHeldLinkInAnotherSitesFrameHasNothingOfThePageAroundIt() {
        signIn()
        val frame = site.page("/frame", "Frame", "<a class='all' href='${there("/next")}'>Next</a>", STYLE)
        fetch.open(elsewhere(page("<iframe class='all' src='$frame'></iframe>")))
        openHeldLink()
        assertCameFromAnotherSite(referrer = null)
    }

    /** It leads on inside the preview, the very first of a run too: Fetch's helper is there by the time of a tap. */
    @Test
    fun aLinkInAPreviewIsOneOfItsPage() {
        signIn()
        next()
        site.page("/previewed", "Previewed", "<a class='all' target='_blank' href='${there("/next")}'>Next</a>", STYLE)
        fetch.open(page("<a class='all' href='/previewed'>Previewed</a>"))
        fetch.holdPage(0.5f, 0.3f, fetch.labelled(R.string.link_peek))
        fetch.tap(fetch.labelled(R.string.link_peek))
        val browser = fetch.container.browser
        // Grown to its full size: the page around it is dimmed.
        fetch.awaitPageShows(GRAY)
        assertEquals("a held link's own page", here, site.requestsFor("/previewed").single().headers["referer"])
        fetch.tapPage(0.5f, 0.3f)
        fetch.await("the link is followed") {
            browser.peek.value
                ?.session
                ?.state
                ?.value
                ?.title == "Next"
        }
        assertCameFromAnotherSite(referrer = here)
    }

    @Test
    fun privateTabsDoTheSame() {
        val signIn = signInPage()
        val page = page("<a class='all' target='_blank' href='${there("/next")}'>Next</a>")
        fetch.open(site.page("/regular", "Regular", "Regular"))
        fetch.openPrivateTab()
        fetch.goTo(site, page)
        // The other site's cookies, in private browsing alone.
        fetch.goTo(site, signIn)
        fetch.goBack()
        fetch.awaitPage(page)
        tapThrough(there("/next"))
        assertTrue(fetch.page.isPrivate)
        assertCameFromAnotherSite(referrer = here)
    }

    /** An address typed is the user's own, as is one another app sends: the site gets all it has. */
    @Test
    fun anAddressFromTheUserIsStillTheirOwn() {
        signIn()
        next()
        fetch.open(there("/next"))
        val asked = asked()
        assertNull(asked["referer"])
        assertEquals("none", asked["sec-fetch-site"])
        assertTrue("signed in: ${asked["cookie"]}", asked["cookie"].orEmpty().contains("Strict=1"))
    }

    private fun assertCameFromAnotherSite(referrer: String?) {
        val asked = asked()
        assertEquals("only the cookie that comes with other sites' links", "Lax=1", asked["cookie"])
        assertEquals("cross-site", asked["sec-fetch-site"])
        assertEquals(referrer, asked["referer"])
    }

    private fun asked() = site.requestsFor("/next").single().headers

    /** Opens the link in the background, then comes to it, which is when it loads. */
    private fun openHeldLink() {
        fetch.holdPage(0.5f, 0.3f, fetch.labelled(R.string.link_open_tab))
        fetch.tap(fetch.labelled(R.string.link_open_tab))
        fetch.tap(fetch.described(fetch.plural(R.plurals.bar_tab_count, 3)))
        fetch.tap(cardTitled("127.0.0.1"))
        fetch.awaitPage(there("/next"))
    }

    /**
     * The switcher's card of the tab called [title], as one that has yet to load is by its host. The text alone
     * could be another card's: one without a picture has its host written in the picture's place. Only the card
     * itself has both its title right inside it and the button that closes it.
     */
    private fun cardTitled(title: String): BySelector =
        By
            .clickable(true)
            .hasChild(fetch.labelled(title))
            .hasDescendant(fetch.described(R.string.tab_close, title))

    private fun tapThrough(url: String) {
        next()
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(url)
    }

    private fun next() = site.page("/next", "Next", "Next")

    private fun page(
        body: String,
        headers: Map<String, String> = emptyMap(),
    ): String {
        next()
        return site.page("/", "First", body, STYLE, headers)
    }

    /** Leaves the other site with a cookie for links from anywhere and one for its own alone. */
    private fun signIn() = fetch.open(signInPage())

    private fun signInPage(): String =
        elsewhere(
            site.page(
                "/sign-in",
                "Signed in",
                "Welcome<script>for (const kind of ['Strict', 'Lax']) " +
                    "document.cookie = `${"$"}{kind}=1; path=/; SameSite=${"$"}{kind}`</script>",
            ),
        )

    private fun there(path: String) = elsewhere(site.url(path))

    private fun elsewhere(url: String) = url.replace("localhost", "127.0.0.1")

    private companion object {
        /** What [STYLE] draws a link in. */
        val GRAY = Color.rgb(0xDD, 0xDD, 0xDD)
        const val STYLE =
            ".all { position: fixed; inset: 0; width: 100%; height: 60%; border: 0; background: #DDD; font-size: 32px }"
    }
}
