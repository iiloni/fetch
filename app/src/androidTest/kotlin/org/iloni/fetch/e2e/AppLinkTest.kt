package org.iloni.fetch.e2e

import android.graphics.Color
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.iloni.fetch.R
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.engine.AndroidExternalApps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.net.URLEncoder

/**
 * Links to a domain that another app owns, which only Android itself can show: it hides from Fetch every app that its
 * manifest does not ask to see. The apps are `:linkapps`', installed beside Fetch. One owns `owned.localhost` and
 * `m.owned.localhost`, the other opens every web address and owns `browser.localhost`; all are the same server,
 * and sites of their own.
 */
@RunWith(AndroidJUnit4::class)
class AppLinkTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val browser get() = fetch.container.browser
    private val tabs get() = browser.tabs.value.tabs

    /**
     * As the user may choose in Android's settings, which counts as much as a verified domain. The emulator is offline,
     * where Android's own verification fails, whenever it gets to it, and would undo a state set for it here.
     */
    @Before
    fun theAppsOwnTheirDomains() {
        val domains =
            mapOf(
                OWNER to listOf("owned.localhost", "m.owned.localhost"),
                BROWSER to listOf("browser.localhost"),
            )
        for ((app, hosts) in domains) {
            // Back from the app leads to what an earlier test had open there.
            fetch.shell("am force-stop $app")
            fetch.shell("pm set-app-links-user-selection --user 0 --package $app true ${hosts.joinToString(" ")}")
            val state = fetch.shell("pm get-app-links --user 0 $app")
            val chosen = state.substringAfter("Enabled:", "").lines().map { it.trim() }
            assertTrue(state, chosen.containsAll(hosts))
        }
    }

    // Where links go

    @Test
    fun aLinkOpensTheAppThatOwnsIt() {
        fetch.open(link(owned("/video")))
        tap()
        assertOpensTheApp(owned("/video"))
    }

    @Test
    fun aLinkForANewTabOpensTheAppAndNoTab() {
        fetch.open(link(owned("/video"), "target='_blank'"))
        tap()
        assertOpensTheApp(owned("/video"))
    }

    @Test
    fun aLinkOpensTheAppRatherThanAPreview() {
        for (mode in listOf(LinkPreviewMode.OtherSites, LinkPreviewMode.AllLinks)) {
            fetch.open(link(owned("/$mode")))
            fetch.previewLinks(site, mode)
            tap()
            assertOpensTheApp(owned("/$mode"))
            returnToFetch()
        }
    }

    @Test
    fun aPrivateTabAsksFirst() {
        fetch.open(site.page("/regular", "Regular", "Regular"))
        fetch.openPrivateTab()
        fetch.goTo(site, link(owned("/video")))
        tap()
        fetch.awaitShown(fetch.labelled(R.string.app_link_title))
        assertTrue(site.requestsFor("/video").isEmpty())
        fetch.tap(fetch.labelled(R.string.app_link_open))
        assertOpensTheApp(owned("/video"))
        returnToFetch()

        tap()
        site.page("/video", "Video", "Video")
        fetch.tap(fetch.labelled(R.string.app_link_stay))
        fetch.awaitPage(owned("/video"))
        assertTrue(fetch.page.isPrivate)
    }

    // What stays

    @Test
    fun anAddressTheUserTypesStaysAndSoDoLinksWithinItsSite() {
        site.page("/more", "More", "More")
        fetch.open(site.page("/", "First", "First"))
        fetch.goTo(site, owned(link("/more")))
        tap()
        fetch.awaitPage(owned("/more"))
        assertNoAppOpened()
    }

    @Test
    fun anAddressTheUserTypesStaysWhereverItRedirects() {
        site.page("/video", "Video", "Video")
        site.serve("/moved") { redirect(owned("/video")) }
        fetch.open(site.page("/", "First", "First"))
        fetch.tap(fetch.labelled("localhost"))
        fetch.type(fetch.described(R.string.address_field), site.url("/moved"))
        fetch.tap(fetch.described(R.string.address_go))
        fetch.awaitPage(owned("/video"))
        assertNoAppOpened()
    }

    /** Whether in the tab or in a new one, which would otherwise be left behind empty. */
    @Test
    fun aLinkThatIsRedirectedToAnAppsDomainStays() {
        site.page("/video", "Video", "Video")
        site.serve("/moved") { redirect(owned("/video")) }
        for (attributes in listOf("", "target='_blank'")) {
            fetch.open(link("/moved", attributes))
            tap()
            fetch.awaitPage(owned("/video"))
            assertNoAppOpened()
        }
    }

    @Test
    fun aLinkInAPreviewStaysInIt() {
        site.page("/video", "Video", "", style = "body { background: #1E8C50 }")
        site.page("/previewed", "Previewed", all(owned("/video")), STYLE)
        fetch.open(link("/previewed"))
        fetch.previewLinks(site, LinkPreviewMode.AllLinks)
        tap()
        val peek = {
            browser.peek.value
                ?.session
                ?.state
                ?.value
        }
        fetch.await("the page is previewed") { peek()?.title == "Previewed" }
        fetch.awaitShown(fetch.described(R.string.peek_close))
        fetch.await("the link has been followed in the preview") {
            if (peek()?.url == site.url("/previewed")) tap()
            peek()?.url == owned("/video")
        }
        fetch.awaitPageShows(GREEN)
        assertNoAppOpened()
    }

    @Test
    fun aLinkThatNoAppOwnsLoads() {
        site.page("/next", "Next", "Next")
        fetch.open(link(there("/next")))
        tap()
        fetch.awaitPage(there("/next"))
        assertNoAppOpened()
    }

    /** Even for a domain of its own. */
    @Test
    fun aBrowserIsNeverHandedALink() {
        site.page("/next", "Next", "Next")
        val url = site.url("/next").replace("localhost", "browser.localhost")
        fetch.open(link(url))
        // Android would refuse to start it as well, but a private tab would already have asked.
        val apps = AndroidExternalApps(InstrumentationRegistry.getInstrumentation().targetContext)
        assertNotNull(apps.forWebLink(owned("/next")))
        assertNull(apps.forWebLink(url))
        tap()
        fetch.awaitPage(url)
        assertNoAppOpened()
    }

    // Signing in

    /** The window is the page's to hear from, on a second domain of the app's too. */
    @Test
    fun aSignInWithAnAppsSiteReturnsToThePageThatAskedForIt() {
        site.page("/authorize", "Authorize", button("location = '${ownedToo("/login")}'"), STYLE)
        site.page("/login", "Log in", button("location = '${site.url("/callback?code=1&state=2")}'"), STYLE)
        site.page("/callback", "Callback", "<script>opener.postMessage('ada', '*'); window.close()</script>")
        val hears = "<script>addEventListener('message', ({ data }) => { document.title = 'Hello ' + data })</script>"
        val ways =
            listOf(
                "window.open('$authorize')",
                "const w = window.open(''); setTimeout(() => w.location = '$authorize', 1000)",
            )
        for (way in ways) {
            fetch.open(site.page("/", "Signed out", button(way) + hears, STYLE))
            val opener = browser.tabs.value.activeTabId
            tap()
            fetch.awaitPage(authorize)
            tap()
            fetch.awaitPage(ownedToo("/login"))
            tap()
            fetch.await("the page has heard who it is") { fetch.page.title == "Hello ada" }
            assertEquals(opener, browser.tabs.value.activeTabId)
            assertNoAppOpened()
        }
    }

    /** In the tab itself, after which links open their apps as ever. */
    @Test
    fun aSignInWithAnAppsSiteComesBackInTheTab() {
        site.page("/authorize", "Authorize", button("location = '${ownedToo("/login")}'"), STYLE)
        site.page("/login", "Log in", button("location = '${site.url("/callback?code=1&state=2")}'"), STYLE)
        site.page("/callback", "Signed in", all(owned("/video")), STYLE)
        // Sites mostly have an address of their own that sends the user on.
        site.serve("/sign-in") { redirect(authorize) }
        for (start in listOf(authorize, "/sign-in")) {
            fetch.open(site.page("/", "Signed out", button("location = '$start'"), STYLE))
            tap()
            fetch.awaitPage(authorize)
            tap()
            fetch.awaitPage(ownedToo("/login"))
            tap()
            fetch.awaitPage(site.url("/callback?code=1&state=2"))
            assertNoAppOpened()
            tap()
            assertOpensTheApp(owned("/video"))
        }
    }

    /** The user is in Fetch at a site that has an app, and signs in there with another. */
    @Test
    fun aSignInAtAnAppsSiteComesBackToIt() {
        val back = owned("/callback?code=1&state=2")
        val start = there("/authorize?client_id=fetch&response_type=code&redirect_uri=${encoded(owned("/callback"))}")
        site.page("/authorize", "Authorize", button("location = '$back'"), STYLE)
        site.page("/callback", "Signed in", "Signed in")
        fetch.open(owned(site.page("/", "Signed out", button("location = '$start'"), STYLE)))
        tap()
        fetch.awaitPage(start)
        tap()
        fetch.awaitPage(back)
        assertNoAppOpened()
    }

    private val here get() = site.url("/")
    private val authorize get() =
        owned("/authorize?client_id=fetch&response_type=code&redirect_uri=${encoded(site.url("/callback"))}")

    private fun encoded(url: String) = URLEncoder.encode(url, "UTF-8")

    private fun owned(address: String) = on("owned.localhost", address)

    private fun ownedToo(address: String) = on("m.owned.localhost", address)

    private fun there(address: String) = on("127.0.0.1", address)

    /** A path, or an address of the tests' website, on [host]. */
    private fun on(
        host: String,
        address: String,
    ) = (if (address.startsWith("/")) site.url(address) else address).replaceFirst("//localhost", "//$host")

    private fun link(
        to: String,
        attributes: String = "",
    ) = site.page("/", "First", all(to, attributes), STYLE)

    private fun all(
        to: String,
        attributes: String = "",
    ) = "<a class='all' $attributes href='$to'>Link</a>"

    private fun button(does: String) = "<button class='all' onclick=\"$does\">Go on</button>"

    private fun redirect(to: String) = FixtureSite.Response(status = "302 Found", headers = mapOf("Location" to to))

    private fun tap() = fetch.tapPage(0.5f, 0.3f)

    private fun returnToFetch() {
        fetch.goBack()
        fetch.await("the app is gone") { !fetch.shows(By.pkg(OWNER)) }
        fetch.awaitPage(here)
    }

    /** The app has [url], and Fetch is as it was. */
    private fun assertOpensTheApp(url: String) {
        fetch.await("the app has $url") { fetch.shows(By.pkg(OWNER).text(url)) }
        assertTrue("Fetch has not asked for it", site.requestsFor(checkNotNull(url.toUri().path)).isEmpty())
        assertTrue("$tabs", tabs.none { it.url == url || it.isBlank })
        assertNull(browser.peek.value)
    }

    private fun assertNoAppOpened() {
        assertTrue("Fetch is on screen", !fetch.shows(By.pkg(OWNER)) && !fetch.shows(By.pkg(BROWSER)))
        assertNull(browser.pendingAppLink.value)
    }

    private companion object {
        const val OWNER = "org.iloni.fetch.linkapps.owner"
        const val BROWSER = "org.iloni.fetch.linkapps.browser"
        val GREEN = Color.rgb(0x1E, 0x8C, 0x50)
        const val STYLE =
            ".all { position: fixed; inset: 0; width: 100%; height: 60%; border: 0; background: #DDD; font-size: 32px }"
    }
}
