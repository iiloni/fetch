package org.iloni.fetch.e2e

import android.content.Intent
import android.os.Handler
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.iloni.fetch.MainActivity
import org.iloni.fetch.R
import org.iloni.fetch.core.data.downloads.DownloadStatus
import org.iloni.fetch.downloads.DownloadItem
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Tabs that only lead to a file close themselves, and the file still arrives whole: the site sends its second half
 * only once the tab, whose engine session the response came to, is gone.
 */
@RunWith(AndroidJUnit4::class)
class DownloadTabTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val browser get() = fetch.container.browser
    private val state get() = browser.tabs.value

    private val contents = Random(seed = 216).nextBytes(6_000_000)
    private val name = "e2e-tab-${System.currentTimeMillis()}.bin"
    private val file get() = site.url("/$name")
    private val tabIsGone = CountDownLatch(1)

    @After
    fun letGo() = tabIsGone.countDown()

    @Test
    fun aLinksNewTabGoesAndItsPageIsBack() {
        serveFile()
        val here = link("target='_blank'")
        fetch.open(here)
        val opener = state.activeTabId
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitShown(fetch.labelled(R.string.download_confirm_title))
        assertFalse("its tab is there while the user is asked", state.activeTabId == opener)

        fetch.tap(fetch.labelled(R.string.download_confirm_download))
        assertGoneAndSaved()
        assertEquals(opener, state.activeTabId)
        fetch.awaitPage(here)
        val visited =
            runBlocking {
                fetch.container.history
                    .entries("")
                    .first()
            }.map { it.url }
        assertTrue("$visited", here in visited && file !in visited)
    }

    @Test
    fun aTabOpenedBehindThePageGoesAfterANoToo() {
        serveFile()
        val here = link()
        fetch.open(here)
        val opener = state.activeTabId
        fetch.holdPage(0.5f, 0.3f, fetch.labelled(R.string.link_open_tab))
        fetch.tap(fetch.labelled(R.string.link_open_tab))
        fetch.await("the tab is there") { state.normalTabs.any { it.url == file } }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            browser.selectTab(state.normalTabs.single { it.url == file }.id)
        }
        fetch.awaitShown(fetch.labelled(R.string.download_confirm_title))
        fetch.tap(fetch.labelled(R.string.download_confirm_cancel))
        fetch.await("the tab is gone") { tabsOfFile() == 0 }
        assertEquals(opener, state.activeTabId)
        fetch.awaitPage(here)
        assertTrue(items().isEmpty())
    }

    /** The only private tab, whose end would be that of private browsing and its downloads. */
    @Test
    fun theLastPrivateTabGoesAndItsDownloadGoesOn() {
        serveFile()
        fetch.open(site.page("/regular", "Regular", "Regular"))
        fetch.openPrivateTab()
        fetch.type(fetch.described(R.string.address_field), file)
        fetch.tap(fetch.described(R.string.address_go))
        fetch.awaitShown(fetch.labelled(R.string.download_confirm_title))
        fetch.tap(fetch.labelled(R.string.download_confirm_download))
        assertGoneAndSaved()
        assertTrue(state.isPrivate)
        assertTrue(state.privateTabs.single().isBlank)
        assertTrue(items().single().isPrivate)
        fetch.awaitShown(fetch.labelled(R.string.new_tab_private_title))
    }

    /**
     * The same, with the engine too busy to open the new tab page's session before it hears that the tab closed. It then does
     * one right after the other, and the new page has yet to load. With no private page in between Gecko ends private
     * browsing, with this download and the site's cookies (FET-243).
     */
    @Test
    fun theLastPrivateTabWaitsForTheNextOne() {
        serveFile("Set-Cookie" to "kept=yes; Path=/")
        fetch.open(site.page("/regular", "Regular", "Regular"))
        fetch.openPrivateTab()
        fetch.type(fetch.described(R.string.address_field), file)
        fetch.tap(fetch.described(R.string.address_go))
        fetch.awaitShown(fetch.labelled(R.string.download_confirm_title))
        val downloads = fetch.container.downloadManager
        whileEngineIsHeld {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                downloads.confirm(checkNotNull(downloads.pending.value))
            }
        }
        fetch.await("the tab is gone") { tabsOfFile() == 0 }
        awaitItem { true }
        fetch.staysTrue("the download goes on", GAP_MS) { items().single().status == DownloadStatus.Running }
        assertGoneAndSaved()

        fetch.goTo(site, site.page("/after", "After", "After"))
        assertEquals("kept=yes", site.requestsFor("/after").first().headers["cookie"])
    }

    @Test
    fun aPrivateLinksTabGoesAndItsPageIsBack() {
        serveFile()
        fetch.open(site.page("/regular", "Regular", "Regular"))
        fetch.openPrivateTab()
        val here = link("target='_blank'")
        fetch.goTo(site, here)
        fetch.tapPage(0.5f, 0.3f)
        fetch.awaitShown(fetch.labelled(R.string.download_confirm_title))
        fetch.tap(fetch.labelled(R.string.download_confirm_download))
        assertGoneAndSaved()
        assertTrue(state.isPrivate)
        fetch.awaitPage(here)
    }

    @Test
    fun anotherAppsLinkLeadsBackToWhatWasOnScreen() {
        serveFile()
        val here = site.page("/", "First", "First")
        fetch.open(here)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.startActivity(
            Intent(Intent.ACTION_VIEW, file.toUri(), context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        fetch.awaitShown(fetch.labelled(R.string.download_confirm_title))
        assertEquals(1, tabsOfFile())
        fetch.tap(fetch.labelled(R.string.download_confirm_download))
        assertGoneAndSaved()
        fetch.awaitPage(here)
    }

    /** Has the engine's own thread do nothing until [action] is over, so that all it is asked meanwhile waits in line. */
    private fun whileEngineIsHeld(action: () -> Unit) {
        val engine = Class.forName("org.mozilla.gecko.util.ThreadUtils").getField("sGeckoHandler").get(null) as Handler
        val isHeld = CountDownLatch(1)
        val isOver = CountDownLatch(1)
        engine.post {
            isHeld.countDown()
            isOver.await(HELD_S, TimeUnit.SECONDS)
        }
        try {
            assertTrue("the engine is held", isHeld.await(HELD_S, TimeUnit.SECONDS))
            action()
        } finally {
            isOver.countDown()
        }
    }

    private fun serveFile(vararg headers: Pair<String, String>) {
        val half = contents.size / 2
        site.serve("/$name") {
            FixtureSite.Response(
                type = "application/octet-stream",
                headers = mapOf("Content-Disposition" to "attachment; filename=\"$name\"", *headers),
                body = contents.copyOf(half),
                announcedLength = contents.size,
                rest = {
                    tabIsGone.await(1, TimeUnit.MINUTES)
                    contents.copyOfRange(half, contents.size)
                },
            )
        }
    }

    private fun link(attributes: String = "") =
        site.page("/", "First", "<a class='all' $attributes href='/$name'>The file</a>", STYLE)

    private fun tabsOfFile() = (state.normalTabs + state.privateTabs).count { it.url == file }

    private fun assertGoneAndSaved() {
        fetch.await("the tab is gone") { tabsOfFile() == 0 }
        assertNull("not the user's to reopen", browser.reopenable.value)
        assertNull(browser.reopenOffer.value)
        assertEquals("the rest is still to come", DownloadStatus.Running, awaitItem { true }.status)
        tabIsGone.countDown()
        val item = awaitItem { it.status.isFinished }
        assertEquals(DownloadStatus.Completed, item.status)
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val saved = resolver.openInputStream(checkNotNull(item.destinationUri).toUri())?.use { it.readBytes() }
        assertArrayEquals("the file is what the site sent", contents, saved)
        assertEquals("the site was asked once", 1, site.requestsFor("/$name").size)
    }

    private fun awaitItem(condition: (DownloadItem) -> Boolean): DownloadItem {
        fetch.await("the download has come that far") { items().singleOrNull()?.let(condition) == true }
        return items().single()
    }

    private fun items(): List<DownloadItem> =
        runBlocking {
            fetch.container.downloadManager.items
                .first()
        }

    private companion object {
        const val HELD_S = 10L

        /** Longer than the download took to fail once private browsing had ended: half a second. */
        const val GAP_MS = 3_000L

        const val STYLE =
            ".all { position: fixed; inset: 0; width: 100%; height: 60%; border: 0; background: #DDD; font-size: 32px }"
    }
}
