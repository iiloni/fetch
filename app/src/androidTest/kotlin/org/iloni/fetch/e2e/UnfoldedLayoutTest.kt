package org.iloni.fetch.e2e

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.iloni.fetch.R
import org.iloni.fetch.browser.BrowserController
import org.iloni.fetch.browser.SplitSide
import org.iloni.fetch.core.data.settings.LinkPreviewMode
import org.iloni.fetch.core.engine.EngineSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * A page keeps the layout it was loaded in when the device folds or unfolds, and the tab's next one has the new
 * layout: only the engine shows when its settings reach a page. Every page here says in its title which user agent
 * it has and how wide it is laid out.
 */
@RunWith(AndroidJUnit4::class)
class UnfoldedLayoutTest {
    private val site = FixtureSite()
    private val fetch = FetchDriver()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(site).around(fetch)

    private val browser: BrowserController get() = fetch.container.browser

    @Test
    fun unfoldingLeavesThePageAndGivesTheNextOneItsDesktopLayout() {
        val next = page("/next")
        fetch.open(page("/", onTap = "location = '/next'"))
        awaitMobile()

        unfold()
        staysMobile()

        tap()
        fetch.awaitPage(next)
        awaitDesktop()
        assertAskedFor("/next", desktop = true)
    }

    @Test
    fun foldingLeavesThePageAndGivesTheNextOneItsMobileLayout() {
        val next = page("/next")
        startUnfolded()
        fetch.open(page("/", onTap = "location = '/next'"))
        awaitDesktop()

        fold()
        staysDesktop()

        tap()
        fetch.awaitPage(next)
        awaitMobile()
        assertAskedFor("/next", desktop = false)
    }

    @Test
    fun aPageThatOnlyChangesItsAddressKeepsItsLayoutAndBackToAnotherDoesNot() {
        fetch.open(page("/start"))
        val url = page("/", onTap = "location.hash ? history.pushState(0, '', '/pushed') : location.hash = 'part'")
        fetch.goTo(site, url)
        awaitMobile()
        unfold()

        tap()
        awaitAddress("$url#part")
        staysMobile(1_000)
        tap()
        awaitAddress(site.url("/pushed"))
        staysMobile(1_000)
        fetch.goBack()
        awaitAddress("$url#part")
        staysMobile(1_000)
        fetch.goBack()
        awaitAddress(url)
        staysMobile(1_000)
        assertEquals("the page never loaded again", 1, site.requestsFor("/").size)

        fetch.goBack()
        awaitAddress(site.url("/start"))
        awaitDesktop()
    }

    @Test
    fun reloadingGivesThePageTheNewLayout() {
        fetch.open(page("/"))
        awaitMobile()
        unfold()
        staysMobile(500)
        fetch.dragPage(from = 0.2f, to = 0.6f)
        awaitDesktop()
        assertAskedFor("/", desktop = true)

        fetch.open(page("/own", onTap = "location.reload()"))
        awaitDesktop()
        fold()
        staysDesktop(500)
        tap()
        awaitMobile()
        assertAskedFor("/own", desktop = false)
    }

    @Test
    fun aLinkThatLeadsToNoPageLeavesTheLayoutAlone() {
        site.serve("/nothing") { FixtureSite.Response(status = "204 No Content") }
        fetch.open(page("/", onTap = "location = '/nothing'"))
        awaitMobile()
        unfold()

        tap()
        fetch.await("the link is asked for") { site.requestsFor("/nothing").isNotEmpty() }
        fetch.await("it came to nothing") { !fetch.page.isLoading }
        // The next resize is when the engine would lay the page out anew.
        fetch.resizeDisplay(width = 2208, height = 1840, density = DENSITY)
        fetch.await("the page has its new room") { layout().width > 800 }
        staysMobile()
    }

    @Test
    fun otherTabsKeepTheirLayoutToo() {
        fetch.open(page("/background"))
        awaitMobile()
        val background = activeTab()
        fetch.open(page("/aside"))
        awaitMobile()
        val aside = activeTab()
        fetch.open(page("/front"))
        awaitMobile()
        onMain { browser.selectTab(aside) }
        awaitMobile()
        onMain { browser.closeTab(aside) }
        unfold()
        staysMobile(500)

        onMain { check(browser.reopenTab(show = true)) }
        awaitAddress(site.url("/aside"))
        staysMobile()

        onMain { check(browser.openInSplit(background, SplitSide.Left)) }
        awaitAddress(site.url("/background"))
        fetch.await("both panes are there") { browser.pairedSession.value != null }
        staysMobile()
        val pane = checkNotNull(browser.pairedSession.value)
        fetch.staysTrue("the other pane is mobile: ${layout(pane)}", 1_000) { layout(pane).isMobile }
        assertEquals(
            "nothing loaded again",
            3,
            site.requests.count {
                it.path in
                    setOf("/background", "/aside", "/front")
            },
        )
    }

    @Test
    fun aPreviewKeepsItsLayoutAndItsNextPageHasTheNewOne() {
        val next = page("/next")
        page("/preview", onTap = "location = '/next'")
        fetch.open(page("/", body = "<a class='all' href='/preview'>Preview</a>"))
        fetch.previewLinks(site, LinkPreviewMode.AllLinks)
        tap()
        fetch.awaitShown(fetch.described(R.string.peek_close))
        val preview = checkNotNull(browser.peek.value).session
        fetch.await("the preview is mobile: ${layout(preview)}") { layout(preview).isMobile }

        unfold()
        fetch.staysTrue("the preview is still mobile", 2_000) { layout(preview).isMobile }
        tap()
        fetch.await("the preview is at its next page") { preview.state.value.url == next }
        fetch.await("which is a desktop one") { layout(preview).isDesktop }
    }

    @Test
    fun theSitesOwnChoiceAppliesAtOnceAndOutlastsAFold() {
        val next = page("/next")
        fetch.open(page("/", onTap = "location = '/next'"))
        awaitMobile()

        onMain { browser.toggleDesktopMode() }
        awaitDesktop()
        assertAskedFor("/", desktop = true)
        assertEquals("one choice is one reload", 2, site.requestsFor("/").size)

        unfold()
        staysDesktop(1_000)
        fold()
        staysDesktop(1_000)
        tap()
        fetch.awaitPage(next)
        awaitDesktop()

        onMain { browser.toggleDesktopMode() }
        awaitMobile()
        assertAskedFor("/next", desktop = false)
    }

    @Test
    fun probe() {
        site.serve("/slow") {
            Thread.sleep(3_000)
            FixtureSite.Response(body = html("").toByteArray())
        }
        fetch.open(page("/start"))
        fetch.goTo(site, page("/", onTap = "location = '/slow'"))
        unfold()
        staysMobile(500)
        Log.i("FET134", ">>> slow link")
        tap()
        val end = System.nanoTime() + 5_000_000_000
        var last = ""
        while (System.nanoTime() < end) {
            val now = fetch.page.run { "$url $title page=$desktopMode loading=$isLoading" }
            if (now != last) Log.i("FET134", "=== $now")
            last = now
        }
        fold()
        Thread.sleep(1_000)
        fetch.goTo(site, page("/back", onTap = "history.back()"))
        unfold()
        staysMobile(500)
        Log.i("FET134", ">>> script back")
        tap()
        Thread.sleep(4_000)
        Log.i("FET134", "=== ${fetch.page.url} ${fetch.page.title} page=${fetch.page.desktopMode}")
        val asked = site.requests.map { it.path + if ("Android" in it.headers["user-agent"].orEmpty()) " m" else " d" }
        Log.i("FET134", "=== asked $asked")
        error("probe over")
    }

    // The device

    private fun startUnfolded() {
        fetch.open(page("/first"))
        unfold()
    }

    /** To the inner screen, and until the page has its room. */
    private fun unfold() {
        val before = layout()
        fetch.resizeDisplay(width = 1840, height = 2208, density = DENSITY)
        // The tab strip, which only the Expanded tier has.
        fetch.await("the window is Expanded") { browser.desktopSite.value.run { isOverridden || effectiveDesktopMode } }
        if (before.isMobile) fetch.await("the page has its new room") { layout().width > before.width }
    }

    private fun fold() {
        fetch.resizeDisplay(width = 1080, height = 2400, density = DENSITY)
        fetch.await("the window is Compact") { browser.desktopSite.value.run { isOverridden || !effectiveDesktopMode } }
    }

    private fun tap() = fetch.tapPage(0.5f, 0.35f)

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun activeTab(): String = checkNotNull(browser.tabs.value.activeTabId)

    // Layouts

    private class Layout(
        val hasDesktopAgent: Boolean,
        val width: Int,
    ) {
        val isMobile: Boolean get() = !hasDesktopAgent && width != DESKTOP_WIDTH
        val isDesktop: Boolean get() = hasDesktopAgent && width == DESKTOP_WIDTH
    }

    private fun layout(of: EngineSession? = fetch.session): Layout {
        val title =
            of
                ?.state
                ?.value
                ?.title
                .orEmpty()
        return Layout(title.startsWith("desktop"), title.substringAfter(' ', "").toIntOrNull() ?: DESKTOP_WIDTH)
    }

    private fun awaitMobile() = fetch.await("the page is a mobile one") { layout().isMobile && !fetch.page.desktopMode }

    private fun awaitDesktop() =
        fetch.await("the page is a desktop one") { layout().isDesktop && fetch.page.desktopMode }

    private fun staysMobile(durationMs: Long = 2_000) =
        fetch.staysTrue("the page is still a mobile one", durationMs) { layout().isMobile && !fetch.page.desktopMode }

    private fun staysDesktop(durationMs: Long = 2_000) =
        fetch.staysTrue("the page is still a desktop one", durationMs) { layout().isDesktop && fetch.page.desktopMode }

    private fun awaitAddress(url: String) =
        fetch.await("the page is at $url") {
            fetch.page.url == url &&
                !fetch.page.isLoading
        }

    private fun assertAskedFor(
        path: String,
        desktop: Boolean,
    ) {
        val agent =
            site
                .requestsFor(path)
                .last()
                .headers["user-agent"]
                .orEmpty()
        assertTrue("$path was asked for as $agent", ("Android" !in agent) == desktop)
    }

    private fun page(
        path: String,
        onTap: String = "",
        body: String = "",
    ): String {
        site.serve(path) { FixtureSite.Response(body = html(onTap, body).toByteArray()) }
        return site.url(path)
    }

    private fun html(
        onTap: String,
        body: String = "",
    ) = """
        <!doctype html><html lang="en"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>html, body { margin: 0 } body { height: 3000px } .all { position: fixed; inset: 0; height: 60% }</style>
        </head><body><p>Text</p>$body<script>
        onclick = () => { $onTap };
        // Not at once: the engine ignores touches on a page that has only just appeared.
        setTimeout(() => setInterval(() => {
            const agent = /Android/.test(navigator.userAgent) ? "mobile" : "desktop";
            const title = agent + " " + document.documentElement.clientWidth;
            if (document.title !== title) document.title = title;
        }, 50), 400)</script></body></html>
        """.trimIndent()

    private companion object {
        const val DENSITY = 420
        const val DESKTOP_WIDTH = 980
    }
}
