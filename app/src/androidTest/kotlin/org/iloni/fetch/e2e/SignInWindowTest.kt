package org.iloni.fetch.e2e

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Signing in with another site's account: the page opens a window there, which goes through a few addresses, tells
 * the page that opened it who the user is and closes itself. `localhost` and `127.0.0.1` are the same
 * server and two sites.
 */
@RunWith(AndroidJUnit4::class)
class SignInWindowTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val browser get() = fetch.container.browser
    private val tabs get() = browser.tabs.value.tabs

    @Test
    fun aSignInReturnsToThePageThatAskedForIt() {
        fetch.open(page("window.open('$start', 'sign-in', 'width=500,height=600')"))
        signIn()
        assertReturned()
        assertNull("nothing the user closed", browser.reopenable.value)
    }

    @Test
    fun privateTabsDoTheSame() {
        fetch.open(site.page("/regular", "Regular", "Regular"))
        fetch.openPrivateTab()
        fetch.goTo(site, page("window.open('$start')"))
        signIn()
        assertReturned()
        assertTrue(fetch.page.isPrivate)
    }

    /** Sites open the window at the tap, while they may, and ask their server where to send it. */
    @Test
    fun aWindowThatIsOpenedEmptyDoesTheSame() {
        val ways =
            listOf(
                "window.open('').location = '$start'",
                "const w = window.open(''); setTimeout(() => w.location = '$start', 1000)",
                "const w = window.open('about:blank'); setTimeout(() => w.location = '$start', 1000)",
            )
        for (way in ways) {
            fetch.open(page(way))
            signIn()
            assertReturned()
        }
    }

    /** The preview becomes a tab as its page opens the window, so that there still is a page to tell. */
    @Test
    fun aSignInFromAPreviewReturnsToItsPage() {
        val ways =
            listOf(
                "window.open('$start', 'sign-in', 'width=500,height=600')",
                "const w = window.open(''); setTimeout(() => w.location = '$start', 1000)",
            )
        for (way in ways) {
            page(way)
            val under = site.page("/under", "Under", PREVIEWED, STYLE)
            fetch.open(under)
            signInFromPreview()
            fetch.goBack()
            fetch.awaitPage(under)
        }
    }

    /** The page opens the link itself, as others do with a link that is only to be read, but goes on with the window. */
    @Test
    fun aSignInThatIsALinkIsNoPreview() {
        for (way in listOf("window.open('$start')", "window.open('$start', 'sign-in', 'width=500,height=600')")) {
            fetch.open(page(way, "<a class='all' id='button' target='_blank' href='$start'>Sign in</a>"))
            fetch.previewLinks(site, LinkPreviewMode.AllLinks)
            signIn()
            assertReturned()
        }
    }

    @Test
    fun aSignInFromAPrivatePreviewStaysPrivate() {
        page("window.open('$start')")
        fetch.open(site.page("/regular", "Regular", "Regular"))
        fetch.openPrivateTab()
        fetch.goTo(site, site.page("/under", "Under", PREVIEWED, STYLE))
        signInFromPreview()
        assertTrue(fetch.page.isPrivate)
        assertTrue(
            browser.tabs.value.normalTabs
                .none { it.url == here },
        )
    }

    /** Nobody would see it, and the page waits for the answer. */
    @Test
    fun anAlertInAnEmptyWindowKeepsNobodyWaiting() {
        fetch.open(page("const w = window.open(''); w.alert('One moment'); w.location = '$start'"))
        signIn()
        assertReturned()
    }

    /** As a download does, or an answer without content. */
    @Test
    fun aLoadThatLeavesThePageLeavesItsEmptyWindow() {
        site.serve("/nothing") { FixtureSite.Response(status = "204 No Content") }
        fetch.open(
            page("const w = window.open(''); location = '/nothing'; setTimeout(() => w.location = '$start', 1000)"),
        )
        signIn()
        assertReturned()
    }

    @Test
    fun aWindowThatGoesNowhereIsNoTab() {
        val left = "const told = setInterval(() => { if (w.closed) { clearInterval(told); fetch('/closed') } }, 100)"
        val ways =
            listOf(
                "setTimeout(() => w.close(), 1000)",
                // Not even the page's own document, which would have no address to show for it.
                "w.location = URL.createObjectURL(new Blob(['Local'], { type: 'text/html' }))",
            )
        for ((index, way) in ways.withIndex()) {
            fetch.open(page("const w = window.open(''); fetch('/opened-' + !!w); $way; $left"))
            val before = tabs
            fetch.tapPage(0.5f, 0.3f)
            fetch.await("the page has had its window: $way") { site.requestsFor("/closed").size == index + 1 }
            assertEquals(index + 1, site.requestsFor("/opened-true").size)
            assertEquals(way, before.map { it.id }, tabs.map { it.id })
            assertEquals(here, fetch.page.url)
        }
    }

    /** As with a trip to a password manager for what the sign-in asks. */
    @Test
    fun thePageIsStillThereForItsWindowWhenAndroidWantedMemory() {
        fetch.open(site.page("/other", "Other", "Other"))
        val other = browser.tabs.value.activeTabId!!
        fetch.open(page("window.open('$start')"))
        opener = browser.tabs.value.activeTabId
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(account)
        fetch.leave()
        fetch.askForMemory()
        fetch.await("the tab that has no part in it is suspended") { browser.pageOf(other) == null }
        fetch.comeBack()
        fetch.awaitPage(account)
        fetch.tapPage(0.5f, 0.3f)
        assertReturned()
    }

    /** The engine would let it: there is nothing before the page in the tab's history. */
    @Test
    fun aPageCannotCloseATabTheUserOpened() {
        fetch.open(closing())
        assertStays()
    }

    /** Whoever opened the window, the user has made it theirs. */
    @Test
    fun aPageCannotCloseAWindowTheUserHasTypedIn() {
        val typed = closing()
        fetch.open(page("window.open('/window')"))
        site.page("/window", "Window", "Window")
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(site.url("/window"))
        fetch.goTo(site, typed)
        assertStays()
    }

    /** The tab of the page that [signIn] began in. */
    private var opener: String? = null

    private val here get() = site.url("/")
    private val start get() = there("/start")
    private val account get() = there("/account")

    /** A page whose [open] script runs at a tap, and which turns green once a window has answered it. */
    private fun page(
        open: String,
        button: String = "<button class='all' id='button'>Sign in</button>",
    ): String {
        site.serve("/start") { redirect(there("/hop")) }
        site.serve("/hop") { redirect(account) }
        site.page("/account", "Account", "<button class='all' onclick=\"location = '/chosen'\">Go on</button>", STYLE)
        site.serve("/chosen") { redirect(there("/done")) }
        site.page("/done", "Done", "Done<script>opener.postMessage('ada', '*'); window.close()</script>")
        return site.page(
            "/",
            "Signed out",
            "$button<script>" +
                "document.getElementById('button').onclick = event => { event.preventDefault(); ${open.replace(
                    "</",
                    "<\\/",
                )} };" +
                "addEventListener('message', ({ data }) => { document.title = 'Hello ' + data;" +
                "document.getElementById('button').remove(); document.body.style.background = '#0A0' })</script>",
            STYLE,
        )
    }

    private fun closing() =
        site.page("/closing", "Closing", "Words<script>setTimeout(() => window.close(), 1000)</script>")

    private fun signIn() {
        opener = browser.tabs.value.activeTabId
        val before = tabs.size
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(account)
        assertEquals("the sign-in is a tab beside the page", before + 1, tabs.size)
        fetch.tapPage(0.5f, 0.3f)
    }

    /** Previews the page that signs in, a link in the one showing, and signs in there. */
    private fun signInFromPreview() {
        val under = browser.tabs.value.activeTabId
        val before = tabs.size
        val asked = site.requestsFor("/").size
        fetch.holdPage(0.5f, 0.3f, fetch.labelled(R.string.link_peek))
        fetch.tap(fetch.labelled(R.string.link_peek))
        fetch.awaitShown(fetch.described(R.string.peek_close))
        val previewed = checkNotNull(browser.peek.value).session
        fetch.await("the preview's page is there") {
            previewed.state.value.title == "Signed out" && previewed.surfacePainted.value
        }
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitPage(account)
        assertNull(browser.peek.value)
        assertEquals("the preview's page and the sign-in are tabs", before + 2, tabs.size)
        opener = checkNotNull(browser.tabs.value.activeTab).parentId
        assertEquals(under, tabs.single { it.id == opener }.parentId)
        fetch.tapPage(0.5f, 0.3f)
        assertReturned()
        assertSame("the very page that was previewed", previewed, fetch.session)
        assertEquals("nothing loads again", asked + 1, site.requestsFor("/").size)
    }

    private fun assertReturned() {
        fetch.await("the page is back") { browser.tabs.value.activeTabId == opener }
        fetch.await("the page has heard who it is") { fetch.page.title == "Hello ada" }
        fetch.awaitPageShows(GREEN)
        assertTrue("$tabs", tabs.none { it.url.startsWith(there("/")) })
    }

    private fun assertStays() {
        val before = tabs.map { it.id }
        fetch.await("the page has asked to be closed") { fetch.page.isCloseRequested }
        fetch.staysTrue("the tab is open", 2_000) {
            tabs.map { it.id } == before && fetch.page.url == site.url("/closing")
        }
    }

    private fun there(path: String) = site.url(path).replace("localhost", "127.0.0.1")

    private fun redirect(to: String) = FixtureSite.Response(status = "302 Found", headers = mapOf("Location" to to))

    private companion object {
        val GREEN = Color.rgb(0, 0xAA, 0)
        const val PREVIEWED = "<a class='all' href='/'>Previewed</a>"
        const val STYLE =
            ".all { position: fixed; inset: 0; width: 100%; height: 60%; border: 0; background: #DDD; font-size: 32px }"
    }
}
